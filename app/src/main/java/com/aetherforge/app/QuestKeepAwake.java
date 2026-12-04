package com.aetherforge.app;

import android.content.Context;
import android.content.Intent;

/**
 * The Quest switches its Wi-Fi hardware off about six minutes after the headset goes to
 * sleep, whatever CPU or Wi-Fi locks an app holds. The only way to keep a transfer
 * running with the headset set down is to stop it from going to sleep, which the Quest
 * power manager does while it believes the headset is being worn.
 *
 * Both signals are ordinary broadcasts that any app may send; no special permission or
 * computer is needed (verified on a Quest 3, system version 209). The override is
 * temporary: {@link #end} restores normal sensing, and so does a headset restart.
 */
final class QuestKeepAwake {
    private static final String WORN = "com.oculus.vrpowermanager.prox_close";
    private static final String NORMAL = "com.oculus.vrpowermanager.automation_disable";
    private static final String PREF_ACTIVE = "keep_awake_signal_active";

    private QuestKeepAwake() { }

    static boolean enabled(Context context) {
        return context.getSharedPreferences(QueueStore.PREFS, Context.MODE_PRIVATE)
                .getBoolean("keep_downloads_awake", true);
    }

    /** Tells the Quest the headset is worn. Safe to repeat. Returns false if it could not be sent. */
    static boolean begin(Context context) {
        try {
            // Recorded first, so a process that dies right after can still be cleaned up.
            context.getSharedPreferences(QueueStore.PREFS, Context.MODE_PRIVATE)
                    .edit().putBoolean(PREF_ACTIVE, true).commit();
            context.sendBroadcast(new Intent(WORN));
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    /** Returns the headset to its normal wear sensing, if this app changed it. */
    static void end(Context context) {
        android.content.SharedPreferences prefs =
                context.getSharedPreferences(QueueStore.PREFS, Context.MODE_PRIVATE);
        if (!prefs.getBoolean(PREF_ACTIVE, false)) return;
        // The owner switched Stay awake on: leave the sensor off when a download finishes.
        if (!prefs.getBoolean("adv_sensor_off", false)) {
            try { context.sendBroadcast(new Intent(NORMAL)); }
            catch (RuntimeException ignored) { }
        }
        prefs.edit().putBoolean(PREF_ACTIVE, false).commit();
    }

    /**
     * Called when the app opens with no transfer service running: if an earlier process
     * was killed while the override was on, the headset would otherwise never sleep.
     */
    static void restoreIfStale(Context context) {
        if (TransferKeepAliveService.isRunning()) return;
        if (context.getSharedPreferences(QueueStore.PREFS, Context.MODE_PRIVATE)
                .getBoolean(PREF_ACTIVE, false)) {
            Diag.log(context, "Keep-awake signal was left on by an earlier run; normal sensing restored.");
            end(context);
        }
    }
}
