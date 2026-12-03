package dev.ns03.gasnotify.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.OkHttpClient

class GasMonitor(
    private val config: RpcConfig,
    private val http: OkHttpClient,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    // Match the widget's single event loop: a block gate, status update and estimate reducer
    // must see the same run state even when their network calls complete on different threads.
    private val lock = Any()
    private var activeRun: Run? = null
    private val mutableState = MutableStateFlow(GasState())
    val state: StateFlow<GasState> = mutableState.asStateFlow()

    fun start(scope: CoroutineScope) {
        val job = synchronized(lock) {
            activeRun?.job?.cancel()
            val run = Run()
            run.job = scope.launch(start = CoroutineStart.LAZY) { run.monitor() }
            activeRun = run
            mutableState.value = mutableState.value.copy(status = "Connecting…", mode = ConnectionMode.DOWN)
            run.job
        }
        job.start()
    }

    fun stop() {
        synchronized(lock) {
            val previous = activeRun
            activeRun = null
            previous?.job?.cancel()
        }
    }

    private inner class Run {
        lateinit var job: Job
        private var latestObservation: Observation? = null
        private var latestHttpObservation: Observation? = null
        private var wsProviderName: String? = null
        private val estimateRequested = Channel<Unit>(Channel.CONFLATED)

        suspend fun monitor(): Unit = coroutineScope {
            launch { runHttpLoop() }
            launch { runWebSocketLoop() }
            launch { refreshEstimates() }
        }

        private suspend fun runHttpLoop() {
            val providers = config.httpProviders
            if (providers.isEmpty()) {
                update { setStatus("No HTTP fallback configured", ConnectionMode.DOWN) }
                return
            }

            val bootstrap = coroutineScope {
                providers.map { provider -> async { requestHttpObservation(provider) } }.awaitAll()
            }
            if (bootstrap.none { it }) {
                update {
                    if (wsProviderName == null) {
                        setStatus("HTTP bootstrap failed via all providers", ConnectionMode.DOWN)
                    }
                }
            }

            var index = 0
            while (job.isActive) {
                delay(config.httpPollIntervalMs)
                for (attempt in providers.indices) {
                    val succeeded = requestHttpObservation(providers[index])
                    index = (index + 1) % providers.size
                    if (succeeded) break
                }
            }
        }

        private suspend fun runWebSocketLoop() {
            val providers = config.wsProviders
            if (providers.isEmpty()) {
                update { setStatus("No WebSocket provider configured", ConnectionMode.DOWN) }
                return
            }

            var index = 0
            var backoff = config.reconnectBaseDelayMs
            while (job.isActive) {
                val receivedHead = runWebSocketProvider(providers[index])
                index = (index + 1) % providers.size
                delay(backoff)
                backoff = if (receivedHead) config.reconnectBaseDelayMs
                else (backoff * 2).coerceAtMost(config.reconnectMaxDelayMs)
            }
        }

        private suspend fun runWebSocketProvider(provider: Provider): Boolean = coroutineScope {
            var receivedHead = false
            var acceptingHeads = true
            var silent = false
            var client: WsRpcClient? = null
            update { setStatus("Connecting to ${provider.name}", ConnectionMode.DOWN) }
            try {
                val ws = WsRpcClient(http, provider.url, config.timeoutMs)
                client = ws
                ws.awaitOpen()
                update { setStatus("Subscribing via ${provider.name}", ConnectionMode.DOWN) }
                val subscription = ws.subscribeNewHeads()
                update { setStatus("Waiting for block via ${provider.name}", ConnectionMode.DOWN) }

                val acceptedHeads = Channel<Unit>(Channel.CONFLATED)
                val reader = launch {
                    ws.newHeads(subscription).collect { head ->
                        launch(start = CoroutineStart.UNDISPATCHED) {
                            try {
                                val block = ws.blockForHead(head)
                                val observation = Rpc.toObservation(block, provider, ConnectionMode.WS, clock())
                                update {
                                    if (acceptingHeads) {
                                        receivedHead = true
                                        wsProviderName = provider.name
                                        acceptedHeads.trySend(Unit)
                                        if (!emitObservation(observation, block)) {
                                            setStatus("Live via ${provider.name}", ConnectionMode.WS)
                                        }
                                    }
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                update {
                                    if (acceptingHeads) {
                                        setStatus("WS block skipped: ${e.message}", ConnectionMode.DOWN)
                                    }
                                }
                            }
                        }
                    }
                }
                try {
                    var headOrClose: Boolean?
                    do {
                        headOrClose = ws.awaitHeadOrClose(acceptedHeads, config.wsNoHeadTimeoutMs)
                    } while (headOrClose == true)
                    silent = headOrClose == null
                    update {
                        acceptingHeads = false
                        wsProviderName = null
                        val status = if (silent) "WS silent via ${provider.name}; reconnecting"
                        else "WS disconnected: ${provider.name}"
                        setStatus(status, ConnectionMode.DOWN)
                    }
                } finally {
                    reader.cancel()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                update {
                    acceptingHeads = false
                    wsProviderName = null
                    setStatus("WS failed: ${e.message}", ConnectionMode.DOWN)
                }
            } finally {
                client?.close(silent)
            }
            receivedHead
        }

        private suspend fun requestHttpObservation(provider: Provider): Boolean {
            try {
                val block = requestHttp(provider, "eth_getBlockByNumber", LATEST_BLOCK_PARAMS)
                val observation = Rpc.toObservation(block, provider, ConnectionMode.HTTP, clock())
                update {
                    val previous = latestHttpObservation
                    if (previous == null || observation.blockNumber >= previous.blockNumber) {
                        latestHttpObservation = observation
                    }
                    emitObservation(observation, block)
                }
                return isFresh(observation)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                update {
                    if (wsProviderName == null) {
                        setStatus("HTTP failed via ${provider.name}: ${e.message}", ConnectionMode.DOWN)
                    }
                }
                return false
            }
        }

        private fun emitObservation(observation: Observation, block: JsonElement?): Boolean {
            val previous = latestObservation
            if (previous != null && observation.blockNumber <= previous.blockNumber) return false

            latestObservation = observation
            val provisional = runCatching { FeeEstimator.estimateFromBlock(block) }.getOrNull()
            val nextState = mutableState.value.withObservation(observation)
            val mode = if (wsProviderName == null) ConnectionMode.HTTP else ConnectionMode.WS
            val status = wsProviderName?.let { "Live via $it" } ?: "HTTP via ${observation.providerName}"
            mutableState.value = (provisional?.let { nextState.withEstimate(it) } ?: nextState)
                .copy(status = status, mode = mode)
            estimateRequested.trySend(Unit)
            return true
        }

        private suspend fun refreshEstimates() {
            for (requested in estimateRequested) {
                for (provider in config.httpProviders) {
                    val number = synchronized(lock) { latestObservation?.blockNumber } ?: break
                    val params = JsonArray(listOf(JsonPrimitive("0x5"), JsonPrimitive("0x${number.toString(16)}"), JsonArray(emptyList())))
                    try {
                        val estimate = FeeEstimator.estimateFeeHistory(requestHttp(provider, "eth_feeHistory", params))
                        val current = synchronized(lock) {
                            if (!isCurrent() || estimate.blockNumber != latestObservation?.blockNumber) {
                                false
                            } else {
                                mutableState.value = mutableState.value.withEstimate(estimate)
                                true
                            }
                        }
                        if (current) break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        // Try the next provider. A usable provisional estimate stays available.
                    }
                }
            }
        }

        private suspend fun requestHttp(provider: Provider, method: String, params: JsonArray): JsonElement? =
            Rpc.requestHttp(http, provider.url, method, params, config.timeoutMs, clock())

        private fun isFresh(observation: Observation): Boolean =
            clock() - observation.timestampMs < config.staleAfterMs

        private fun setStatus(message: String, mode: ConnectionMode) {
            val live = wsProviderName
            val latest = if (live != null) latestObservation else latestHttpObservation
            mutableState.value = when {
                mode != ConnectionMode.DOWN || latest == null || !isFresh(latest) ->
                    mutableState.value.copy(status = message, mode = mode)
                live != null -> mutableState.value.copy(status = "Live via $live", mode = ConnectionMode.WS)
                else -> mutableState.value.copy(status = "HTTP via ${latest.providerName}", mode = ConnectionMode.HTTP)
            }
        }

        private fun update(action: () -> Unit) {
            synchronized(lock) {
                if (isCurrent()) action()
            }
        }

        private fun isCurrent(): Boolean = activeRun === this && job.isActive
    }

    private companion object {
        val LATEST_BLOCK_PARAMS = JsonArray(listOf(JsonPrimitive("latest"), JsonPrimitive(false)))
    }
}
