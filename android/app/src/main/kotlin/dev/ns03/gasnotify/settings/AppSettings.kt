package dev.ns03.gasnotify.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Accent colours shared with the Chrome widget (src/widget/settings.ts). */
enum class Accent(val label: String, val argb: Int) {
    GREEN("Green", 0xFF7CFFAF.toInt()),
    PEARL("Pearl Aqua", 0xFF78DAE4.toInt()),
    MAGENTA("Hyper Magenta", 0xFFB026FF.toInt()),
    FUCHSIA("Hot Fuchsia", 0xFFFF1654.toInt()),
    LIME("Lime Cream", 0xFFFFFD98.toInt()),
}

enum class NotificationStyle(val label: String, val description: String) {
    DUAL("Dual", "Status bar chip + widget card (two notifications)"),
    STANDARD_CHIP("Standard chip", "System template, Live Update chip"),
    CUSTOM_COMPACT("Custom compact", "Widget look, dynamic status bar icon"),
    METRIC("Metric", "Android MetricStyle, Live Update chip"),
}

data class AppSettings(
    val accent: Accent = Accent.GREEN,
    val style: NotificationStyle = NotificationStyle.CUSTOM_COMPACT,
    val pauseWhenScreenOff: Boolean = true,
)

private val Context.dataStore by preferencesDataStore(name = "settings")
private val ACCENT = stringPreferencesKey("accent")
private val STYLE = stringPreferencesKey("notification_style")
private val PAUSE = booleanPreferencesKey("pause_screen_off")

class SettingsRepository(context: Context) {
    private val store = context.applicationContext.dataStore

    val settings: Flow<AppSettings> = store.data.map { prefs ->
        AppSettings(
            accent = prefs[ACCENT]?.let { id -> Accent.entries.firstOrNull { it.name == id } } ?: Accent.GREEN,
            style = prefs[STYLE]?.let { id -> NotificationStyle.entries.firstOrNull { it.name == id } }
                ?.takeIf { it != NotificationStyle.METRIC || MetricSupport.available }
                ?: NotificationStyle.CUSTOM_COMPACT,
            pauseWhenScreenOff = prefs[PAUSE] ?: true,
        )
    }

    suspend fun setAccent(value: Accent) = store.edit { it[ACCENT] = value.name }
    suspend fun setStyle(value: NotificationStyle) = store.edit { it[STYLE] = value.name }
    suspend fun setPauseWhenScreenOff(value: Boolean) = store.edit { it[PAUSE] = value }
}

/** MetricStyle is selectable only when the running platform ships it. */
object MetricSupport {
    val available: Boolean by lazy {
        runCatching { Class.forName("android.app.Notification\$MetricStyle") }.isSuccess
    }
}
