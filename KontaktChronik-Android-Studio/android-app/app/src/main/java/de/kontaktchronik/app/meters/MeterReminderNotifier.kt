package de.kontaktchronik.app.meters

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import androidx.core.app.NotificationCompat
import de.kontaktchronik.app.R
import de.kontaktchronik.app.data.AppDatabase
import de.kontaktchronik.app.reminders.BirthdayNotificationHelper
import de.kontaktchronik.app.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

object MeterReminderNotifier {
    private const val PREFS_NAME = "remember_me_prefs"
    private const val NOTIFIED_KEY_PREFIX = "notified_meter_rem_"
    const val CHANNEL_ID = "remember_me_meter_reminder_v1"
    private const val ALARM_REQUEST_CODE = 840_250
    private const val NOTIF_BASE_ID = 720_000

    fun ensureChannel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_NOTIFICATION_EVENT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val channel = NotificationChannel(
            CHANNEL_ID,
            "⚡ Zähler-Erinnerungen",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Erinnert an das Ablesen von Gas-, Wasser- und Stromzählern"
            enableVibration(true)
            vibrationPattern = longArrayOf(0, 240, 120, 240)
            enableLights(true)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            if (soundUri != null) {
                setSound(soundUri, audioAttrs)
            }
        }
        nm.createNotificationChannel(channel)
    }

    fun scheduleNextMeterAlarmAsync(context: Context) {
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            scheduleNextMeterAlarm(appCtx)
        }
    }

    suspend fun scheduleNextMeterAlarm(context: Context) {
        val dao = AppDatabase.getInstance(context).dao()
        val reminders = dao.getAllMeterRemindersOnce().filter { it.enabled }
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return

        val intent = Intent(context, MeterAlarmReceiver::class.java).apply {
            action = MeterAlarmReceiver.ACTION_METER_CHECK
        }
        val cancelPi = PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )

        if (reminders.isEmpty()) {
            if (cancelPi != null) {
                alarmManager.cancel(cancelPi)
                cancelPi.cancel()
            }
            return
        }

        val zone = ZoneId.systemDefault()
        val now = ZonedDateTime.now(zone)
        var earliest: ZonedDateTime? = null

        for (rem in reminders) {
            val targetDate = MeterReminderMath.parseNextDate(rem, LocalDate.now())
            val triggerDate = targetDate.minusDays(rem.leadDays.coerceAtLeast(0).toLong())
            var candidate = triggerDate
                .atTime(rem.reminderHour.coerceIn(0, 23), rem.reminderMinute.coerceIn(0, 59))
                .atZone(zone)
            if (!candidate.isAfter(now)) {
                // Falls schon fällig oder verpasst, morgen zur gewählten Zeit erneut erinnern
                candidate = now.toLocalDate().plusDays(1)
                    .atTime(rem.reminderHour.coerceIn(0, 23), rem.reminderMinute.coerceIn(0, 59))
                    .atZone(zone)
            }
            if (earliest == null || candidate.isBefore(earliest)) {
                earliest = candidate
            }
        }

        val fireAt = earliest ?: return
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val triggerMillis = fireAt.toInstant().toEpochMilli()

        runCatching {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
            }
        }.onFailure {
            runCatching {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerMillis, pendingIntent)
            }
        }
    }

    suspend fun checkAndNotifyDueMeterReminders(context: Context): Int {
        if (!BirthdayNotificationHelper.hasNotificationPermission(context)) return 0
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean("meters_enabled", true)) return 0

        val today = LocalDate.now()
        val todayKey = "$NOTIFIED_KEY_PREFIX$today"
        val staleKeys = prefs.all.keys.filter { it.startsWith(NOTIFIED_KEY_PREFIX) && it != todayKey }
        if (staleKeys.isNotEmpty()) {
            val ed = prefs.edit()
            staleKeys.forEach { ed.remove(it) }
            ed.apply()
        }

        val alreadySent = prefs.getStringSet(todayKey, emptySet()).orEmpty().toMutableSet()
        val reminders = AppDatabase.getInstance(context).dao().getAllMeterRemindersOnce().filter { it.enabled }

        var sentCount = 0
        for (rem in reminders) {
            val targetDate = MeterReminderMath.parseNextDate(rem, today)
            val diff = ChronoUnit.DAYS.between(today, targetDate)
            if (diff <= rem.leadDays.coerceAtLeast(0).toLong()) {
                val token = rem.id.toString()
                if (alreadySent.add(token)) {
                    showReminderNotification(context, rem, diff)
                    sentCount++
                }
            }
        }
        if (sentCount > 0) {
            prefs.edit().putStringSet(todayKey, alreadySent).apply()
        }
        return sentCount
    }

    private fun showReminderNotification(
        context: Context,
        reminder: MeterReminderEntity,
        daysUntil: Long
    ) {
        ensureChannel(context)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val icon = meterIconForScope(reminder.meterType)
        val scopeLabel = meterLabelForScope(reminder.meterType)
        val whenLabel = when {
            daysUntil < 0L -> "seit ${-daysUntil}T fällig"
            daysUntil == 0L -> "Heute fällig"
            daysUntil == 1L -> "Morgen fällig"
            else -> "in ${daysUntil}T fällig"
        }
        val titleText = "$icon ${reminder.title}"
        val bodyText = buildString {
            append("$scopeLabel ablesen ($whenLabel • ${formatMeterDateDe(reminder.nextDateIso)})")
            if (reminder.note.isNotBlank()) {
                append(" – ${reminder.note.trim().take(80)}")
            }
        }
        val notifId = NOTIF_BASE_ID + (reminder.id % 50_000L).toInt()
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra("OPEN_TAB", "Zähler")
            putExtra("OPEN_METER_CAPTURE", reminder.meterType)
            putExtra("OPEN_METER_REMINDER_ID", reminder.id)
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            notifId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_reminder)
            .setColor(0xFFF59E0B.toInt())
            .setContentTitle(titleText)
            .setContentText(bodyText)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bodyText).setBigContentTitle(titleText))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .addAction(
                android.R.drawable.ic_menu_camera,
                "📸 Jetzt ablesen",
                pendingIntent
            )
            .build()

        nm.notify(notifId, notification)
    }
}

class MeterAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val pendingResult = goAsync()
        val appCtx = context.applicationContext
        CoroutineScope(Dispatchers.IO).launch {
            try {
                MeterReminderNotifier.checkAndNotifyDueMeterReminders(appCtx)
                MeterReminderNotifier.scheduleNextMeterAlarm(appCtx)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_METER_CHECK = "de.kontaktchronik.app.ACTION_METER_CHECK"
    }
}
