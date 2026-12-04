package dev.ns03.gasnotify.service

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import dev.ns03.gasnotify.core.GasMonitor
import dev.ns03.gasnotify.core.RpcConfig
import dev.ns03.gasnotify.settings.AppSettings
import dev.ns03.gasnotify.settings.NotificationStyle
import dev.ns03.gasnotify.settings.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.math.BigDecimal
import java.math.BigInteger
import java.util.concurrent.TimeUnit

/**
 * Session-scoped foreground service: runs [GasMonitor] and keeps the notification(s) current.
 * Pauses networking while the screen is off (setting) and restarts on default network changes.
 */
class GasMonitorService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val monitorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var monitor: GasMonitor
    private lateinit var renderer: NotificationRenderer
    private lateinit var notifications: NotificationManager
    private var settings = AppSettings()
    private var interactive = true
    private var paused = false
    private var started = false
    private var lastView: NotificationView? = null
    private var currentNetwork: Network? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var demoFeeWei: BigInteger? = null
    private var demoJob: Job? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    interactive = false
                    if (settings.pauseWhenScreenOff) pauseMonitor()
                }
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> {
                    interactive = true
                    if (paused) startMonitor()
                }
            }
            render()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        notifications = getSystemService(NotificationManager::class.java)
        renderer = NotificationRenderer(this).also { it.ensureChannel() }
        val config = RpcConfig.parse(assets.open("rpc.json").bufferedReader().use { it.readText() })
        val http = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).build()
        monitor = GasMonitor(config, http)
        interactive = getSystemService(PowerManager::class.java).isInteractive
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == NotificationRenderer.ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val rendered = renderer.render(renderer.view(monitor.state.value, settings, System.currentTimeMillis()))
        startInForeground(rendered.primary)
        if (!started) begin()
        if (intent?.action == ACTION_ICON_TEST) runIconTest()
        return START_NOT_STICKY
    }

    /** Cycles the status bar icon through every band so it can be judged on the real device. */
    private fun runIconTest() {
        demoJob?.cancel()
        demoJob = scope.launch {
            for (gwei in ICON_TEST_GWEI) {
                demoFeeWei = BigDecimal(gwei).movePointRight(9).toBigInteger()
                render()
                delay(ICON_TEST_STEP_MS)
            }
            demoFeeWei = null
            render()
        }
    }

    private fun begin() {
        started = true
        secondaryDismissed = false
        MonitorHolder.setRunning(true)
        scope.launch {
            SettingsRepository(this@GasMonitorService).settings.collect { value ->
                settings = value
                if (!value.pauseWhenScreenOff && paused) startMonitor()
                render()
            }
        }
        scope.launch {
            monitor.state.collect { state ->
                MonitorHolder.publish(state)
                render()
            }
        }
        scope.launch {
            // Age ticks once per second while someone can look at the shade.
            while (isActive) {
                delay(1000 - System.currentTimeMillis() % 1000)
                if (interactive) render()
            }
        }
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        })
        registerNetworkCallback()
        if (interactive || !settings.pauseWhenScreenOff) startMonitor() else paused = true
    }

    private fun startMonitor() {
        paused = false
        monitor.start(monitorScope)
    }

    private fun pauseMonitor() {
        paused = true
        monitor.stop()
    }

    private fun registerNetworkCallback() {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch {
                    val previous = currentNetwork
                    currentNetwork = network
                    // Wi-Fi <-> mobile switch: reconnect now instead of waiting for the no-head timeout.
                    if (previous != null && previous != network && !paused) startMonitor()
                }
            }
        }
        connectivity.registerDefaultNetworkCallback(callback)
        networkCallback = callback
    }

    private fun render() {
        if (!started) return
        val state = monitor.state.value
        val view = renderer.view(state, settings, System.currentTimeMillis(), demoFeeWei)
        if (view == lastView) return
        val styleChanged = lastView?.style != view.style
        lastView = view
        val rendered = renderer.render(view)
        notifications.notify(NotificationRenderer.PRIMARY_ID, rendered.primary)
        val secondary = rendered.secondary
        if (secondary == null) {
            notifications.cancel(NotificationRenderer.SECONDARY_ID)
            return
        }
        if (styleChanged) secondaryDismissed = false
        // A swiped-away card comes back with the next block.
        if (secondaryDismissed && state.latest?.blockNumber == dismissedAtBlock) return
        secondaryDismissed = false
        notifications.notify(NotificationRenderer.SECONDARY_ID, secondary)
    }

    private fun startInForeground(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NotificationRenderer.PRIMARY_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NotificationRenderer.PRIMARY_ID, notification)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        monitor.stop()
        monitorScope.cancel()
        if (started) {
            unregisterReceiver(screenReceiver)
            networkCallback?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        notifications.cancel(NotificationRenderer.PRIMARY_ID)
        notifications.cancel(NotificationRenderer.SECONDARY_ID)
        MonitorHolder.setRunning(false)
        super.onDestroy()
    }

    companion object {
        private const val ACTION_ICON_TEST = "dev.ns03.gasnotify.ICON_TEST"
        private const val ICON_TEST_STEP_MS = 3000L
        private val ICON_TEST_GWEI = listOf("0.0042", "0.0821", "0.142", "0.5403", "0.9995", "1.243", "9.999", "12.47", "143.2")

        @Volatile private var secondaryDismissed = false
        @Volatile private var dismissedAtBlock: BigInteger? = null

        fun markSecondaryDismissed(block: BigInteger?) {
            dismissedAtBlock = block
            secondaryDismissed = true
        }

        fun start(context: Context) {
            context.startForegroundService(Intent(context, GasMonitorService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, GasMonitorService::class.java))
        }

        fun testIcon(context: Context) {
            context.startForegroundService(Intent(context, GasMonitorService::class.java).setAction(ACTION_ICON_TEST))
        }
    }
}
