package com.aetherforge.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * Keeps the app alive while long work runs outside a download, such as copying many GB of
 * game data into Android/obb. Without it Android may end the app part-way when it is in the
 * background or a game is started, leaving the game with half its data. It does no work
 * itself: it only holds a foreground notification for as long as someone has begun and not
 * yet ended.
 */
public class WorkKeepAliveService extends Service {
    private static final String CHANNEL_ID = "long_work";
    private static final int NOTIFICATION_ID = 4712;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static int holders;

    static synchronized void begin(Context context) {
        holders++;
        if (holders != 1) return;
        Context app = context.getApplicationContext();
        try {
            Intent intent = new Intent(app, WorkKeepAliveService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) app.startForegroundService(intent);
            else app.startService(intent);
        } catch (RuntimeException ex) {
            // Android can refuse while the app is fully in the background: the work still runs.
            Diag.log(app, "Could not keep the app in the foreground for long work (" + ex.getClass().getSimpleName() + ").");
        }
    }

    static synchronized void end(Context context) {
        holders = Math.max(0, holders - 1);
        if (holders != 0) return;
        Context app = context.getApplicationContext();
        // A short wait, so a service that is still starting is never stopped before it begins.
        MAIN.postDelayed(() -> {
            synchronized (WorkKeepAliveService.class) {
                if (holders == 0) app.stopService(new Intent(app, WorkKeepAliveService.class));
            }
        }, 3000);
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            L.init(this);
            NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (manager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                manager.createNotificationChannel(new NotificationChannel(CHANNEL_ID, L.t("Copying game data"), NotificationManager.IMPORTANCE_LOW));
            }
            PendingIntent open = PendingIntent.getActivity(this, 0,
                    new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);
            Notification notification = builder.setSmallIcon(android.R.drawable.stat_sys_download)
                    .setContentTitle(getString(R.string.app_name))
                    .setContentText(L.t("Copying game data…"))
                    .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).build();
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (RuntimeException ex) {
            Diag.log(this, "Long-work keep-alive could not start (" + ex.getClass().getSimpleName() + ").");
        }
        synchronized (WorkKeepAliveService.class) {
            if (holders == 0) stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
