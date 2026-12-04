package com.aetherforge.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.IOException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extra layers that keep the headset and its Wi-Fi up during transfers, used only when
 * advanced mode (ADB) is available. They sit on top of the wear-sensor signal the app
 * always sends, in case a system update ever changes how that one behaves:
 *
 *   - screen time-out pushed out to a day,
 *   - "stay on while plugged in" for every kind of charger,
 *   - Wi-Fi told never to sleep,
 *   - the system's idle power saving switched off,
 *   - the wear-sensor signal sent once more through ADB.
 *
 * The owner's original values are saved before anything is changed and put back when the
 * queue empties. If the app is killed in between, they are put back at its next start.
 */
final class PowerFailsafe {
    private static final String SAVED = "failsafe_original";

    private PowerFailsafe() { }

    /** Call from a background thread when transfers start. Never makes the headset show a window. */
    static void begin(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(QueueStore.PREFS, Context.MODE_PRIVATE);
        if (!prefs.getBoolean("advanced_connected_once", false) || !prefs.getBoolean("keep_downloads_awake", true)) return;
        try {
            if (!AdbClient.available(context)) return;
            if (!prefs.contains(SAVED)) {
                String current = AdbClient.shell(context, "echo \"so=$(settings get system screen_off_timeout);"
                        + "ws=$(settings get global wifi_sleep_policy);st=$(settings get global stay_on_while_plugged_in);\"", 15, 5);
                prefs.edit().putString(SAVED, current.trim()).apply();
            }
            AdbClient.shell(context, "settings put system screen_off_timeout 86400000; "
                    + "settings put global stay_on_while_plugged_in 7; settings put global wifi_sleep_policy 2; "
                    + "dumpsys deviceidle disable >/dev/null 2>&1; svc power stayon true; "
                    + "am broadcast -a com.oculus.vrpowermanager.prox_close >/dev/null 2>&1; echo done", 20, 5);
            Diag.log(context, "Extra keep-awake layers on (through advanced mode).");
        } catch (IOException | RuntimeException ex) {
            Diag.log(context, "Extra keep-awake layers not applied (" + ex.getClass().getSimpleName() + ").");
        }
    }

    /** Call from a background thread when transfers end, and at app start to undo a leftover. */
    static void end(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(QueueStore.PREFS, Context.MODE_PRIVATE);
        String saved = prefs.getString(SAVED, null);
        if (saved == null) return;
        try {
            if (!AdbClient.available(context)) return; // keep the record; try again next time
            AdbClient.shell(context, restore("system", "screen_off_timeout", value(saved, "so"))
                    + restore("global", "wifi_sleep_policy", value(saved, "ws"))
                    + restore("global", "stay_on_while_plugged_in", value(saved, "st"))
                    + "dumpsys deviceidle enable >/dev/null 2>&1; svc power stayon false; echo done", 20, 5);
            prefs.edit().remove(SAVED).apply();
            Diag.log(context, "Extra keep-awake layers off; original settings restored.");
        } catch (IOException | RuntimeException ex) {
            Diag.log(context, "Could not restore the extra keep-awake layers yet (" + ex.getClass().getSimpleName() + ").");
        }
    }

    private static String value(String saved, String key) {
        Matcher match = Pattern.compile(key + "=([^;]*);").matcher(saved);
        return match.find() ? match.group(1).trim() : "";
    }

    /** A number goes back as it was; "null" (never set) or anything unexpected is cleared instead. */
    private static String restore(String table, String name, String original) {
        return original.matches("-?\\d+") ? "settings put " + table + " " + name + " " + original + "; "
                : "settings delete " + table + " " + name + " >/dev/null 2>&1; ";
    }
}
