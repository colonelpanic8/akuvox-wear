package com.ivanmalison.akuvoxwear.bridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** Handles Done, Snooze, escalation alarms, swipe-restore, and boot restoration for door reminders. */
public final class ReminderPinReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || intent.getAction() == null) {
            return;
        }
        switch (intent.getAction()) {
            case ReminderPinManager.ACTION_DONE -> ReminderPinManager.complete(context);
            case ReminderPinManager.ACTION_SNOOZE -> ReminderPinManager.snooze(
                    context,
                    intent.getIntExtra(
                            ReminderPinManager.EXTRA_SNOOZE_MINUTES,
                            ReminderPinManager.SNOOZE_SHORT_MINUTES
                    )
            );
            case ReminderPinManager.ACTION_ESCALATE -> ReminderPinManager.escalate(context);
            case ReminderPinManager.ACTION_RESTORE -> ReminderPinManager.restore(context);
            case Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED ->
                    ReminderPinManager.restoreAfterBoot(context);
            default -> {
                // Ignore unknown actions.
            }
        }
    }
}
