package dev.ns03.gasnotify.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.os.Build
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.RemoteViews
import dev.ns03.gasnotify.R
import dev.ns03.gasnotify.core.ConnectionMode
import dev.ns03.gasnotify.core.Format
import dev.ns03.gasnotify.core.GasState
import dev.ns03.gasnotify.settings.AppSettings
import dev.ns03.gasnotify.settings.MetricSupport
import dev.ns03.gasnotify.settings.NotificationStyle
import dev.ns03.gasnotify.ui.MainActivity

/** Data shown in every notification variant, also used as a change key. */
data class NotificationView(
    val value: String,
    val age: String,
    val dotColor: Int,
    val canCopy: Boolean,
    val stale: Boolean,
    val accent: Int,
    val style: NotificationStyle,
)

class RenderedNotifications(val view: NotificationView, val primary: Notification, val secondary: Notification?)

class NotificationRenderer(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var iconCache: Pair<String, Icon>? = null

    fun ensureChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Live gas price", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Ongoing Ethereum gas forecast while monitoring is active"
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    fun view(state: GasState, settings: AppSettings, nowMs: Long): NotificationView {
        val stale = state.isStale(nowMs)
        val accent = settings.accent.argb
        val dot = when {
            stale -> DOWN_COLOR
            state.mode == ConnectionMode.WS -> accent
            state.mode == ConnectionMode.HTTP -> HTTP_COLOR
            else -> DOWN_COLOR
        }
        val style = settings.style.takeIf { it != NotificationStyle.METRIC || MetricSupport.available } ?: NotificationStyle.DUAL
        return NotificationView(
            value = (if (stale) null else state.forecastText()) ?: "—",
            age = state.latest?.let { Format.formatAge(it.timestampMs, nowMs) } ?: "—",
            dotColor = dot,
            canCopy = state.canCopy(nowMs),
            stale = stale,
            accent = accent,
            style = style,
        )
    }

    fun render(v: NotificationView): RenderedNotifications = when (v.style) {
        NotificationStyle.DUAL -> RenderedNotifications(v, chip(v, minimal = true), custom(v, dynamicIcon = false))
        NotificationStyle.STANDARD_CHIP -> RenderedNotifications(v, chip(v, minimal = false), null)
        NotificationStyle.CUSTOM_COMPACT -> RenderedNotifications(v, custom(v, dynamicIcon = true), null)
        NotificationStyle.METRIC -> RenderedNotifications(v, metric(v), null)
    }

    private fun base(): Notification.Builder = Notification.Builder(context, CHANNEL_ID)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setShowWhen(false)
        .setCategory(Notification.CATEGORY_STATUS)
        .setLocalOnly(true)
        .setVisibility(Notification.VISIBILITY_PUBLIC)
        .setContentIntent(contentIntent())
        .apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }
        }

    /** Standard template eligible for Android 16 Live Update promotion (status bar chip). */
    private fun chip(v: NotificationView, minimal: Boolean): Notification {
        val builder = base()
            .setSmallIcon(R.drawable.ic_stat_gas)
            .setContentTitle("${v.value} gwei")
            .setContentText(dotText(v))
            .setColor(v.accent)
        if (minimal) {
            builder.setGroup(GROUP).setSortKey("0")
        } else {
            if (v.canCopy) builder.addAction(copyAction())
            builder.addAction(stopAction())
        }
        requestPromotion(builder, v)
        return builder.build()
    }

    /** Custom RemoteViews mimicking the Chrome widget forecast card. */
    private fun custom(v: NotificationView, dynamicIcon: Boolean): Notification {
        val views = RemoteViews(context.packageName, R.layout.notification_compact).apply {
            setTextViewText(R.id.gn_value, v.value)
            setTextColor(R.id.gn_value, if (v.stale || v.value == "—") SECONDARY_TEXT else v.accent)
            setTextViewText(R.id.gn_age, v.age)
            setInt(R.id.gn_dot, "setColorFilter", v.dotColor)
            setInt(R.id.gn_copy_bg, "setColorFilter", v.accent)
            setViewVisibility(R.id.gn_copy, if (v.canCopy) View.VISIBLE else View.GONE)
            setOnClickPendingIntent(R.id.gn_copy, broadcast(ACTION_COPY, 1))
        }
        val builder = base()
            .setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(views)
            .setCustomBigContentView(views)
            .setContentTitle("${v.value} gwei")
            .setColor(v.accent)
            .addAction(stopAction())
            .setGroup(GROUP)
            .setSortKey("1")
            .setDeleteIntent(broadcast(ACTION_DISMISSED, 3))
        val icon = if (dynamicIcon) textIcon(v.value) else null
        if (icon != null) builder.setSmallIcon(icon) else builder.setSmallIcon(R.drawable.ic_stat_gas)
        return builder.build()
    }

    private fun metric(v: NotificationView): Notification {
        val builder = base()
            .setSmallIcon(R.drawable.ic_stat_gas)
            .setContentTitle("${v.value} gwei")
            .setContentText(dotText(v))
            .setColor(v.accent)
        if (Build.VERSION.SDK_INT >= 37) MetricRenderer.apply(builder, v)
        if (v.canCopy) builder.addAction(copyAction())
        builder.addAction(stopAction())
        requestPromotion(builder, v)
        return builder.build()
    }

    private fun requestPromotion(builder: Notification.Builder, v: NotificationView) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            // Live Updates are honoured from Android 16 QPR2; the catch covers early 36.0 builds.
            try {
                builder.setRequestPromotedOngoing(true)
                builder.setShortCriticalText(v.value.take(7))
            } catch (_: NoSuchMethodError) {
            }
        }
    }

    /** "● 08s" with the dot coloured by connection mode. */
    private fun dotText(v: NotificationView): CharSequence = SpannableStringBuilder("●  ${v.age}").apply {
        setSpan(ForegroundColorSpan(v.dotColor), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /**
     * White-on-transparent status bar icon: a slim bookmark marker plus the forecast, e.g. "▮.142".
     *
     * SystemUI scales the bitmap uniformly into a roughly square slot, so the text is limited by
     * width. Glyphs are condensed horizontally (textScaleX) to gain height at the same width, and
     * values below 1 gwei drop the leading zero so three decimals fit.
     */
    private fun textIcon(value: String): Icon? {
        val text = iconLabel(value) ?: return null
        iconCache?.let { (key, icon) -> if (key == text) return icon }
        val size = (24 * context.resources.displayMetrics.density).toInt().coerceAtLeast(48)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
            textAlign = Paint.Align.LEFT
            textScaleX = TEXT_SCALE_X
            letterSpacing = -0.02f
            textSize = size * 0.9f
        }
        val markWidth = size * 0.055f
        val gap = size * 0.05f
        val available = size - markWidth - gap
        while ((paint.measureText(text) > available || capHeight(paint) > size * 0.82f) && paint.textSize > 8f) paint.textSize -= 1f
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val cap = capHeight(paint)
        val baseline = (size + cap) / 2f
        val textWidth = paint.measureText(text)
        val left = (size - (markWidth + gap + textWidth)) / 2f
        val canvas = Canvas(bitmap)
        // Bookmark ribbon: a thin bar with a V notch at the bottom, as tall as the digits.
        val top = baseline - cap
        val notch = markWidth * 0.9f
        val ribbon = android.graphics.Path().apply {
            moveTo(left, top)
            lineTo(left + markWidth, top)
            lineTo(left + markWidth, baseline)
            lineTo(left + markWidth / 2f, baseline - notch)
            lineTo(left, baseline)
            close()
        }
        canvas.drawPath(ribbon, paint)
        canvas.drawText(text, left + markWidth + gap, baseline, paint)
        return Icon.createWithBitmap(bitmap).also { iconCache = text to it }
    }

    private fun capHeight(paint: Paint): Float {
        val bounds = android.graphics.Rect()
        paint.getTextBounds("0", 0, 1, bounds)
        return bounds.height().toFloat()
    }

    private fun contentIntent(): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun broadcast(action: String, code: Int): PendingIntent = PendingIntent.getBroadcast(
        context, code,
        Intent(context, NotificationActionReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun copyAction() = Notification.Action.Builder(
        Icon.createWithResource(context, R.drawable.ic_copy), "Copia", broadcast(ACTION_COPY, 1),
    ).build()

    private fun stopAction() = Notification.Action.Builder(
        Icon.createWithResource(context, R.drawable.ic_stop), "Stop", broadcast(ACTION_STOP, 2),
    ).build()

    companion object {
        // 0.895 of the width at 0.74 horizontal scale ≈ 1.21× the old glyph height.
        private const val TEXT_SCALE_X = 0.74f

        /** "0.14" → ".140", "1.2345" → "1.23", "12.5" → "12.5"; null when there is no value. */
        fun iconLabel(value: String): String? {
            val number = value.toBigDecimalOrNull() ?: return null
            return when {
                number < java.math.BigDecimal.ONE -> number.setScale(3, java.math.RoundingMode.CEILING).toPlainString().removePrefix("0")
                number < java.math.BigDecimal.TEN -> number.setScale(2, java.math.RoundingMode.CEILING).toPlainString()
                number < java.math.BigDecimal(100) -> number.setScale(1, java.math.RoundingMode.CEILING).toPlainString()
                else -> number.setScale(0, java.math.RoundingMode.CEILING).toPlainString()
            }
        }

        const val CHANNEL_ID = "gas_live"
        const val PRIMARY_ID = 1
        const val SECONDARY_ID = 2
        const val GROUP = "dev.ns03.gasnotify.live"
        const val ACTION_COPY = "dev.ns03.gasnotify.COPY"
        const val ACTION_STOP = "dev.ns03.gasnotify.STOP"
        const val ACTION_DISMISSED = "dev.ns03.gasnotify.DISMISSED"
        val HTTP_COLOR = 0xFFFBBF24.toInt()
        val DOWN_COLOR = 0xFFFB7185.toInt()
        val SECONDARY_TEXT = 0xFF94A3B8.toInt()
    }
}
