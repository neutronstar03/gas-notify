package dev.ns03.gasnotify.service

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            NotificationRenderer.ACTION_COPY -> copyForecast(context)
            NotificationRenderer.ACTION_STOP -> context.stopService(Intent(context, GasMonitorService::class.java))
            NotificationRenderer.ACTION_DISMISSED -> GasMonitorService.markSecondaryDismissed(MonitorHolder.state.value.latest?.blockNumber)
        }
    }
}

/** Copies the rounded-up forecast, same value as the Chrome widget. Returns false when not copyable. */
fun copyForecast(context: Context): Boolean {
    val state = MonitorHolder.state.value
    val text = state.forecastText()?.takeIf { state.canCopy(System.currentTimeMillis()) } ?: return false
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Gas forecast", text))
    // Android 13+ shows its own clipboard confirmation.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) Toast.makeText(context, "Copied $text", Toast.LENGTH_SHORT).show()
    return true
}
