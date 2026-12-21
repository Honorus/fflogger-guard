package akayeu.honorus.iglogger;

import android.content.SharedPreferences;

final class Rules {
    static final String GROUP = "guard";
    static final String INSTAGRAM = "com.instagram.android";
    static final int EVENTS = 1;
    static final int RETRIES = 2;
    static final int DEFAULT = EVENTS | RETRIES;

    private Rules() {}

    static int read(SharedPreferences preferences) {
        return (preferences.getBoolean("events", true) ? EVENTS : 0)
                | (preferences.getBoolean("retries", true) ? RETRIES : 0);
    }

    static boolean save(SharedPreferences preferences, int flags) {
        return preferences.edit()
                .putBoolean("events", (flags & EVENTS) != 0)
                .putBoolean("retries", (flags & RETRIES) != 0)
                .commit();
    }
}
