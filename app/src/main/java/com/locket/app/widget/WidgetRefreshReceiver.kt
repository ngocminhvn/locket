package com.locket.app.widget

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Battery-saving policy: an inexact hourly alarm (the original used 8 minutes).
 * Choose this single local scheduling path; do not also run a periodic job.
 * No exact-alarm permission, foreground service or Doze bypass.
 */
class WidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> {
                cancelAlarm(context)
                WidgetRefreshJob.schedule(context, immediate = hasWidgets(context))
            }
            ALARM_WIDGET_UPDATE, NOTIFICATION_WIDGET_UPDATE -> {
                if (hasWidgets(context)) WidgetRefreshJob.schedule(context, immediate = true)
                else WidgetRefreshJob.cancel(context)
            }
        }
    }

    companion object {
        const val ALARM_WIDGET_UPDATE = "ALARM_WIDGET_UPDATE"
        const val NOTIFICATION_WIDGET_UPDATE = "NOTIFICATION_WIDGET_UPDATE"
        private const val INTERVAL_MS = 3_600_000L
        private const val REQUEST_CODE = 41203
        private val lock = Any()

        internal fun hasWidgets(context: Context): Boolean =
            AppWidgetManager.getInstance(context).getAppWidgetIds(
                ComponentName(context, LocketWidgetProvider::class.java)).isNotEmpty()

        private fun alarmIntent(context: Context) =
            Intent(context, WidgetRefreshReceiver::class.java).setAction(ALARM_WIDGET_UPDATE)

        internal fun ensureAlarm(context: Context) = synchronized(lock) {
            if (!hasWidgets(context)) return@synchronized
            val manager = context.getSystemService(AlarmManager::class.java) ?: return@synchronized
            if (PendingIntent.getBroadcast(context, REQUEST_CODE, alarmIntent(context),
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE) != null) return@synchronized
            val pending = PendingIntent.getBroadcast(context, REQUEST_CODE, alarmIntent(context),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            manager.setInexactRepeating(AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + INTERVAL_MS, INTERVAL_MS, pending)
        }

        internal fun cancelAlarm(context: Context) = synchronized(lock) {
            val pending = PendingIntent.getBroadcast(context, REQUEST_CODE, alarmIntent(context),
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
            if (pending != null) {
                context.getSystemService(AlarmManager::class.java)?.cancel(pending)
                pending.cancel()
            }
        }
    }
}
