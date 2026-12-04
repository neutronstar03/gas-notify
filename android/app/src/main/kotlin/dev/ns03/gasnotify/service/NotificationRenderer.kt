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
import dev.ns03.gasnotify.core.StatusIconLabel
import dev.ns03.gasnotify.settings.AppSettings
import dev.ns03.gasnotify.settings.MetricSupport
import dev.ns03.gasnotify.settings.NotificationStyle
import dev.ns03.gasnotify.ui.MainActivity
import java.math.BigInteger

/** Data shown in every notification variant, also used as a change key. */
data class NotificationView(
    val value: String,
    val age: String,
    val dotColor: Int,
    val canCopy: Boolean,
    val stale: Boolean,
    val accent: Int,
    val style: NotificationStyle,
    /** Status bar icon text; null shows the static fuel pump. */
    val icon: StatusIconLabel?,
)

class RenderedNotifications(val view: NotificationView, val primary: Notification, val secondary: Notification?)

class NotificationRenderer(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var iconCache: Pair<StatusIconLabel, Icon>? = null

    fun ensureChannel() {
        val channel = NotificationChannel(CHANNEL_ID, "Live gas price", NotificationManager.IMPORTANCE_LOW).apply {
            description = "Ongoing Ethereum gas forecast while monitoring is active"
            setShowBadge(false)
            enableVibration(false)
            setSound(null, null)
        }
        manager.createNotificationChannel(channel)
    }

    /** [demoFeeWei] overrides the forecast while the icon test cycles sample values. */
    fun view(state: GasState, settings: AppSettings, nowMs: Long, demoFeeWei: BigInteger? = null): NotificationView {
        val stale = state.isStale(nowMs) && demoFeeWei == null
        val accent = settings.accent.argb
        val dot = when {
            stale -> DOWN_COLOR
            state.mode == ConnectionMode.WS -> accent
            state.mode == ConnectionMode.HTTP -> HTTP_COLOR
            else -> DOWN_COLOR
        }
        val style = settings.style.takeIf { it != NotificationStyle.METRIC || MetricSupport.available } ?: NotificationStyle.DUAL
        return NotificationView(
            value = demoFeeWei?.let { Format.formatWeiGwei(it, roundUp = true) } ?: (if (stale) null else state.forecastText()) ?: "—",
            age = state.latest?.let { Format.formatAge(it.timestampMs, nowMs) } ?: "—",
            dotColor = dot,
            canCopy = demoFeeWei == null && state.canCopy(nowMs),
            stale = stale,
            accent = accent,
            style = style,
            icon = (demoFeeWei ?: state.estimate?.takeIf { !stale && state.forecastText() != null }?.feeWei)?.let(StatusIconLabel::of),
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
        val icon = if (dynamicIcon) v.icon?.let(::statusIcon) else null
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
     * White-on-transparent status bar icon built from [StatusIconLabel].
     *
     * SystemUI scales the bitmap uniformly into a square slot and keeps only its alpha, so glyphs
     * are drawn at natural proportions, slightly emboldened, and as large as the square allows.
     * Below 1 gwei the leading zeros sit small above the significant digits; above 1 gwei the
     * decimal mark is a narrow drawn square instead of a full-width "." glyph.
     */
    private fun statusIcon(label: StatusIconLabel): Icon {
        iconCache?.let { (key, icon) -> if (key == label) return icon }
        val size = (24 * context.resources.displayMetrics.density).toInt().coerceAtLeast(72).toFloat()
        val big = iconPaint()
        val small = iconPaint()
        val bitmap = Bitmap.createBitmap(size.toInt(), size.toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val prefix = label.prefix
        if (prefix != null) {
            fitStacked(big, small, prefix, label.digits, size * ICON_FILL)
            val bigCap = capHeight(big)
            val smallCap = capHeight(small)
            val gap = bigCap * STACK_GAP
            val top = (size - (smallCap + gap + bigCap)) / 2f
            val left = (size - maxOf(big.measureText(label.digits), small.measureText(prefix))) / 2f
            canvas.drawText(prefix, left, top + smallCap, small)
            canvas.drawText(label.digits, left, top + smallCap + gap + bigCap, big)
        } else {
            val split = label.decimalAfter
            val head = if (split == null) label.digits else label.digits.substring(0, split)
            val tail = if (split == null) "" else label.digits.substring(split)
            fun width(): Float {
                val cap = capHeight(big)
                val mark = if (split == null) 0f else cap * (DOT_SIZE + 2 * DOT_GAP)
                return big.measureText(head) + mark + big.measureText(tail)
            }
            big.textSize = size * 2
            while ((width() > size * ICON_FILL || capHeight(big) > size * ICON_FILL) && big.textSize > 8f) big.textSize -= 1f
            big.strokeWidth = big.textSize * STROKE
            val cap = capHeight(big)
            val baseline = (size + cap) / 2f
            var x = (size - width()) / 2f
            canvas.drawText(head, x, baseline, big)
            x += big.measureText(head)
            if (split != null) {
                val dot = cap * DOT_SIZE
                x += cap * DOT_GAP
                canvas.drawRect(x, baseline - dot, x + dot, baseline, big)
                x += dot + cap * DOT_GAP
                canvas.drawText(tail, x, baseline, big)
            }
        }
        return Icon.createWithBitmap(bitmap).also { iconCache = label to it }
    }

    /**
     * Largest digits that fit the square, then the largest prefix that fits above them, between
     * [PREFIX_MIN] and [PREFIX_MAX] of the digit size. Three digits are width-bound and leave
     * vertical room, so their "0." prefix grows; two digits share the height with a smaller one.
     */
    private fun fitStacked(big: Paint, small: Paint, prefix: String, digits: String, limit: Float) {
        big.textSize = limit * 2
        while (big.textSize > 8f) {
            if (big.measureText(digits) <= limit) {
                val room = limit - capHeight(big) * (1 + STACK_GAP)
                small.textSize = big.textSize * PREFIX_MAX
                while (small.textSize > big.textSize * PREFIX_MIN && (capHeight(small) > room || small.measureText(prefix) > limit)) {
                    small.textSize -= 1f
                }
                if (capHeight(small) <= room && small.measureText(prefix) <= limit) break
            }
            big.textSize -= 1f
        }
        big.strokeWidth = big.textSize * STROKE
        small.strokeWidth = small.textSize * STROKE
    }

    private fun iconPaint() = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        style = Paint.Style.FILL_AND_STROKE
        strokeJoin = Paint.Join.ROUND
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
        private const val ICON_FILL = 0.96f
        private const val PREFIX_MAX = 0.7f
        private const val PREFIX_MIN = 0.45f
        private const val STACK_GAP = 0.18f
        private const val DOT_SIZE = 0.2f
        private const val DOT_GAP = 0.1f
        private const val STROKE = 0.03f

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
