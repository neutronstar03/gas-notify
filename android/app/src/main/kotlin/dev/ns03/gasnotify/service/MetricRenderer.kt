package dev.ns03.gasnotify.service

import android.app.Notification
import androidx.annotation.RequiresApi

/** Android 17 (API 37) MetricStyle: forecast is the critical metric used by the status bar chip. */
@RequiresApi(37)
internal object MetricRenderer {
    fun apply(builder: Notification.Builder, v: NotificationView) {
        builder.setStyle(
            Notification.MetricStyle()
                .addMetric(Notification.Metric(Notification.Metric.FixedText(v.value, "gwei"), "Forecast"))
                .addMetric(Notification.Metric(Notification.Metric.FixedText(v.age), "Block age"))
                .setCriticalMetric(0),
        )
    }
}
