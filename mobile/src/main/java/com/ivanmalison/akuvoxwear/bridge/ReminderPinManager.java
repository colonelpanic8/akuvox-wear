package com.ivanmalison.akuvoxwear.bridge;

import android.Manifest;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.text.format.DateFormat;
import android.util.Log;

import java.util.Date;

/**
 * Self-contained ongoing reminder notification and escalation alarm owned directly by
 * SmartPlus Wear, avoiding cross-app IPC and background process cold-starts.
 */
final class ReminderPinManager {
    private static final String TAG = "SmartPlusWear";

    static final String CHANNEL_ONGOING = "akuvox_wear_reminder";
    static final String CHANNEL_ALERTS = "akuvox_wear_reminder_alerts";

    static final String ACTION_DONE = "com.ivanmalison.akuvoxwear.reminder.DONE";
    static final String ACTION_SNOOZE = "com.ivanmalison.akuvoxwear.reminder.SNOOZE";
    static final String ACTION_ESCALATE = "com.ivanmalison.akuvoxwear.reminder.ESCALATE";
    static final String ACTION_RESTORE = "com.ivanmalison.akuvoxwear.reminder.RESTORE";
    static final String EXTRA_SNOOZE_MINUTES = "snooze_minutes";

    static final int SNOOZE_SHORT_MINUTES = 5;
    static final int SNOOZE_LONG_MINUTES = 30;

    static final String REASON_NOTIFICATIONS_DISABLED = "notifications_disabled";

    private static final int NOTIFICATION_ID = 0x53505701;
    private static final int REQUEST_CODE_CONTENT = 2000;
    private static final int REQUEST_CODE_DONE = 2001;
    private static final int REQUEST_CODE_SNOOZE_SHORT = 2002;
    private static final int REQUEST_CODE_SNOOZE_LONG = 2003;
    private static final int REQUEST_CODE_ESCALATE = 2004;
    private static final int REQUEST_CODE_RESTORE = 2005;

    private static final String PREFERENCES = "akuvox_wear_reminder_pin";
    private static final String KEY_ACTIVE = "active";
    private static final String KEY_TITLE = "title";
    private static final String KEY_CREATED_AT = "created_at";
    private static final String KEY_ESCALATE_AT = "escalate_at";
    private static final String KEY_ESCALATED = "escalated";
    private static final String KEY_NAG_MINUTES = "nag_minutes";
    private static final String SILENT_GROUP = "akuvox_wear_reminder_silent";

    record ReminderState(
            String title,
            long createdAt,
            long escalateAt,
            boolean escalated,
            int nagMinutes
    ) {}

    record ArmResult(boolean armed, String reasonCode) {}

    private ReminderPinManager() {}

    static synchronized boolean canPostNotifications(Context context) {
        Context appContext = context.getApplicationContext();
        NotificationManager manager = notificationManager(appContext);
        if (manager == null) {
            return false;
        }
        ensureChannels(manager);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && appContext.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            return false;
        }
        if (!manager.areNotificationsEnabled()) {
            return false;
        }
        NotificationChannel ongoing = manager.getNotificationChannel(CHANNEL_ONGOING);
        NotificationChannel alerts = manager.getNotificationChannel(CHANNEL_ALERTS);
        return ongoing != null && ongoing.getImportance() != NotificationManager.IMPORTANCE_NONE
                && alerts != null && alerts.getImportance() != NotificationManager.IMPORTANCE_NONE;
    }

    static synchronized ReminderState activeReminder(Context context) {
        return loadState(context.getApplicationContext());
    }

    static synchronized ArmResult arm(Context context, UnlockSettings settings) {
        Context appContext = context.getApplicationContext();
        if (!canPostNotifications(appContext)) {
            Log.w(TAG, "Cannot arm reminder: SmartPlus Wear notifications or reminder channels are disabled");
            return new ArmResult(false, REASON_NOTIFICATIONS_DISABLED);
        }
        long now = System.currentTimeMillis();
        ReminderState existing = loadState(appContext);
        if (existing != null) {
            cancelAlarm(appContext);
        }
        ReminderState state = createArmedState(settings.pinTitle(), settings.pinIntervalMinutes(), now);
        saveState(appContext, state);
        postNotification(appContext, state, /* fresh= */ existing != null, /* silent= */ false);
        scheduleAlarm(appContext, state.escalateAt());
        Log.i(TAG, "Reminder armed: " + state.title() + " (alerts every " + state.nagMinutes() + "m)");
        return new ArmResult(true, null);
    }

    static synchronized void complete(Context context) {
        Context appContext = context.getApplicationContext();
        clearState(appContext);
        cancelAlarm(appContext);
        NotificationManager manager = notificationManager(appContext);
        if (manager != null) {
            manager.cancel(NOTIFICATION_ID);
        }
        Log.i(TAG, "Reminder marked done");
    }

    static synchronized void snooze(Context context, int minutes) {
        Context appContext = context.getApplicationContext();
        ReminderState current = loadState(appContext);
        if (current == null) {
            return;
        }
        int effectiveMinutes = minutes > 0 ? minutes : SNOOZE_SHORT_MINUTES;
        ReminderState updated = snoozeState(current, effectiveMinutes, System.currentTimeMillis());
        saveState(appContext, updated);
        cancelAlarm(appContext);
        scheduleAlarm(appContext, updated.escalateAt());
        // Always re-post fresh so a snoozed alert moves back from the high-priority channel to calm.
        postNotification(appContext, updated, /* fresh= */ true, /* silent= */ false);
        Log.i(TAG, "Reminder snoozed for " + effectiveMinutes + "m");
    }

    static synchronized void escalate(Context context) {
        Context appContext = context.getApplicationContext();
        ReminderState current = loadState(appContext);
        if (current == null) {
            return;
        }
        if (!canPostNotifications(appContext)) {
            Log.w(TAG, "Skipping reminder escalation because notifications are disabled");
            return;
        }
        ReminderState updated = escalateState(current, System.currentTimeMillis());
        saveState(appContext, updated);
        // Re-post fresh so the notification switches to the alert channel and buzzes again.
        postNotification(appContext, updated, /* fresh= */ true, /* silent= */ false);
        scheduleAlarm(appContext, updated.escalateAt());
        Log.i(TAG, "Reminder escalated: " + updated.title());
    }

    static synchronized void restore(Context context) {
        Context appContext = context.getApplicationContext();
        ReminderState current = loadState(appContext);
        if (current == null || !canPostNotifications(appContext)) {
            return;
        }
        postNotification(appContext, current, /* fresh= */ false, /* silent= */ true);
    }

    static synchronized void restoreAfterBoot(Context context) {
        Context appContext = context.getApplicationContext();
        ReminderState current = loadState(appContext);
        if (current == null || !canPostNotifications(appContext)) {
            return;
        }
        long now = System.currentTimeMillis();
        if (current.escalateAt() > 0 && current.escalateAt() <= now) {
            escalate(appContext);
            return;
        }
        postNotification(appContext, current, /* fresh= */ false, /* silent= */ true);
        if (current.escalateAt() > 0) {
            scheduleAlarm(appContext, current.escalateAt());
        }
    }

    static ReminderState createArmedState(String title, int intervalMinutes, long nowMillis) {
        String safeTitle = title == null || title.trim().isEmpty()
                ? UnlockSettings.DEFAULT_PIN_TITLE
                : title.trim();
        int safeMinutes = intervalMinutes < 1
                ? UnlockSettings.DEFAULT_PIN_INTERVAL_MINUTES
                : intervalMinutes;
        return new ReminderState(
                safeTitle,
                nowMillis,
                nowMillis + safeMinutes * 60_000L,
                false,
                safeMinutes
        );
    }

    static ReminderState snoozeState(ReminderState current, int snoozeMinutes, long nowMillis) {
        int safeMinutes = snoozeMinutes > 0 ? snoozeMinutes : SNOOZE_SHORT_MINUTES;
        return new ReminderState(
                current.title(),
                current.createdAt(),
                nowMillis + safeMinutes * 60_000L,
                false,
                current.nagMinutes()
        );
    }

    static ReminderState escalateState(ReminderState current, long nowMillis) {
        int safeNag = current.nagMinutes() > 0
                ? current.nagMinutes()
                : UnlockSettings.DEFAULT_PIN_INTERVAL_MINUTES;
        return new ReminderState(
                current.title(),
                current.createdAt(),
                nowMillis + safeNag * 60_000L,
                true,
                safeNag
        );
    }

    private static void postNotification(Context context, ReminderState state, boolean fresh, boolean silent) {
        NotificationManager manager = notificationManager(context);
        if (manager == null) {
            return;
        }
        ensureChannels(manager);
        if (fresh) {
            manager.cancel(NOTIFICATION_ID);
        }

        java.text.DateFormat timeFormat = DateFormat.getTimeFormat(context);
        String pinnedAt = timeFormat.format(new Date(state.createdAt()));
        String contentText = state.escalated()
                ? "Pinned at " + pinnedAt + " · Tap Done when finished"
                : "Pinned at " + pinnedAt + " · Alerts at " + timeFormat.format(new Date(state.escalateAt()));

        String channelId = state.escalated() ? CHANNEL_ALERTS : CHANNEL_ONGOING;
        Notification.Builder builder = new Notification.Builder(context, channelId)
                .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
                .setContentTitle(state.escalated() ? "Reminder: " + state.title() : state.title())
                .setContentText(contentText)
                .setOngoing(true)
                .setAutoCancel(false)
                .setOnlyAlertOnce(!state.escalated() || silent)
                .setVisibility(Notification.VISIBILITY_PUBLIC)
                .setContentIntent(settingsIntent(context))
                .setDeleteIntent(actionIntent(context, ACTION_RESTORE, REQUEST_CODE_RESTORE, 0))
                .addAction(new Notification.Action.Builder(
                        null,
                        "Done",
                        actionIntent(context, ACTION_DONE, REQUEST_CODE_DONE, 0)
                ).build())
                .addAction(new Notification.Action.Builder(
                        null,
                        "+" + SNOOZE_SHORT_MINUTES + " min",
                        actionIntent(context, ACTION_SNOOZE, REQUEST_CODE_SNOOZE_SHORT, SNOOZE_SHORT_MINUTES)
                ).build())
                .addAction(new Notification.Action.Builder(
                        null,
                        "+" + SNOOZE_LONG_MINUTES + " min",
                        actionIntent(context, ACTION_SNOOZE, REQUEST_CODE_SNOOZE_LONG, SNOOZE_LONG_MINUTES)
                ).build());

        if (state.escalated()) {
            builder.setCategory(Notification.CATEGORY_ALARM);
        }
        if (silent) {
            builder.setGroup(SILENT_GROUP)
                    .setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY);
        }

        manager.notify(NOTIFICATION_ID, builder.build());
    }

    private static PendingIntent settingsIntent(Context context) {
        Intent intent = new Intent(context, UnlockSettingsActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return PendingIntent.getActivity(
                context,
                REQUEST_CODE_CONTENT,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    private static PendingIntent actionIntent(Context context, String action, int requestCode, int snoozeMinutes) {
        Intent intent = new Intent(context, ReminderPinReceiver.class).setAction(action);
        if (snoozeMinutes > 0) {
            intent.putExtra(EXTRA_SNOOZE_MINUTES, snoozeMinutes);
        }
        return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }

    private static PendingIntent escalateIntent(Context context) {
        return actionIntent(context, ACTION_ESCALATE, REQUEST_CODE_ESCALATE, 0);
    }

    private static void scheduleAlarm(Context context, long atMillis) {
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) {
            return;
        }
        PendingIntent pending = escalateIntent(context);
        try {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()) {
                alarmManager.setAlarmClock(
                        new AlarmManager.AlarmClockInfo(atMillis, settingsIntent(context)),
                        pending
                );
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pending);
            }
        } catch (SecurityException exception) {
            Log.w(TAG, "Exact alarm unavailable; falling back to inexact idle alarm", exception);
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pending);
        }
    }

    private static void cancelAlarm(Context context) {
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager != null) {
            alarmManager.cancel(escalateIntent(context));
        }
    }

    private static void ensureChannels(NotificationManager manager) {
        manager.createNotificationChannel(new NotificationChannel(
                CHANNEL_ONGOING,
                "Door reminders",
                NotificationManager.IMPORTANCE_LOW
        ));
        NotificationChannel alerts = new NotificationChannel(
                CHANNEL_ALERTS,
                "Door reminder alerts",
                NotificationManager.IMPORTANCE_HIGH
        );
        alerts.enableVibration(true);
        manager.createNotificationChannel(alerts);
    }

    private static NotificationManager notificationManager(Context context) {
        return (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    private static ReminderState loadState(Context context) {
        SharedPreferences prefs = preferences(context);
        if (!prefs.getBoolean(KEY_ACTIVE, false)) {
            return null;
        }
        String title = prefs.getString(KEY_TITLE, UnlockSettings.DEFAULT_PIN_TITLE);
        if (title == null || title.trim().isEmpty()) {
            title = UnlockSettings.DEFAULT_PIN_TITLE;
        }
        int nagMinutes = prefs.getInt(KEY_NAG_MINUTES, UnlockSettings.DEFAULT_PIN_INTERVAL_MINUTES);
        if (nagMinutes < 1) {
            nagMinutes = UnlockSettings.DEFAULT_PIN_INTERVAL_MINUTES;
        }
        return new ReminderState(
                title,
                prefs.getLong(KEY_CREATED_AT, 0L),
                prefs.getLong(KEY_ESCALATE_AT, 0L),
                prefs.getBoolean(KEY_ESCALATED, false),
                nagMinutes
        );
    }

    private static void saveState(Context context, ReminderState state) {
        preferences(context).edit()
                .putBoolean(KEY_ACTIVE, true)
                .putString(KEY_TITLE, state.title())
                .putLong(KEY_CREATED_AT, state.createdAt())
                .putLong(KEY_ESCALATE_AT, state.escalateAt())
                .putBoolean(KEY_ESCALATED, state.escalated())
                .putInt(KEY_NAG_MINUTES, state.nagMinutes())
                .commit();
    }

    private static void clearState(Context context) {
        preferences(context).edit().clear().commit();
    }
}
