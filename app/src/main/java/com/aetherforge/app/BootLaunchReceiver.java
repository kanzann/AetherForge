package com.aetherforge.app;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * Runs once after the headset has restarted. Unfinished downloads are resumed, and the
 * app is opened if the owner asked for that in Settings.
 *
 * Verified on a Quest 3 (system version 209): the launch is handed to the Quest shell,
 * which shows the window with no extra permission. If a Guardian (boundary) prompt is
 * up, the shell holds the launch until that prompt is answered.
 */
public final class BootLaunchReceiver extends BroadcastReceiver {
    static final String PREF_LAUNCH = "launch_after_boot";
    /** Set (to the time) just before the app installs an update of itself. */
    static final String PREF_RELAUNCH_AT = "relaunch_after_update_at";

    @Override public void onReceive(Context context, Intent intent) {
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())) { reopenAfterUpdate(context.getApplicationContext()); return; }
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        Context app = context.getApplicationContext();
        Diag.recordProcessStart(app);
        // A restart clears the Quest keep-awake override by itself.
        app.getSharedPreferences(QueueStore.PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean("keep_awake_signal_active", false).apply();
        if (TransferKeepAliveService.hasSavedWork(app)) {
            Diag.log(app, "Headset restarted with unfinished transfers; resuming them.");
            TransferKeepAliveService.start(app);
        }
        if (!app.getSharedPreferences(QueueStore.PREFS, Context.MODE_PRIVATE)
                .getBoolean(PREF_LAUNCH, true)) return;
        Intent launch = new Intent(app, MainActivity.class)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            app.startActivity(launch);
            Diag.log(app, "Headset restarted; asked the headset to open the app.");
        } catch (RuntimeException ex) {
            Diag.log(app, "Could not open the app after restart (" + ex.getClass().getSimpleName() + ").");
        }
    }

    /**
     * The app has just been replaced by a newer copy. Only when the update was started from
     * inside the app (in the last 30 minutes) is it opened again, so installs from a PC or
     * from elsewhere never pop the app up by surprise.
     */
    private static void reopenAfterUpdate(Context app) {
        android.content.SharedPreferences prefs = app.getSharedPreferences(QueueStore.PREFS, Context.MODE_PRIVATE);
        long at = prefs.getLong(PREF_RELAUNCH_AT, 0);
        prefs.edit().remove(PREF_RELAUNCH_AT).commit();
        long age = System.currentTimeMillis() - at;
        if (at == 0 || age < 0 || age > 30L * 60 * 1000) return;
        Intent launch = new Intent(app, MainActivity.class)
                .setAction(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        try {
            app.startActivity(launch);
            Diag.log(app, "Updated; opened the app again.");
        } catch (RuntimeException ex) {
            Diag.log(app, "Updated, but could not open the app again (" + ex.getClass().getSimpleName() + ").");
        }
    }
}
