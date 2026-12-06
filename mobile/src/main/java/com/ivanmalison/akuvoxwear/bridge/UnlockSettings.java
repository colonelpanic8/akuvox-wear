package com.ivanmalison.akuvoxwear.bridge;

import android.content.Context;
import android.content.SharedPreferences;

/** Phone-side unlock preferences, edited in {@link UnlockSettingsActivity}. */
record UnlockSettings(boolean pinByDefault, String pinTitle, int pinIntervalMinutes) {
    /** Pin choices as the watch sends them; "default" defers to {@link #pinByDefault}. */
    static final String PIN_CHOICE_DEFAULT = "default";
    static final String PIN_CHOICE_PIN = "true";
    static final String PIN_CHOICE_NO_PIN = "false";

    static final String DEFAULT_PIN_TITLE = "Bring scooter in";
    static final int DEFAULT_PIN_INTERVAL_MINUTES = 10;

    private static final String PREFERENCES = "akuvox_wear_unlock";
    private static final String KEY_PIN_BY_DEFAULT = "pin_by_default";
    private static final String KEY_PIN_TITLE = "pin_title";
    private static final String KEY_PIN_INTERVAL_MINUTES = "pin_interval_minutes";

    static boolean isPinChoice(String choice) {
        return PIN_CHOICE_DEFAULT.equals(choice) || PIN_CHOICE_PIN.equals(choice) || PIN_CHOICE_NO_PIN.equals(choice);
    }

    static UnlockSettings load(Context context) {
        SharedPreferences preferences = preferences(context);
        String rawTitle = preferences.getString(KEY_PIN_TITLE, DEFAULT_PIN_TITLE);
        String title = rawTitle == null || rawTitle.trim().isEmpty() ? DEFAULT_PIN_TITLE : rawTitle.trim();
        int rawMinutes = preferences.getInt(KEY_PIN_INTERVAL_MINUTES, DEFAULT_PIN_INTERVAL_MINUTES);
        int minutes = rawMinutes < 1 ? DEFAULT_PIN_INTERVAL_MINUTES : rawMinutes;
        return new UnlockSettings(
                preferences.getBoolean(KEY_PIN_BY_DEFAULT, true),
                title,
                minutes
        );
    }

    void save(Context context) {
        preferences(context).edit()
                .putBoolean(KEY_PIN_BY_DEFAULT, pinByDefault)
                .putString(KEY_PIN_TITLE, pinTitle)
                .putInt(KEY_PIN_INTERVAL_MINUTES, pinIntervalMinutes)
                .apply();
    }

    boolean armPin(String choice) {
        return PIN_CHOICE_DEFAULT.equals(choice) ? pinByDefault : PIN_CHOICE_PIN.equals(choice);
    }

    private static SharedPreferences preferences(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }
}
