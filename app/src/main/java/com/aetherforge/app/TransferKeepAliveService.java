package com.aetherforge.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Owns release download and unpack work independently of the browse Activity's lifecycle.
 *
 * The saved queue is the source of truth. This service claims the first row whose state is
 * "download" or "processing", works on it, and writes the outcome ("ready", "paused",
 * "failed", or removal on cancel) back to that row. If the process is killed mid-way the
 * row stays "processing", so the sticky restart (or the next app launch) resumes it from
 * the files already on disk.
 */
public final class TransferKeepAliveService extends Service {
    static final String ACTION_PROGRESS = "com.aetherforge.app.TRANSFER_PROGRESS";
    static final String EXTRA_JOB_ID = "job_id";
    static final String EXTRA_STAGE = "stage";
    static final String EXTRA_PROGRESS = "progress";
    static final String EXTRA_INDETERMINATE = "indeterminate";
    static final String EXTRA_EVENT = "event";

    private static final String PREFS = QueueStore.PREFS;
    private static final String QUEUE_PREF = QueueStore.QUEUE_PREF;
    private static final String CHANNEL_ID = "active_transfers";
    private static final int NOTIFICATION_ID = 4711;
    private static final String ACTION_START = "com.aetherforge.app.transfer.START";
    private static final String ACTION_STOP = "com.aetherforge.app.transfer.STOP";
    private static final long LOCK_TIMEOUT_MS = 6L * 60L * 60L * 1000L;
    private static final long LOCK_RENEW_MS = 30L * 60L * 1000L;
    /** A row that was started this many times without ever finishing is reported as failed. */
    private static final int MAX_STARTS = 12;
    private static volatile TransferKeepAliveService instance;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Handler keepAwakeHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Object lockGuard = new Object();
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;
    private Runnable wifiLockTimeout;
    private volatile long locksAcquiredAt;
    private volatile boolean keepAwakeSignalActive;
    private volatile boolean stopping;
    private boolean workerActive;
    private volatile String activeJobId;
    private volatile ForgeServerClient.CancellationToken activeCancellation;
    private long lastProgressSentAt;
    private int lastProgressPercent = -1;
    private String lastProgressStage = "";
    private long lastNotificationAt;
    private final Runnable delayedStop = () -> {
        // Never stop with work still saved: a start request may have raced with the
        // worker finishing.
        if (hasPendingWork()) { ensureWorker(); return; }
        Diag.log(this, "Transfer service idle; stopping.");
        playQueueFinishedSound();
        stopSelf();
    };
    private final Runnable keepAwakePulse = new Runnable() {
        @Override public void run() {
            if (!keepAwakeSignalActive) return;
            // The setting can be switched off while a transfer is running.
            if (!QuestKeepAwake.enabled(TransferKeepAliveService.this)
                    || !QuestKeepAwake.begin(TransferKeepAliveService.this)) {
                stopKeepAwakeSignal();
                return;
            }
            // One signal holds until it is withdrawn; it is repeated only in case
            // something else on the headset reset it.
            keepAwakeHandler.postDelayed(this, 60_000L);
        }
    };

    /**
     * Asks the service to work through the saved queue. Always delivered as a start
     * command, so it cannot be lost if a previous instance is in the middle of stopping.
     */
    static void start(Context context) {
        Intent intent = new Intent(context, TransferKeepAliveService.class).setAction(ACTION_START);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent);
            else context.startService(intent);
        } catch (RuntimeException ex) {
            // Android refuses foreground-service starts from the background. The saved
            // queue is untouched, so the work starts the next time the app is opened.
            Diag.log(context, "Could not start the transfer service (" + ex.getClass().getSimpleName() + ").");
        }
    }

    static void stop(Context context) {
        TransferKeepAliveService current = instance;
        if (current != null) current.handler.postDelayed(current.delayedStop, 5000L);
    }

    /**
     * Cancels a job. Returns true if the service is working on it right now (the service
     * will clean up and broadcast "cancelled"). Returns false if it had not been started;
     * in that case its saved row has been removed here and the caller finishes the cancel.
     */
    static boolean requestCancel(Context context, String jobId, boolean keepPartialFiles) {
        synchronized (QueueStore.LOCK) {
            TransferKeepAliveService current = instance;
            if (current != null && jobId != null && jobId.equals(current.activeJobId)) {
                ForgeServerClient.CancellationToken token = current.activeCancellation;
                if (token != null) {
                    token.keepPartialFiles(keepPartialFiles);
                    token.cancel();
                    return true;
                }
            }
            writeQueueState(context, jobId, null, null);
            return false;
        }
    }

    /**
     * Pauses a job. Returns true if the service is working on it right now (it will
     * broadcast "paused"). Returns false if it had not been started; its saved row is
     * marked paused here so the service will not pick it up.
     */
    static boolean requestPause(Context context, String jobId) {
        synchronized (QueueStore.LOCK) {
            TransferKeepAliveService current = instance;
            if (current != null && jobId != null && jobId.equals(current.activeJobId)) {
                ForgeServerClient.CancellationToken token = current.activeCancellation;
                if (token != null) { token.pause(); return true; }
            }
            writeQueueState(context, jobId, "paused", null);
            return false;
        }
    }

    static boolean isRunning() { return instance != null; }

    static boolean isActiveJob(String jobId) {
        TransferKeepAliveService current = instance;
        return current != null && jobId != null && jobId.equals(current.activeJobId);
    }

    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        Diag.recordProcessStart(this);
        L.init(this);
        Diag.log(this, "Transfer service created.");
        createNotificationChannel();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        handler.removeCallbacks(delayedStop);
        if (intent == null) Diag.log(this, "Transfer service restarted by Android after the process ended.");
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            handler.postDelayed(delayedStop, 5000L);
            return START_STICKY;
        }
        startForegroundWork();
        ensureWorker();
        // If the OS reclaims this process, recreate the service and pump its saved queue.
        return START_STICKY;
    }

    private void startForegroundWork() {
        handler.removeCallbacks(delayedStop);
        try {
            Notification notification = buildNotification("Download and unpack in progress", -1);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (RuntimeException ex) {
            // Android 12+ can refuse to promote a service that it restarted in the
            // background. Keep working as a plain started service with the wake lock;
            // crashing here would lose the restart entirely.
            Diag.log(this, "Could not enter the foreground (" + ex.getClass().getSimpleName()
                    + "); continuing in the background.");
        }
        acquireLocks();
        startKeepAwakeSignal();
    }

    private void ensureWorker() {
        synchronized (this) {
            if (workerActive || stopping) return;
            workerActive = true;
        }
        try { worker.execute(this::pumpSavedQueue); }
        catch (RuntimeException ex) { synchronized (this) { workerActive = false; } }
    }

    private void pumpSavedQueue() {
        try {
            ForgeServerClient.initialize(getApplicationContext());
            while (!stopping && !Thread.currentThread().isInterrupted()) {
                JSONObject item = claimNextItem();
                if (item == null) break;
                String id = item.optString("id", "");
                ForgeServerClient.CancellationToken token = activeCancellation;
                handler.post(this::acquireLocks);
                try {
                    processQueueItem(item, token);
                } catch (Throwable ex) {
                    if (stopping || token.isInterrupted()) {
                        // Service shutdown: leave the row as it is so the next start resumes it.
                        Diag.log(this, "Transfer interrupted by service shutdown; it will resume.");
                        break;
                    } else if (token.isPaused()) {
                        setQueueState(id, "paused", null);
                        sendEvent(id, "Paused · download will resume", 0, true, "paused");
                        Diag.log(this, "Transfer paused by the user.");
                    } else if (token.isCancelled()) {
                        setQueueState(id, null, null);
                        if (!token.shouldKeepPartialFiles()) {
                            ForgeServerClient.cleanupReleaseForEntry(new File(getFilesDir(), "downloads"),
                                    new CatalogEntry(queueFields(item)));
                        }
                        sendEvent(id, token.shouldKeepPartialFiles() ? "Cancelled · partial files kept" : "Cancelled",
                                0, false, "cancelled");
                        Diag.log(this, "Transfer cancelled by the user.");
                    } else {
                        String reason;
                        if (ex instanceof OutOfMemoryError) reason = "The headset ran out of memory while unpacking this release.";
                        else if (ex instanceof Exception) reason = CatalogClient.safeError((Exception) ex);
                        else reason = "Unexpected error (" + ex.getClass().getSimpleName() + ").";
                        String stage = "Failed: " + reason;
                        // The row stays in the saved queue as a retryable failure even when
                        // the Activity is not alive to hear about it.
                        setQueueState(id, "failed", stage);
                        sendEvent(id, stage, 0, false, "failed");
                        Diag.log(this, "Transfer failed (" + Diag.describe(ex) + "); files kept: "
                                + ForgeServerClient.isRetryableFailure(ex) + ".");
                    }
                } finally {
                    synchronized (QueueStore.LOCK) {
                        activeJobId = null;
                        activeCancellation = null;
                    }
                }
            }
        } catch (IOException ex) {
            // Keep the queue on disk; the Activity or a sticky service restart can retry it.
            Diag.log(this, "Transfer worker could not start (" + Diag.describe(ex) + ").");
        } finally {
            synchronized (this) { workerActive = false; }
            if (!stopping) handler.postDelayed(delayedStop, 5000L);
        }
    }

    private void processQueueItem(JSONObject item, ForgeServerClient.CancellationToken cancellation) throws IOException {
        String id = item.optString("id", "");
        CatalogEntry entry = new CatalogEntry(queueFields(item));
        if (id.isEmpty() || entry.releaseName.isEmpty()) throw new IOException("Saved release information is incomplete.");
        Diag.log(this, "Transfer started (attempt " + item.optInt("starts", 1) + ").");
        long startedAt = SystemClock.elapsedRealtime();
        File downloads = new File(getFilesDir(), "downloads");
        workedThisRun = true;
        ForgeServerClient.downloadRelease(entry,
                RemoteConfig.baseUri(getSharedPreferences(PREFS, MODE_PRIVATE)),
                RemoteConfig.apiKey(getSharedPreferences(PREFS, MODE_PRIVATE)),
                RemoteConfig.archivePassword(getSharedPreferences(PREFS, MODE_PRIVATE)),
                downloads,
                (done, total) -> sendThrottledProgress(id, "Downloading release", done, total),
                (done, total) -> sendThrottledProgress(id, "Unpacking release", done, total),
                stage -> sendEvent(id, stage, 0, true, "progress"), cancellation);
        // A cancel or pause that arrived after the last check must still win over "ready".
        cancellation.check();
        setQueueState(id, "ready", null);
        sendEvent(id, "Downloaded · ready to install", 100, false, "ready");
        Diag.log(this, "Transfer finished and is ready to install ("
                + ((SystemClock.elapsedRealtime() - startedAt) / 1000L) + " s).");
    }

    private String[] queueFields(JSONObject item) {
        return new String[] { item.optString("game"), item.optString("release"), item.optString("package"),
                item.optString("version"), item.optString("updated"), item.optString("size"), item.optString("popularity") };
    }

    /**
     * Picks the next row to work on and marks it "processing". Done under the queue lock
     * together with publishing the cancellation token, so a pause or cancel request can
     * always tell whether this job is already running.
     */
    private JSONObject claimNextItem() throws IOException {
        synchronized (QueueStore.LOCK) {
            SharedPreferences preferences = getSharedPreferences(PREFS, MODE_PRIVATE);
            while (true) {
                String raw = preferences.getString(QUEUE_PREF, "");
                if (raw.isEmpty()) return null;
                try {
                    JSONObject saved = new JSONObject(raw);
                    JSONArray jobs = saved.optJSONArray("jobs");
                    if (jobs == null) return null;
                    JSONObject next = null;
                    for (int i = 0; i < jobs.length(); i++) {
                        JSONObject item = jobs.optJSONObject(i);
                        if (item == null) continue;
                        String state = item.optString("state", "download");
                        if ("download".equals(state) || "processing".equals(state)) { next = item; break; }
                    }
                    if (next == null) return null;
                    int starts = next.optInt("starts", 0) + 1;
                    next.put("starts", starts);
                    if (starts > MAX_STARTS) {
                        next.put("state", "failed");
                        next.put("stage", "Failed: this download was interrupted too many times. Tap retry to try again.");
                        saved.put("jobs", jobs);
                        preferences.edit().putString(QUEUE_PREF, saved.toString()).commit();
                        sendEvent(next.optString("id"), next.optString("stage"), 0, false, "failed");
                        Diag.log(this, "A transfer was started " + MAX_STARTS + " times without finishing; marked failed.");
                        continue;
                    }
                    next.put("state", "processing");
                    saved.put("jobs", jobs);
                    preferences.edit().putString(QUEUE_PREF, saved.toString()).commit();
                    activeCancellation = new ForgeServerClient.CancellationToken();
                    activeJobId = next.optString("id", "");
                    return next;
                } catch (JSONException ex) {
                    throw new IOException("Saved queue data could not be read.", ex);
                }
            }
        }
    }

    private boolean hasPendingWork() { return hasSavedWork(this); }

    /** True when the saved queue still has a download or unpack to do. */
    static boolean hasSavedWork(Context context) {
        synchronized (QueueStore.LOCK) {
            String raw = context.getSharedPreferences(PREFS, MODE_PRIVATE).getString(QUEUE_PREF, "");
            if (raw.isEmpty()) return false;
            try {
                JSONArray jobs = new JSONObject(raw).optJSONArray("jobs");
                if (jobs == null) return false;
                for (int i = 0; i < jobs.length(); i++) {
                    JSONObject item = jobs.optJSONObject(i);
                    if (item == null) continue;
                    String state = item.optString("state", "download");
                    if ("download".equals(state) || "processing".equals(state)) return true;
                }
            } catch (JSONException ignored) { }
            return false;
        }
    }

    private void setQueueState(String jobId, String state, String stage) {
        synchronized (QueueStore.LOCK) { writeQueueState(this, jobId, state, stage); }
    }

    /** Caller must hold {@link QueueStore#LOCK}. A null state removes the row. */
    private static void writeQueueState(Context context, String jobId, String state, String stage) {
        if (jobId == null || jobId.isEmpty()) return;
        SharedPreferences preferences = context.getSharedPreferences(PREFS, MODE_PRIVATE);
        String raw = preferences.getString(QUEUE_PREF, "");
        if (raw.isEmpty()) return;
        try {
            JSONObject saved = new JSONObject(raw);
            JSONArray before = saved.optJSONArray("jobs");
            JSONArray after = new JSONArray();
            if (before != null) for (int i = 0; i < before.length(); i++) {
                JSONObject item = before.optJSONObject(i);
                if (item == null) continue;
                if (jobId.equals(item.optString("id"))) {
                    if (state != null) {
                        item.put("state", state);
                        if (stage != null) item.put("stage", stage); else item.remove("stage");
                        // The start counter only guards against a row that never finishes.
                        if (!"processing".equals(state)) item.remove("starts");
                        after.put(item);
                    }
                } else after.put(item);
            }
            // commit(): an outcome must be on disk before the process can be killed.
            if (after.length() == 0) preferences.edit().remove(QUEUE_PREF).commit();
            else { saved.put("jobs", after); preferences.edit().putString(QUEUE_PREF, saved.toString()).commit(); }
        } catch (Exception ignored) { }
    }

    /**
     * Progress arrives once per 64 KiB chunk. Forward at most about two updates a second
     * (plus the final one) instead of one broadcast per chunk.
     */
    private void sendThrottledProgress(String jobId, String label, long done, long total) {
        long now = SystemClock.elapsedRealtime();
        int percent = total > 0 ? Math.min(100, (int) (done * 100d / total)) : 0;
        boolean finalUpdate = total > 0 && done >= total;
        boolean stageChanged = !label.equals(lastProgressStage);
        if (!finalUpdate && !stageChanged && now - lastProgressSentAt < 500L) return;
        if (!stageChanged && percent == lastProgressPercent && now - lastProgressSentAt < 1500L) return;
        lastProgressSentAt = now;
        lastProgressPercent = percent;
        lastProgressStage = label;
        // How much of how much, as well as the percentage: "1.24 GB / 3.80 GB · 32%".
        String stage = total > 0 ? label + " · " + size(done) + " / " + size(total) + " · " + percent + "%" : label + "…";
        sendEvent(jobId, stage, percent, total <= 0, "progress");
        if (now - lastNotificationAt >= 3000L || finalUpdate || stageChanged) {
            lastNotificationAt = now;
            updateNotification(stage, total > 0 ? percent : -1);
        }
        if (now - locksAcquiredAt > LOCK_RENEW_MS) handler.post(this::acquireLocks);
    }

    private static String size(long bytes) {
        if (bytes >= 1024L * 1024L * 1024L) return String.format(java.util.Locale.ROOT, "%.2f GB", bytes / (1024d * 1024d * 1024d));
        if (bytes >= 1024L * 1024L) return String.format(java.util.Locale.ROOT, "%.0f MB", bytes / (1024d * 1024d));
        return String.format(java.util.Locale.ROOT, "%.0f KB", bytes / 1024d);
    }

    private void sendEvent(String jobId, String stage, int progress, boolean indeterminate, String event) {
        Intent intent = new Intent(ACTION_PROGRESS).setPackage(getPackageName())
                .putExtra(EXTRA_JOB_ID, jobId).putExtra(EXTRA_STAGE, stage)
                .putExtra(EXTRA_PROGRESS, progress).putExtra(EXTRA_INDETERMINATE, indeterminate)
                .putExtra(EXTRA_EVENT, event);
        try { sendBroadcast(intent); } catch (RuntimeException ignored) { }
    }

    /**
     * Takes (or renews) the CPU and Wi-Fi locks. Re-acquiring a non-counted wake lock with
     * a timeout restarts its timer, so a queue that runs longer than six hours keeps the
     * processor awake for as long as it is actually working.
     */
    private void acquireLocks() {
        if (stopping) return;
        if (!getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("keep_downloads_awake", true)) return;
        synchronized (lockGuard) {
            locksAcquiredAt = SystemClock.elapsedRealtime();
            try {
                if (wakeLock == null) {
                    PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
                    if (power != null) {
                        wakeLock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AetherForge:transfer-service");
                        wakeLock.setReferenceCounted(false);
                    }
                }
                if (wakeLock != null) {
                    boolean wasHeld = wakeLock.isHeld();
                    wakeLock.acquire(LOCK_TIMEOUT_MS);
                    if (!wasHeld) Diag.log(this, "CPU wake lock acquired.");
                }
            } catch (RuntimeException ex) {
                wakeLock = null;
                Diag.log(this, "CPU wake lock could not be acquired (" + ex.getClass().getSimpleName() + ").");
            }
            try {
                if (wifiLock == null) {
                    WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                    if (wifi != null) {
                        // Keeps an already-connected Wi-Fi radio out of power-save during long
                        // transfers. It cannot reconnect a dropped network; the retry code
                        // waits for the connection to return instead.
                        wifiLock = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF,
                                "AetherForge:transfer-wifi");
                        wifiLock.setReferenceCounted(false);
                    }
                }
                if (wifiLock != null) {
                    if (!wifiLock.isHeld()) {
                        wifiLock.acquire();
                        Diag.log(this, "Wi-Fi lock acquired.");
                    }
                    if (wifiLockTimeout != null) handler.removeCallbacks(wifiLockTimeout);
                    wifiLockTimeout = this::releaseWifiLock;
                    handler.postDelayed(wifiLockTimeout, LOCK_TIMEOUT_MS);
                }
            } catch (RuntimeException ex) {
                Diag.log(this, "Wi-Fi lock could not be acquired (" + ex.getClass().getSimpleName() + ").");
                releaseWifiLock();
            }
        }
    }

    private void releaseWifiLock() {
        synchronized (lockGuard) {
            if (wifiLockTimeout != null) handler.removeCallbacks(wifiLockTimeout);
            wifiLockTimeout = null;
            try { if (wifiLock != null && wifiLock.isHeld()) wifiLock.release(); }
            catch (RuntimeException ignored) { }
            wifiLock = null;
        }
    }

    private void startKeepAwakeSignal() {
        if (keepAwakeSignalActive) return;
        if (!QuestKeepAwake.enabled(this)) {
            Diag.log(this, "Keep-awake is switched off in Settings; the headset may sleep and pause Wi-Fi.");
            return;
        }
        keepAwakeSignalActive = true;
        Diag.log(this, "Keep-awake signal on: the headset stays awake until transfers finish.");
        // Extra layers through advanced mode, when it is available. Off the main thread.
        final android.content.Context app = getApplicationContext();
        new Thread(() -> PowerFailsafe.begin(app), "AetherForgeFailsafeOn").start();
        keepAwakeHandler.removeCallbacks(keepAwakePulse);
        keepAwakeHandler.post(keepAwakePulse);
    }

    /** Set once a transfer has actually been worked on, so an empty start stays silent. */
    private volatile boolean workedThisRun;

    /** An audible "all downloads finished", played by the app itself because Quest notifications are easy to miss. */
    private void playQueueFinishedSound() {
        if (!workedThisRun) return;
        workedThisRun = false;
        if (!getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("queue_sound", true)) return;
        try {
            android.media.ToneGenerator tone = new android.media.ToneGenerator(
                    android.media.AudioManager.STREAM_MUSIC, 90);
            Handler main = new Handler(Looper.getMainLooper());
            tone.startTone(android.media.ToneGenerator.TONE_PROP_ACK, 180);
            main.postDelayed(() -> tone.startTone(android.media.ToneGenerator.TONE_PROP_BEEP2, 260), 320);
            main.postDelayed(tone::release, 1200);
            Diag.log(this, "Queue-finished sound played.");
        } catch (RuntimeException ex) {
            Diag.log(this, "Queue-finished sound failed (" + ex.getClass().getSimpleName() + ").");
        }
    }

    private void stopKeepAwakeSignal() {
        keepAwakeHandler.removeCallbacks(keepAwakePulse);
        if (keepAwakeSignalActive) Diag.log(this, "Keep-awake signal off: normal headset sensing restored.");
        keepAwakeSignalActive = false;
        final android.content.Context app = getApplicationContext();
        new Thread(() -> PowerFailsafe.end(app), "AetherForgeFailsafeOff").start();
        QuestKeepAwake.end(this);
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL_ID, L.t("Downloads and unpacking"),
                NotificationManager.IMPORTANCE_LOW);
        channel.setDescription(L.t("Shows when a release is downloading or being unpacked."));
        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager != null) manager.createNotificationChannel(channel);
    }

    private Notification buildNotification(String text, int percent) {
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pending = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID) : new Notification.Builder(this);
        builder.setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(L.t(text))
                .setContentIntent(pending).setOngoing(true).setOnlyAlertOnce(true);
        if (percent >= 0) builder.setProgress(100, percent, false);
        return builder.build();
    }

    private void updateNotification(String text, int percent) {
        if (stopping) return;
        try {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification(text, percent));
        } catch (RuntimeException ignored) { }
    }

    @Override public void onDestroy() {
        stopping = true;
        stopKeepAwakeSignal();
        handler.removeCallbacksAndMessages(null);
        if (instance == this) instance = null;
        // Interrupt, never cancel: a cancel would delete the downloaded parts and drop the
        // row. An interrupted job keeps its files and its "processing" row, so it resumes.
        ForgeServerClient.CancellationToken token = activeCancellation;
        if (token != null) token.interrupt();
        worker.shutdownNow();
        synchronized (lockGuard) {
            try { if (wakeLock != null && wakeLock.isHeld()) wakeLock.release(); }
            catch (RuntimeException ignored) { }
            wakeLock = null;
        }
        releaseWifiLock();
        try { stopForeground(STOP_FOREGROUND_REMOVE); } catch (RuntimeException ignored) { }
        Diag.log(this, "Transfer service destroyed.");
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
