package com.dieselheater.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import com.dieselheater.app.MainActivity
import com.dieselheater.app.R
import java.util.concurrent.atomic.AtomicInteger

/**
 * Channels and notifications. "heater" is the ongoing one (IMPORTANCE_LOW, silent); "alerts" is IMPORTANCE_HIGH
 * with one short vibration and no sound. Posting is best effort: with POST_NOTIFICATIONS denied the system just
 * drops them, and the app still works (alerts then show in the app, from the controller's alerts flow).
 */
object Notifications {
    const val CHANNEL_HEATER = "heater"
    const val CHANNEL_HEATER_MIN = "heater_min"       // the ongoing notification when the user turned the status notification off
    const val CHANNEL_ALERTS = "alerts"
    const val ONGOING_ID = 1
    private const val ALERT_ID_BASE = 100
    private const val ALERT_IDS = 50                       // oldest alerts are replaced after this many
    private val nextAlert = AtomicInteger()

    private val VIBRATION = longArrayOf(0, 350)             // one buzz

    fun createChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_HEATER, "Heater", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Shown while the app is connected to the heater"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_HEATER_MIN, "Heater (minimal)", NotificationManager.IMPORTANCE_MIN).apply {
                description = "The status notification when it is turned off in the app: Android still needs one while connected"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Faults, low fuel, lost link during a programme, programme results"
                setSound(null, null)
                enableVibration(true)
                vibrationPattern = VIBRATION
            },
        )
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun serviceAction(context: Context, action: String, code: Int, id: String?): PendingIntent = PendingIntent.getService(
        context, code, Intent(context, HeaterService::class.java).setAction(action).setIdentifier(id),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun actionOf(a: NotifAction): Pair<String, String> = when (a) {
        NotifAction.STOP -> HeaterService.ACTION_STOP to "Stop"
        NotifAction.EMERGENCY_STOP -> HeaterService.ACTION_EMERGENCY_STOP to "Emergency stop"
        NotifAction.DISCONNECT -> HeaterService.ACTION_DISCONNECT to "Disconnect"
        NotifAction.ABANDON -> HeaterService.ACTION_ABANDON to "Abandon"
    }

    /** The ongoing notification for [model] (what the foreground service shows). */
    fun ongoing(context: Context, model: NotificationModel, quiet: Boolean = false): Notification {
        val b = Notification.Builder(context, if (quiet) CHANNEL_HEATER_MIN else CHANNEL_HEATER)
            .setSmallIcon(R.drawable.ic_stat_heater)
            .setContentTitle(model.title)
            .setContentText(model.text)
            .setContentIntent(openApp(context))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        val end = model.endsAtMs
        if (end != null) {
            // the system counts the programme down itself: nothing is re-posted each second
            b.setWhen(end).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
        } else {
            b.setShowWhen(false)
        }
        model.progress?.let { (done, total) -> b.setProgress(total, done, false) }
        for ((i, a) in model.actions.withIndex()) {
            val (action, label) = actionOf(a)
            b.addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(context, R.drawable.ic_stat_heater), label, serviceAction(context, action, i + 1, model.buttonId),
                )
                    .setAuthenticationRequired(a == NotifAction.DISCONNECT || a == NotifAction.ABANDON)
                    .build(),
            )
        }
        return b.build()
    }

    /** One notification per occurrence on the alerts channel. Never throws. */
    fun postAlert(context: Context, title: String, text: String) {
        try {
            val n = Notification.Builder(context, CHANNEL_ALERTS)
                .setSmallIcon(R.drawable.ic_stat_heater)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(openApp(context))
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_STATUS)
                .build()
            val id = ALERT_ID_BASE + Math.floorMod(nextAlert.getAndIncrement(), ALERT_IDS)
            context.getSystemService(NotificationManager::class.java).notify(id, n)
        } catch (e: RuntimeException) {
            // denied or unavailable: the alert is still in the app
        }
    }

    fun updateOngoing(context: Context, model: NotificationModel, quiet: Boolean = false) {
        try {
            context.getSystemService(NotificationManager::class.java).notify(ONGOING_ID, ongoing(context, model, quiet))
        } catch (e: RuntimeException) {
            // POST_NOTIFICATIONS denied: the foreground service keeps running without a visible notification
        }
    }
}
