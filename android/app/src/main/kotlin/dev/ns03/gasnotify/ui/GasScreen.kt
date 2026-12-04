package dev.ns03.gasnotify.ui

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.ns03.gasnotify.core.ConnectionMode
import dev.ns03.gasnotify.core.Format
import dev.ns03.gasnotify.core.GasState
import dev.ns03.gasnotify.service.GasMonitorService
import dev.ns03.gasnotify.service.MonitorHolder
import dev.ns03.gasnotify.service.copyForecast
import dev.ns03.gasnotify.settings.Accent
import dev.ns03.gasnotify.settings.AppSettings
import dev.ns03.gasnotify.settings.MetricSupport
import dev.ns03.gasnotify.settings.NotificationStyle
import dev.ns03.gasnotify.settings.SettingsRepository
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val BgBody = Color(0xFF0F1218)

/** The app screen shows only the latest blocks; the monitor keeps a longer history in memory. */
private const val VISIBLE_BLOCKS = 6
private val Surface = Brush.verticalGradient(listOf(Color(0xFA141821), Color(0xFA0E1118)))
private val Border = Color(0x14FFFFFF)
private val RowBg = Color(0x0AFFFFFF)
private val TextPrimary = Color(0xFFF8FAFC)
private val TextSecondary = Color(0xFF94A3B8)
private val HttpColor = Color(0xFFFBBF24)
private val DownColor = Color(0xFFFB7185)

@Composable
fun GasScreen(resumeTick: Int) {
    val context = LocalContext.current
    val repo = remember { SettingsRepository(context) }
    val settings by repo.settings.collectAsState(initial = AppSettings())
    val state by MonitorHolder.state.collectAsState()
    val running by MonitorHolder.running.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000 - now % 1000)
        }
    }
    val accent = Color(settings.accent.argb)

    MaterialTheme(colorScheme = darkColorScheme(primary = accent, onPrimary = BgBody, background = BgBody, surface = BgBody)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().background(BgBody).safeDrawingPadding().padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item { Spacer(Modifier.size(4.dp)) }
            item { WidgetCard(state, now, accent) }
            item {
                if (running) {
                    OutlinedButton(onClick = { GasMonitorService.stop(context) }, modifier = Modifier.fillMaxWidth(), border = BorderStroke(1.dp, accent)) {
                        Text("Stop monitoring", color = accent)
                    }
                } else {
                    Button(onClick = { GasMonitorService.start(context) }, modifier = Modifier.fillMaxWidth()) {
                        Text("Start monitoring", fontWeight = FontWeight.Bold)
                    }
                }
            }
            item { SettingsCard(settings, repo, accent) }
            item { SetupCard(resumeTick, accent) }
            item { Spacer(Modifier.size(16.dp)) }
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth()
            .border(1.dp, Border, RoundedCornerShape(14.dp))
            .background(Surface, RoundedCornerShape(14.dp)),
    ) { content() }
}

@Composable
private fun WidgetCard(state: GasState, now: Long, accent: Color) {
    val context = LocalContext.current
    val stale = state.isStale(now)
    val latest = state.latest
    val canCopy = state.canCopy(now)
    val dot = when {
        stale -> DownColor
        state.mode == ConnectionMode.WS -> accent
        state.mode == ConnectionMode.HTTP -> HttpColor
        else -> DownColor
    }
    Card {
        Row(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.14f), Color.Transparent)), RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(26.dp).background(accent.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) { Text("⛽", fontSize = 13.sp) }
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text("Gas Notify", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Text(if (stale) "Data stale · reconnecting" else state.status, color = TextSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Box(Modifier.size(10.dp).background(dot, CircleShape))
        }

        val forecast = state.forecastText()
        Row(
            Modifier.padding(horizontal = 10.dp).fillMaxWidth()
                .border(1.dp, Border, RoundedCornerShape(10.dp))
                .background(if (canCopy) accent.copy(alpha = 0.12f) else RowBg, RoundedCornerShape(10.dp))
                .clickable(enabled = canCopy) { copyForecast(context) }
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Forecast", color = TextSecondary, fontSize = 11.sp)
                Text(
                    when {
                        canCopy && forecast != null -> "$forecast gwei"
                        stale -> "Unavailable"
                        else -> "Connecting…"
                    },
                    color = if (canCopy) accent else TextPrimary, fontWeight = FontWeight.Bold, fontSize = 22.sp,
                )
                val note = when {
                    canCopy -> if (state.estimate?.provisional == true) "Provisional" else null
                    stale -> "Waiting for fresh data"
                    latest != null -> "Waiting for fee estimate"
                    else -> "Waiting for network"
                }
                if (note != null) Text(note, color = TextSecondary, fontSize = 11.sp)
            }
            Icon(Icons.Outlined.ContentCopy, contentDescription = "Copy forecast", tint = if (canCopy) accent else TextSecondary.copy(alpha = 0.4f))
        }

        Column(Modifier.padding(10.dp).alpha(if (stale) 0.6f else 1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val rows = state.recent.take(VISIBLE_BLOCKS).ifEmpty { null }
            if (rows == null) {
                repeat(VISIBLE_BLOCKS) { BlockRow("—", "— gwei", "—", latest = false, accent = accent, placeholder = true) }
            } else {
                rows.forEachIndexed { index, item ->
                    BlockRow(
                        block = "x" + item.blockNumber.toString().takeLast(4).padStart(4, '0'),
                        fee = Format.formatWeiGwei(item.baseFeeWei) + " gwei",
                        age = Format.formatAge(item.timestampMs, now),
                        latest = index == 0, accent = accent, placeholder = false,
                    )
                }
            }
        }

        Text(
            latest?.let { "Received ${Format.formatAge(it.receivedAtMs, now)} ago · ${it.providerName}" } ?: "Waiting for first block…",
            color = TextSecondary, fontSize = 11.sp, modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
        )
    }
}

@Composable
private fun BlockRow(block: String, fee: String, age: String, latest: Boolean, accent: Color, placeholder: Boolean) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (latest) accent.copy(alpha = 0.12f) else RowBg, RoundedCornerShape(10.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp)
            .alpha(if (placeholder) 0.2f else 1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(block, color = TextSecondary, fontSize = 12.sp, modifier = Modifier.width(52.dp))
        Text(fee, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Text(age, color = TextSecondary, fontSize = 12.sp)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 4.dp))
}

@Composable
private fun SettingsCard(settings: AppSettings, repo: SettingsRepository, accent: Color) {
    val scope = rememberCoroutineScope()
    Card {
        SectionTitle("Settings")
        Text("Accent", color = TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp))
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Accent.entries.forEach { option ->
                val selected = option == settings.accent
                Box(
                    Modifier.size(32.dp)
                        .border(2.dp, if (selected) TextPrimary else Color.Transparent, CircleShape)
                        .padding(4.dp)
                        .background(Color(option.argb), CircleShape)
                        .clickable { scope.launch { repo.setAccent(option) } },
                )
            }
        }
        Text("Notification style", color = TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 12.dp))
        NotificationStyle.entries.forEach { style ->
            val enabled = style != NotificationStyle.METRIC || MetricSupport.available
            val selected = style == settings.style
            Row(
                Modifier.fillMaxWidth()
                    .clickable(enabled = enabled) { scope.launch { repo.setStyle(style) } }
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .alpha(if (enabled) 1f else 0.4f),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(16.dp).border(2.dp, if (selected) accent else TextSecondary, CircleShape).padding(4.dp)
                        .background(if (selected) accent else Color.Transparent, CircleShape),
                )
                Column(Modifier.padding(start = 12.dp)) {
                    Text(style.label, color = TextPrimary, fontSize = 14.sp)
                    Text(if (enabled) style.description else "Requires Android 17", color = TextSecondary, fontSize = 11.sp)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Pause when screen off", color = TextPrimary, fontSize = 14.sp)
                Text("Saves battery; reconnects in about a second on unlock", color = TextSecondary, fontSize = 11.sp)
            }
            Switch(
                checked = settings.pauseWhenScreenOff,
                onCheckedChange = { value -> scope.launch { repo.setPauseWhenScreenOff(value) } },
                colors = SwitchDefaults.colors(checkedTrackColor = accent, checkedThumbColor = BgBody),
            )
        }
        val context = LocalContext.current
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            OutlinedButton(
                onClick = { GasMonitorService.testIcon(context) },
                modifier = Modifier.fillMaxWidth(),
                border = BorderStroke(1.dp, accent),
            ) {
                Text("Test status bar icon", color = accent)
            }
            Text(
                "Custom compact style: shows 9 sample values, 3 s each, from 0.0042 to 143 gwei",
                color = TextSecondary, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

@Composable
private fun SetupCard(resumeTick: Int, accent: Color) {
    val context = LocalContext.current
    var permissionTick by remember { mutableLongStateOf(0L) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { permissionTick++ }
    val notificationsOk = remember(resumeTick, permissionTick) { hasNotificationPermission(context) }
    val promoted = remember(resumeTick) { canPostPromoted(context) }
    val batteryOk = remember(resumeTick) { context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName) }

    LaunchedEffect(Unit) {
        if (!hasNotificationPermission(context) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    Card {
        SectionTitle("Setup")
        CheckRow(
            "Notifications", if (notificationsOk) "Allowed" else "Required to show the gas price", notificationsOk, accent,
            action = if (notificationsOk) null else "Allow" to {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                else context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            },
        )
        CheckRow(
            "Live Updates (status bar chip)",
            when (promoted) { true -> "Allowed"; false -> "Disabled for this app"; null -> "Not supported on this Android version" },
            promoted == true, accent,
            action = if (promoted == false) "Settings" to {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            } else null,
        )
        CheckRow(
            "Battery", if (batteryOk) "Unrestricted" else "Optimized: set Unrestricted if you disable the screen-off pause", batteryOk, accent,
            action = "Settings" to {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
            },
        )
        Text(
            "Xiaomi/HyperOS: App info → Autostart on, Battery saver → No restrictions; lock the app in Recents.",
            color = TextSecondary, fontSize = 11.sp, modifier = Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = 4.dp),
        )
    }
}

@Composable
private fun CheckRow(title: String, detail: String, ok: Boolean, accent: Color, action: Pair<String, () -> Unit>?) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(if (ok) accent else HttpColor, CircleShape))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, color = TextPrimary, fontSize = 14.sp)
            Text(detail, color = TextSecondary, fontSize = 11.sp)
        }
        if (action != null) {
            OutlinedButton(onClick = action.second, border = BorderStroke(1.dp, accent), colors = ButtonDefaults.outlinedButtonColors(contentColor = accent)) {
                Text(action.first)
            }
        }
    }
}

private fun hasNotificationPermission(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
    } else {
        context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    }

/** null when the platform has no promoted-notification API (before Android 16). */
private fun canPostPromoted(context: Context): Boolean? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
        runCatching { context.getSystemService(NotificationManager::class.java).canPostPromotedNotifications() }.getOrNull()
    } else {
        null
    }
