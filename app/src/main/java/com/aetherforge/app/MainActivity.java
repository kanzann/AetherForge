package com.aetherforge.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.LruCache;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ArrayAdapter;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.nio.charset.StandardCharsets;
import java.net.URI;
import org.json.JSONObject;
import org.json.JSONArray;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final String LOG_TAG = "AetherForge";
    private int BACKGROUND = Color.rgb(15, 19, 27);
    private int SURFACE = Color.rgb(27, 34, 46);
    private int SURFACE_ALT = Color.rgb(36, 44, 58);
    private int TEXT = Color.rgb(241, 244, 249);
    private int MUTED = Color.rgb(164, 176, 194);
    private int ACCENT = Color.rgb(82, 142, 248);
    private int GREEN = Color.rgb(43, 190, 112);
    private int PURPLE = Color.rgb(180, 132, 240);
    /** The official app. A build made without the official signing key uses another name. */
    static final String OFFICIAL_PACKAGE = "com.aetherforge.app";
    private static final int PICK_CONFIG_FILE = 7412;
    private static final int PICK_APK_FILE = 7413;
    private static final int MAX_CONFIG_BYTES = 64 * 1024;
    private static final long MAX_MANUAL_APK_BYTES = 16L * 1024L * 1024L * 1024L;
    private static final String RECOVERABLE_QUEUE_PREF = "recoverable_install_queue";
    private final ExecutorService catalogNetwork = Executors.newSingleThreadExecutor();
    private final ExecutorService transferNetwork = Executors.newSingleThreadExecutor();
    private final ExecutorService artwork = Executors.newFixedThreadPool(2);
    private final ExecutorService apkImports = Executors.newSingleThreadExecutor();
    private final List<CatalogEntry> entries = new ArrayList<>();
    private final List<Job> jobs = new ArrayList<>();
    private final List<Job> pendingJobs = new ArrayList<>();
    private final List<Job> readyJobs = new ArrayList<>();
    private final Map<String, Long> installedVersions = new HashMap<>();
    private final Map<String, Integer> popularityRanks = new HashMap<>();
    private final Set<String> imagesLoading = ConcurrentHashMap.newKeySet();
    private final LruCache<String, Bitmap> imageCache = new LruCache<String, Bitmap>(24 * 1024 * 1024) {
        @Override protected int sizeOf(String key, Bitmap value) { return value.getByteCount(); }
    };
    private SharedPreferences preferences;
    private FrameLayout root;
    private LinearLayout cards;
    private ScrollView libraryScroll;
    private LinearLayout queueBody;
    private LinearLayout queuePanel;
    private View queueScrim;
    private EditText searchInput;
    private TextView statusView;
    private Button viewModeButton;
    private Button refreshButton;
    private ProgressBar refreshSpinner;
    private ProgressBar libraryLoadBar;
    private Button queueButton;
    private Button installReadyButton;
    private SeekBar tileSlider;
    private TextView tileCountLabel;
    private Button loadMoreButton;
    private LinearLayout galleryControls;
    private List<GameGroup> currentGroups = new ArrayList<>();
    private int loadedCount;
    private int tileColumns = 4;
    private int batchSize;
    private boolean appendingPage;
    private boolean gridMode = true;
    private boolean showAdultContent;
    private boolean catalogLoading;
    private volatile boolean catalogHasUsableCache;
    private boolean catalogLongWait;
    private String catalogStage = "Connecting to catalogue…";
    private long catalogLoadStartedAt;
    private boolean refreshRequestedWhileLoading;
    private final Handler loadingHandler = new Handler(Looper.getMainLooper());
    private TextView batteryOptimizationStatus;
    private Runnable stillLoadingMessage;
    private Runnable longLoadingMessage;
    private Runnable veryLongLoadingMessage;
    private boolean queueVisible = false;
    private boolean simpleUi;
    private String lastStatus = "";
    private final List<Button> filterChips = new ArrayList<>();
    private final List<Button> sortChips = new ArrayList<>();
    private TextView queueFreeView;
    private Button clearFinishedButton;
    private Bitmap logoBitmap;
    private int ORANGE = Color.rgb(245, 105, 10);
    private int PINK = Color.rgb(226, 58, 136);
    private int CYAN = Color.rgb(47, 198, 255);
    private int STROKE = Color.rgb(48, 43, 70);
    private String activeFilter = "All";
    private String activeSort = "Popularity";
    private boolean sortAscending;
    private String activeTheme = "Midnight";
    private Job activeJob;
    private volatile boolean batchMode;
    private boolean batchInstallSequence;
    private Job individuallyRequestedInstall;
    private ForgeServerClient.ReleaseFiles pendingRelease;
    private CatalogEntry pendingEntry;
    private Job pendingJob;
    private Job manualPermissionJob;
    private PowerManager.WakeLock downloadWakeLock;
    private int downloadWakeLockLeases;

    private final BroadcastReceiver installProgressReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String jobId = intent.getStringExtra(PackageInstallReceiver.EXTRA_JOB_ID);
            String stage = intent.getStringExtra(PackageInstallReceiver.EXTRA_STAGE);
            if (jobId == null || stage == null) return;
            for (Job job : jobs) {
                if (!job.id.equals(jobId)) continue;
                job.stage = stage;
                job.indeterminate = false;
                job.awaitingConfirmation = stage.startsWith("Waiting for Android install confirmation");
                if (stage.equals("Installation complete.")) {
                    job.progress = 100;
                    job.finished = true;
                    activeJob = null;
                    installedVersions.clear();
                    rememberInstalledRelease(job.entry);
                } else if (stage.contains("cancelled or failed") || stage.contains("issue")) {
                    if (job.cancelRequested) job.stage = "Cancelled.";
                    else job.failed = true;
                    job.finished = true;
                    activeJob = null;
                } else if (stage.startsWith("Copying")) {
                    job.indeterminate = true;
                } else if (stage.contains("needs attention")) {
                    job.failed = true;
                    job.finished = true;
                    activeJob = null;
                }
                if (job.finished) {
                    job.awaitingConfirmation = false;
                    releaseJobWakeLock(job);
                    installedVersions.clear();
                    setControlsBusy(false);
                    startNextQueued();
                }
                saveQueueState();
                renderQueue();
                if (job.finished && !job.failed && !job.cancelRequested) renderEntries();
                break;
            }
        }
    };

    private final BroadcastReceiver transferProgressReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            String id = intent.getStringExtra(TransferKeepAliveService.EXTRA_JOB_ID);
            String event = intent.getStringExtra(TransferKeepAliveService.EXTRA_EVENT);
            if (id == null) return;
            Job job = null;
            for (Job candidate : jobs) if (candidate.id.equals(id)) { job = candidate; break; }
            if (job == null) return;
            // Late or repeated events must never touch a job that already finished, is
            // already staged for install, or is paused and waiting for the user.
            if (job.finished || job.downloadReady || job.releaseFiles != null || job.paused) return;
            boolean progressOnly = event == null || "progress".equals(event);
            String stage = intent.getStringExtra(TransferKeepAliveService.EXTRA_STAGE);
            int progress = intent.getIntExtra(TransferKeepAliveService.EXTRA_PROGRESS, job.progress);
            boolean indeterminate = intent.getBooleanExtra(TransferKeepAliveService.EXTRA_INDETERMINATE, false);
            if (job.cancelRequested) {
                // The user cancelled, but the service reached an outcome first. Finish the
                // cancel here so the row cannot hang on "Cancelling…".
                if (progressOnly) return;
                if (!"cancelled".equals(event)) {
                    synchronized (QueueStore.LOCK) { removeSavedRow(job.id); }
                    if (!job.cancellation.shouldKeepPartialFiles()) {
                        ForgeServerClient.cleanupReleaseForEntry(new File(getFilesDir(), "downloads"), job.entry);
                    }
                    stage = "Cancelled.";
                }
                finishCancelledTransfer(job, stage == null ? "Cancelled." : stage);
                return;
            }
            if (progressOnly) {
                // The service decides which saved download runs next; follow it if this
                // screen had not marked the job active yet.
                if (activeJob == null && pendingJobs.remove(job)) { activeJob = job; job.transferring = true; }
                if (job.pauseRequested) return;
                if (stage != null) job.stage = stage;
                job.progress = progress;
                job.indeterminate = indeterminate;
                renderQueue();
                return;
            }
            if (stage != null) job.stage = stage;
            job.progress = progress;
            job.indeterminate = indeterminate;
            job.transferring = false;
            if ("ready".equals(event)) {
                pendingJobs.remove(job);
                if (activeJob == job) activeJob = null;
                job.pauseRequested = false;
                job.releaseFiles = restoreStagedRelease(job.entry);
                if (job.releaseFiles == null) {
                    job.finished = true; job.failed = true; job.stage = "Failed: staged APK could not be verified.";
                    updateBatchModeIfEmpty();
                    startNextQueued();
                } else {
                    job.downloadReady = true;
                    if (!readyJobs.contains(job)) readyJobs.add(job);
                    if (!batchMode) {
                        batchInstallSequence = false;
                        startNextReadyInstall();
                    } else startNextQueued();
                }
            } else if ("failed".equals(event)) {
                pendingJobs.remove(job);
                readyJobs.remove(job);
                if (activeJob == job) activeJob = null;
                job.failed = true;
                job.finished = true;
                job.indeterminate = false;
                setControlsBusy(false);
                updateBatchModeIfEmpty();
                startNextQueued();
            } else if ("cancelled".equals(event)) {
                finishCancelledTransfer(job, job.stage);
                return;
            } else if ("paused".equals(event)) {
                applyPaused(job);
                return;
            }
            saveQueueState();
            renderQueue();
        }
    };

    private void finishCancelledTransfer(Job job, String stage) {
        pendingJobs.remove(job);
        readyJobs.remove(job);
        if (activeJob == job) activeJob = null;
        job.transferring = false;
        job.cancelRequested = true;
        job.failed = false;
        job.finished = true;
        job.indeterminate = false;
        job.stage = stage;
        setControlsBusy(false);
        updateBatchModeIfEmpty();
        startNextQueued();
        saveQueueState();
        renderQueue();
    }

    private void applyPaused(Job job) {
        pendingJobs.remove(job);
        if (activeJob == job) activeJob = null;
        job.transferring = false;
        job.pauseRequested = false;
        job.paused = true;
        job.indeterminate = false;
        job.stage = "Paused · Resume when ready";
        setControlsBusy(false);
        updateBatchModeIfEmpty();
        startNextQueued();
        saveQueueState();
        renderQueue();
    }

    /** Caller must hold {@link QueueStore#LOCK}. */
    private void removeSavedRow(String jobId) {
        String raw = preferences.getString(RECOVERABLE_QUEUE_PREF, "");
        if (raw.isEmpty()) return;
        try {
            JSONObject saved = new JSONObject(raw);
            JSONArray before = saved.optJSONArray("jobs");
            JSONArray after = new JSONArray();
            if (before != null) for (int i = 0; i < before.length(); i++) {
                JSONObject item = before.optJSONObject(i);
                if (item != null && !jobId.equals(item.optString("id"))) after.put(item);
            }
            if (after.length() == 0) preferences.edit().remove(RECOVERABLE_QUEUE_PREF).apply();
            else { saved.put("jobs", after); preferences.edit().putString(RECOVERABLE_QUEUE_PREF, saved.toString()).apply(); }
        } catch (Exception ignored) { }
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        preferences = getSharedPreferences("aetherforge_settings", MODE_PRIVATE);
        Diag.recordProcessStart(this);
        Extras.start(this);
        QuestKeepAwake.restoreIfStale(this);
        simpleUi = false; // The classic look was retired; its switch is gone from Settings.
        launcherMode = preferences.getBoolean("launcher_mode", false);
        recordVisit();
        applyLanguage();
        gridMode =preferences.getBoolean("gallery_mode", true);
        tileColumns = Math.max(1, Math.min(10, preferences.getInt("tile_columns", 5)));
        // Start in Installed every time; other filters remain selectable for this session.
        activeFilter = "Installed";
        activeSort = savedChoice("active_sort", "Popularity", "Name", "Updated", "Size", "Popularity");
        sortAscending = preferences.getBoolean("sort_ascending", false);
        activeTheme = savedChoice("theme", "Midnight", "Midnight", "Ocean", "Light");
        if (!preferences.getBoolean("adult_default_off_migrated", false)) {
            preferences.edit().putBoolean("show_adult_content", false).putBoolean("adult_default_off_migrated", true).apply();
        }
        showAdultContent = preferences.getBoolean("show_adult_content", false);
        applyTheme();
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        IntentFilter filter = new IntentFilter(getPackageName() + PackageInstallReceiver.ACTION_PROGRESS);
        registerReceiver(installProgressReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
        registerReceiver(transferProgressReceiver,
                new IntentFilter(TransferKeepAliveService.ACTION_PROGRESS), Context.RECEIVER_NOT_EXPORTED);
        if (!BuildConfig.OFFICIAL) {
            IntentFilter added = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
            added.addAction(Intent.ACTION_PACKAGE_REPLACED);
            added.addDataScheme("package");
            registerReceiver(officialAddedReceiver, added, Context.RECEIVER_EXPORTED);
        }
        if (savedInstanceState == null) checkForUpdate(false);
        else refreshUpdateChip();
        if (savedInstanceState == null && Extras.HAS_NEWS) loadNews();
        if (savedInstanceState == null || startupPopupsAfterRecreate) {
            startupPopupsAfterRecreate = false;
            getWindow().getDecorView().postDelayed(() -> {
                if (isFinishing() || isDestroyed()) return;
                try {
                    if (!L.chosen(this)) { chooseLanguageFirst(); return; }
                    showWhatsNew();
                    if (restoreDecisionPending()) offerSettingsRestore();
                    else offerAdvancedMode();
                } catch (RuntimeException ignored) { }
            }, 1500);
        }
        // Advanced mode was set up before: reconnect quietly (after a restart this switches
        // wireless debugging back on) and put the saved performance choices back.
        if (savedInstanceState == null && preferences.getBoolean("advanced_connected_once", false)) resumeAdvancedMode();
        setContentView(createScreen());
        if (isApkIntent(getIntent())) {
            setStatus("Preparing the selected APK…");
            handleApkIntent(getIntent());
        } else {
            restoreQueueState();
            setStatus("Loading your server library…");
            connectToCatalog();
            resumeRecoveredQueue();
        }
    }

    @Override protected void onDestroy() {
        loadingHandler.removeCallbacksAndMessages(null);
        try { unregisterReceiver(installProgressReceiver); } catch (IllegalArgumentException ignored) { }
        try { unregisterReceiver(transferProgressReceiver); } catch (IllegalArgumentException ignored) { }
        if (!BuildConfig.OFFICIAL) try { unregisterReceiver(officialAddedReceiver); } catch (IllegalArgumentException ignored) { }
        saveQueueState();
        boolean backgroundTransferContinues = activeJob != null && isPausableDownload(activeJob)
                && TransferKeepAliveService.isRunning();
        if (activeJob != null && isPausableDownload(activeJob) && !backgroundTransferContinues) {
            activeJob.pauseRequested = true;
            activeJob.cancellation.pause();
        }
        forceReleaseDownloadWakeLock();
        catalogNetwork.shutdownNow();
        if (!backgroundTransferContinues) transferNetwork.shutdownNow();
        artwork.shutdownNow();
        apkImports.shutdownNow();
        super.onDestroy();
    }

    /** The app's screen while it is in front, for messages that must not be missed. */
    private static java.lang.ref.WeakReference<MainActivity> shown = new java.lang.ref.WeakReference<>(null);
    static MainActivity current() { return shown.get(); }

    /** Coming back to the app counts as opening it. */
    @Override protected void onStart() {
        super.onStart();
        Extras.opened(this, headsetCode(), ownVersion(), L.isArabic());
    }

    @Override protected void onPause() {
        super.onPause();
        if (shown.get() == this) shown = new java.lang.ref.WeakReference<>(null);
        // Leaving the app: quietly refresh the one-file backup of settings and layout.
        new Thread(() -> { try { writeSettingsBackup(); } catch (RuntimeException ignored) { } }, "AetherForgeSettingsBackup").start();
    }

    @Override protected void onResume() {
        super.onResume();
        shown = new java.lang.ref.WeakReference<>(this);
        // Android's uninstall confirmation returns here. Re-query package state so the
        // removed app does not remain cached as installed in cards or version menus.
        installedVersions.clear();
        endPlaySession(); // coming back here ends the game session that was started from the launcher
        if (uninstallPrompting) nextQueuedUninstall(); // Android has finished asking about one app; on to the next
        maybeShowOfficialInstalled();
        maybeShowAdvancedBroken();
        try { finishShelfRestores(); } catch (RuntimeException ignored) { }
        if (launcherMode || (entries != null && !entries.isEmpty())) renderEntries();
        if (batteryOptimizationStatus != null) batteryOptimizationStatus.setText(L.t(batteryOptimizationText()));
        if (permissionsRefresh != null) permissionsRefresh.run();
        if (manualPermissionJob != null && canInstallPackages()) {
            Job job = manualPermissionJob; manualPermissionJob = null;
            if (activeJob == job) {
                job.awaitingInstallPermission = false;
                job.downloadReady = false;
                submitInstall(job.entry, job.releaseFiles, job);
            } else if (activeJob == null && pendingJobs.isEmpty() && readyJobs.isEmpty()) {
                activeJob = job; submitInstall(job.entry, job.releaseFiles, job);
            } else {
                batchMode = true; job.downloadReady = true; job.stage = "Ready to install"; readyJobs.add(job); renderQueue();
            }
        }
        if (individuallyRequestedInstall != null && canInstallPackages()
                && (individuallyRequestedInstall.releaseFiles == null
                || !individuallyRequestedInstall.releaseFiles.hasData()
                || Environment.isExternalStorageManager())) {
            Job job = individuallyRequestedInstall;
            individuallyRequestedInstall = null;
            readyJobs.remove(job);
            startReadyInstallJob(job, false);
            return;
        }
        if (pendingJob != null && Environment.isExternalStorageManager()) {
            continueObbInstall(pendingJob);
            return;
        }
        if (batchMode && !batchInstallSequence && activeJob == null && pendingJobs.isEmpty()
                && !readyJobs.isEmpty() && readyJobs.get(0).awaitingObbPermission
                && Environment.isExternalStorageManager()) {
            batchInstallSequence = true;
            startNextReadyInstall();
        }
        if (batchMode && !batchInstallSequence && activeJob == null && pendingJobs.isEmpty()
                && !readyJobs.isEmpty() && readyJobs.get(0).awaitingInstallPermission && canInstallPackages()) {
            batchInstallSequence = true;
            startNextReadyInstall();
        }
    }

    private void restoreQueueState() {
        boolean parsed = false;
        synchronized (QueueStore.LOCK) {
            String raw = preferences.getString(RECOVERABLE_QUEUE_PREF, "");
            if (raw.isEmpty()) return;
            try {
                JSONObject saved = new JSONObject(raw);
                batchMode = saved.optBoolean("batch", false);
                JSONArray savedJobs = saved.optJSONArray("jobs");
                if (savedJobs == null) return;
                int recovered = 0;
                for (int i = 0; i < savedJobs.length(); i++) {
                    JSONObject item = savedJobs.optJSONObject(i);
                    if (item == null || "install_committed".equals(item.optString("state"))) continue;
                    String state = item.optString("state", "download");
                    String savedId = item.optString("id", "");
                    String[] fields = new String[] {
                            item.optString("game"), item.optString("release"), item.optString("package"),
                            item.optString("version"), item.optString("updated"), item.optString("size"),
                            item.optString("popularity")
                    };
                    CatalogEntry entry = new CatalogEntry(fields);
                    long installed = installedVersion(entry.packageName);
                    long requested = entry.versionNumber();
                    // A staged row whose version is already installed is a finished install
                    // that was never cleared. Rows still downloading are left alone: the user
                    // may be reinstalling the same version or installing an older one, and the
                    // service may be writing those files right now.
                    if ("ready".equals(state) && installed >= 0 && requested > 0 && installed >= requested
                            && !TransferKeepAliveService.isActiveJob(savedId)) {
                        ForgeServerClient.cleanupReleaseForEntry(new File(getFilesDir(), "downloads"), entry);
                        continue;
                    }
                    Job job = new Job(entry);
                    if (!savedId.isEmpty()) job.id = savedId;
                    job.epoch = item.optInt("epoch", 0);
                    jobs.add(job);
                    if ("failed".equals(state)) {
                        job.failed = true;
                        job.finished = true;
                        job.indeterminate = false;
                        job.stage = item.optString("stage", "Download failed. Tap retry to try again.");
                        recovered++;
                        continue;
                    }
                    if ("paused".equals(state)) {
                        job.paused = true;
                        job.indeterminate = false;
                        job.stage = "Paused · Resume when ready";
                        recovered++;
                        continue;
                    }
                    ForgeServerClient.ReleaseFiles staged = "ready".equals(state) ? restoreStagedRelease(entry) : null;
                    if (staged != null) {
                        job.releaseFiles = staged;
                        job.downloadReady = true;
                        job.stage = "Recovered · ready to install";
                        job.progress = 100;
                        job.indeterminate = false;
                        readyJobs.add(job);
                    } else if ("ready".equals(state)) {
                        // Downloaded, but its files are gone (normally because it was handed to
                        // Android to install). Never download it again by itself: if the game is
                        // installed, the row is finished; otherwise the user can retry.
                        if (installed >= 0 && (requested <= 0 || installed >= requested)) {
                            jobs.remove(job);
                            continue;
                        }
                        job.epoch++;
                        job.failed = true;
                        job.finished = true;
                        job.indeterminate = false;
                        job.stage = "The downloaded files were cleared. Tap retry to download again.";
                        recovered++;
                        continue;
                    } else {
                        job.stage = "Recovered · resuming download";
                        job.indeterminate = true;
                        pendingJobs.add(job);
                    }
                    recovered++;
                }
                if (recovered > 1) batchMode = true;
                parsed = true;
            } catch (Exception ex) {
                Log.w(LOG_TAG, "Could not restore saved queue state; leaving staged files for a manual retry.");
                preferences.edit().remove(RECOVERABLE_QUEUE_PREF).apply();
            }
        }
        if (parsed) saveQueueState();
    }

    private ForgeServerClient.ReleaseFiles restoreStagedRelease(CatalogEntry entry) {
        try {
            ForgeServerClient.ReleaseFiles staged = ForgeServerClient.restoreReleaseFiles(
                    entry, new File(getFilesDir(), "downloads"));
            if (staged == null) return null;
            boolean packageMatches = false;
            for (File apk : staged.apks) {
                PackageInfo info = getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), 0);
                if (info != null && entry.packageName.equals(info.packageName)) { packageMatches = true; break; }
            }
            return packageMatches ? staged : null;
        } catch (Exception ignored) { return null; }
    }

    private void resumeRecoveredQueue() {
        if (!pendingJobs.isEmpty()) startNextQueued();
        else if (!readyJobs.isEmpty() && !batchMode) startNextReadyInstall();
        else renderQueue();
    }

    /**
     * Writes this screen's view of the queue. The transfer service writes outcomes into the
     * same saved rows from its own thread, so this is a merge under the shared lock: a row
     * this screen still believes is downloading is never allowed to overwrite an outcome
     * ("ready", "failed", "paused") the service already recorded for the same attempt.
     * Without that, a stale save could put a finished job back to "download" and make the
     * service unpack it again while it was being installed.
     */
    private void saveQueueState() {
        synchronized (QueueStore.LOCK) {
            try {
                Map<String, JSONObject> previousById = new HashMap<>();
                List<JSONObject> committed = new ArrayList<>();
                String previous = preferences.getString(RECOVERABLE_QUEUE_PREF, "");
                if (!previous.isEmpty()) {
                    JSONArray priorJobs = new JSONObject(previous).optJSONArray("jobs");
                    if (priorJobs != null) for (int i = 0; i < priorJobs.length(); i++) {
                        JSONObject item = priorJobs.optJSONObject(i);
                        if (item == null) continue;
                        previousById.put(item.optString("id"), item);
                        if ("install_committed".equals(item.optString("state"))) committed.add(item);
                    }
                }
                JSONArray recovered = new JSONArray();
                Set<String> ids = new HashSet<>();
                if (activeJob != null) appendRecoverableJob(recovered, ids, activeJob, previousById);
                for (Job job : pendingJobs) appendRecoverableJob(recovered, ids, job, previousById);
                for (Job job : readyJobs) appendRecoverableJob(recovered, ids, job, previousById);
                for (Job job : jobs) if (job.paused || job.failed) appendRecoverableJob(recovered, ids, job, previousById);
                for (JSONObject item : committed) if (ids.add(item.optString("id"))) recovered.put(item);

                if (recovered.length() == 0) {
                    preferences.edit().remove(RECOVERABLE_QUEUE_PREF).apply();
                    return;
                }
                JSONObject saved = new JSONObject();
                saved.put("batch", batchMode);
                saved.put("jobs", recovered);
                preferences.edit().putString(RECOVERABLE_QUEUE_PREF, saved.toString()).apply();
            } catch (Exception ignored) { }
        }
    }

    private void appendRecoverableJob(JSONArray target, Set<String> ids, Job job,
                                      Map<String, JSONObject> previousById) throws Exception {
        if (job == null || (job.finished && !job.failed) || job.manualApk || job.cancelRequested || !ids.add(job.id)) return;
        String state = job.failed ? "failed" : job.paused ? "paused"
                : job.downloadReady || job.releaseFiles != null || readyJobs.contains(job) ? "ready" : "download";
        JSONObject prior = previousById.get(job.id);
        boolean sameAttempt = prior != null && prior.optInt("epoch", 0) == job.epoch;
        // Android is installing this one (its confirmation window was shown). Saving the queue
        // must never turn that back into "ready": the app would then download or install the
        // game a second time when it reopens, which the Quest often does after "Install".
        if (!job.failed && !job.paused && (job.awaitingConfirmation
                || (sameAttempt && "install_committed".equals(prior.optString("state"))))) {
            if (sameAttempt && "install_committed".equals(prior.optString("state"))) { target.put(prior); return; }
            state = "install_committed";
        }
        if (sameAttempt && "download".equals(state)) {
            String priorState = prior.optString("state");
            if ("ready".equals(priorState) || "failed".equals(priorState) || "paused".equals(priorState)) {
                // The service already finished this attempt; its broadcast has not been
                // handled here yet. Keep its row exactly as it wrote it.
                target.put(prior);
                return;
            }
        }
        JSONObject item = new JSONObject();
        item.put("id", job.id);
        item.put("game", job.entry.gameName);
        item.put("release", job.entry.releaseName);
        item.put("package", job.entry.packageName);
        item.put("version", job.entry.versionCode);
        item.put("updated", job.entry.updatedAt);
        item.put("size", job.entry.sizeMb);
        item.put("popularity", job.entry.popularity);
        item.put("epoch", job.epoch);
        if (sameAttempt && "download".equals(state)) {
            // Keep the service's own bookkeeping for a row it is working on.
            if ("processing".equals(prior.optString("state"))) state = "processing";
            if (prior.has("starts")) item.put("starts", prior.optInt("starts", 0));
        }
        item.put("state", state);
        if (job.failed) item.put("stage", job.stage);
        target.put(item);
    }

    private View createScreen() {
        filterChips.clear();
        sortChips.clear();
        root = new FrameLayout(this);
        if (simpleUi) root.setBackgroundColor(BACKGROUND);
        else root.setBackground(mainBackground());
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(32), dp(20), dp(32), dp(86));

        page.addView(simpleUi ? createSimpleHeader() : createMainHeader());

        FrameLayout searchBox = new FrameLayout(this);
        searchInput = new EditText(this);
        searchInput.setSingleLine(true);
        searchInput.setTextSize(17);
        searchInput.setHint(L.t(launcherMode ? "Search your apps" : "Search games, versions, or package names"));
        // Kept while the app is open (for example across a language switch), never across launches:
        // a forgotten search silently hid most of the library and the launcher.
        searchInput.setText(searchKeptThisLaunch ? preferences.getString("search_query", "") : "");
        searchKeptThisLaunch = true;
        searchInput.setHintTextColor(MUTED);
        searchInput.setTextColor(TEXT);
        searchInput.setPaddingRelative(dp(20), dp(8), dp(58), dp(8));
        searchInput.setBackground(simpleUi ? rounded(SURFACE, 14) : outlined(SURFACE, STROKE, 20));
        searchBox.addView(searchInput, new FrameLayout.LayoutParams(-1, -1));
        TextView clearSearch = text("✕", 17, MUTED, true);
        clearSearch.setGravity(Gravity.CENTER);
        clearSearch.setContentDescription(L.t("Clear search"));
        clearSearch.setClickable(true);
        clearSearch.setFocusable(true);
        clearSearch.setOnClickListener(v -> searchInput.setText(""));
        clearSearch.setVisibility(searchInput.getText().length() > 0 ? View.VISIBLE : View.GONE);
        searchBox.addView(clearSearch, new FrameLayout.LayoutParams(dp(54), -1, Gravity.END | Gravity.CENTER_VERTICAL));
        LinearLayout.LayoutParams searchParams = params(-1, dp(54));
        searchParams.topMargin = dp(18);
        page.addView(searchBox, searchParams);
        searchInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                clearSearch.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                preferences.edit().putString("search_query", s.toString()).apply(); renderEntries();
            }
            @Override public void afterTextChanged(Editable s) { }
        });

        page.addView(createDashboard());

        LinearLayout filters = row(Gravity.CENTER_VERTICAL);
        filters.setPaddingRelative(simpleUi ? dp(16) : dp(4), dp(12), 0, 0);
        LinearLayout.LayoutParams filterLabelParams = params(-2, -2);
        filterLabelParams.setMarginEnd(dp(12));
        filters.addView(text("Filter", 14, MUTED, true), filterLabelParams);
        addFilter(filters, "All");
        addFilter(filters, "Updates");
        addFilter(filters, "Installed");
        addFilter(filters, "Favorites");
        addFilter(filters, "New");
        // One button that queues every available update; hidden while there are none.
        filters.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        updateAllButton = button("Update all", SURFACE_ALT);
        updateAllButton.setTextColor(Color.WHITE);
        paintState(updateAllButton, "Update available", 21);
        updateAllButton.setPadding(dp(18), 0, dp(18), 0);
        updateAllButton.setOnClickListener(v -> updateAll());
        updateAllButton.setVisibility(View.GONE);
        filters.addView(updateAllButton, params(-2, dp(42)));
        page.addView(filters);
        // The launcher has no library filters or sorting; it is just your apps.
        if (launcherMode) filters.setVisibility(View.GONE);

        LinearLayout sorts = row(Gravity.CENTER_VERTICAL);
        sorts.setPaddingRelative(simpleUi ? dp(16) : dp(4), dp(8), 0, dp(4));
        LinearLayout.LayoutParams sortLabelParams = params(-2, -2);
        sortLabelParams.setMarginEnd(dp(12));
        sorts.addView(text("Sort", 14, MUTED, true), sortLabelParams);
        addSort(sorts, "Name");
        addSort(sorts, "Updated");
        addSort(sorts, "Size");
        addSort(sorts, "Popularity");
        // The two library-only controls, at the end of the library's own row.
        sorts.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        viewModeButton = button(gridMode ? "Tiles" : "Compact", SURFACE_ALT);
        viewModeButton.setTextSize(13);
        viewModeButton.setPadding(dp(16), 0, dp(16), 0);
        viewModeButton.setOnClickListener(v -> toggleViewMode());
        sorts.addView(viewModeButton, params(-2, dp(42)));
        LinearLayout.LayoutParams refreshParams = params(-2, dp(42));
        refreshParams.setMarginStart(dp(8));
        sorts.addView(createRefreshSlot(), refreshParams);
        page.addView(sorts);
        if (launcherMode) sorts.setVisibility(View.GONE);

        galleryControls = row(Gravity.CENTER_VERTICAL);
        galleryControls.setVisibility(gridMode || launcherMode ? View.VISIBLE : View.GONE);
        tileCountLabel = text("Columns: " + tileColumns, 15, MUTED, true);
        galleryControls.addView(tileCountLabel, new LinearLayout.LayoutParams(dp(190), -2));
        tileSlider = new SeekBar(this);
        tileSlider.setMax(9);
        tileSlider.setProgress(tileColumns - 1);
        if (!simpleUi) {
            tileSlider.setProgressTintList(android.content.res.ColorStateList.valueOf(ORANGE));
            tileSlider.setThumbTintList(android.content.res.ColorStateList.valueOf(ORANGE));
        }
        galleryControls.addView(tileSlider, new LinearLayout.LayoutParams(0, dp(48), 1f));
        tileSlider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                tileColumns = progress + 1;
                tileCountLabel.setText(L.t("Columns: " + tileColumns));
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) { }
            @Override public void onStopTrackingTouch(SeekBar seekBar) {
                preferences.edit().putInt("tile_columns", tileColumns).apply();
                renderEntries();
            }
        });
        page.addView(galleryControls);

        statusView = text("Not connected", 15, MUTED, false);
        LinearLayout.LayoutParams statusParams = params(-1, -2);
        statusParams.topMargin = dp(6);
        page.addView(statusView, statusParams);
        libraryLoadBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        libraryLoadBar.setIndeterminate(true);
        tintProgress(libraryLoadBar);
        LinearLayout.LayoutParams loadBarParams = params(-1, dp(7));
        loadBarParams.topMargin = dp(5);
        page.addView(libraryLoadBar, loadBarParams);
        libraryLoadBar.setVisibility(View.GONE);

        cards = new LinearLayout(this);
        cards.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams cardsParams = params(-1, -2);
        cardsParams.topMargin = dp(10);
        page.addView(cards, cardsParams);
        loadMoreButton = button("Load more", SURFACE_ALT);
        loadMoreButton.setOnClickListener(v -> appendPage());
        page.addView(loadMoreButton, params(-1, dp(48)));
        loadMoreButton.setVisibility(View.GONE);

        ScrollView scroll = new ScrollView(this);
        libraryScroll = scroll;
        scroll.setFillViewport(true);
        scroll.setClipChildren(false);
        page.setClipChildren(false);
        page.setClipToPadding(false);
        scroll.addView(page);
        scroll.setOnScrollChangeListener((View v, int sx, int sy, int ox, int oy) -> {
            if (sy + scroll.getHeight() >= page.getHeight() - dp(500)) appendPage();
        });
        root.addView(scroll, new FrameLayout.LayoutParams(-1, -1));

        queueButton = button("Queue", simpleUi ? ACCENT : ORANGE);
        if (!simpleUi) queueButton.setBackground(fill(ORANGE, 29));
        queueButton.setElevation(dp(7));
        queueButton.setPadding(dp(22), 0, dp(22), 0);
        queueButton.setOnClickListener(v -> toggleQueue());
        FrameLayout.LayoutParams queueButtonParams = new FrameLayout.LayoutParams(-2, dp(58),
                Gravity.BOTTOM | Gravity.RIGHT);
        queueButtonParams.setMargins(0, 0, dp(24), dp(22));
        queueButton.setMinWidth(dp(150));
        root.addView(queueButton, queueButtonParams);

        queueScrim = new View(this);
        queueScrim.setBackgroundColor(Color.argb(150, 0, 0, 0));
        queueScrim.setVisibility(View.GONE);
        queueScrim.setClickable(true);
        queueScrim.setOnClickListener(v -> { if (queueVisible) toggleQueue(); });
        root.addView(queueScrim, new FrameLayout.LayoutParams(-1, -1));

        queuePanel = createQueuePanel();
        FrameLayout.LayoutParams panelParams = new FrameLayout.LayoutParams(dp(410), -1, Gravity.RIGHT);
        root.addView(queuePanel, panelParams);
        queuePanel.setTranslationX(dp(420));
        queuePanel.setVisibility(View.GONE);
        refreshButton.setVisibility(catalogLoading ? View.GONE : View.VISIBLE);
        refreshSpinner.setVisibility(catalogLoading ? View.VISIBLE : View.GONE);
        libraryLoadBar.setVisibility(catalogLoading ? View.VISIBLE : View.GONE);
        return root;
    }

    /** The original header, kept for the "Simple UI" setting. */
    private View createSimpleHeader() {
        LinearLayout header = row(Gravity.CENTER_VERTICAL);
        LinearLayout titleBlock = new LinearLayout(this);
        titleBlock.setOrientation(LinearLayout.VERTICAL);
        titleBlock.addView(text(getString(R.string.app_name), 31, TEXT, true));
        titleBlock.addView(text("Browse, choose a version, and install on your headset", 15, MUTED, false));
        header.addView(titleBlock, new LinearLayout.LayoutParams(0, -2, 1f));
        header.addView(languageSwitch(), params(-2, -2));
        viewModeButton = button(gridMode ? "Tiles" : "Compact", SURFACE_ALT);
        viewModeButton.setOnClickListener(v -> toggleViewMode());
        header.addView(viewModeButton, weightedButtonParams());
        header.addView(createRefreshSlot(), weightedButtonParams());
        Button settings = button("⚙", SURFACE_ALT);
        settings.setTextSize(21);
        settings.setContentDescription(L.t("Settings"));
        settings.setOnClickListener(v -> openSettings());
        header.addView(settings, weightedButtonParams());
        Button setup = button("Setup", SURFACE_ALT);
        setup.setOnClickListener(v -> openSetup());
        header.addView(setup, weightedButtonParams());
        Button installApk = button("Install APK", GREEN);
        installApk.setOnClickListener(v -> chooseManualApk());
        header.addView(installApk, weightedButtonParams());
        return header;
    }

    private View createMainHeader() {
        LinearLayout header = row(Gravity.CENTER_VERTICAL);
        ImageView logo = new ImageView(this);
        logo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        logo.setImageBitmap(logoBitmap());
        GradientDrawable logoFrame = rounded(Color.BLACK, 18);
        logoFrame.setStroke(dp(1), STROKE);
        logo.setBackground(logoFrame);
        logo.setClipToOutline(true);
        header.addView(logo, params(dp(64), dp(64)));

        LinearLayout titleBlock = new LinearLayout(this);
        titleBlock.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(getString(R.string.app_name), 31, TEXT, true);
        title.setLetterSpacing(0.02f);
        float titleWidth = title.getPaint().measureText(title.getText().toString());
        title.getPaint().setShader(new android.graphics.LinearGradient(0, 0, Math.max(1f, titleWidth), 0,
                new int[]{ORANGE, PINK, PURPLE, CYAN}, null, android.graphics.Shader.TileMode.CLAMP));
        title.setSingleLine(true);
        titleBlock.addView(title);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-2, -2);
        titleParams.setMarginStart(dp(16));
        header.addView(titleBlock, titleParams);
        // The header never scrolls and nothing in it moves between the two modes: the same
        // buttons, in the same order, in both. The mode switch sits right after the title.
        // (Tiles/Compact and Refresh live in the library's sort row, where they belong.)
        final LinearLayout outerHeader = header;
        Button mode = button(launcherMode ? "Library" : "Launcher", PURPLE);
        mode.setBackground(gradient(15, Color.rgb(0, 200, 255), Color.rgb(124, 77, 255))); // its own look: electric blue into violet
        mode.setMinWidth(dp(128)); // the same width for either word, so nothing shifts
        mode.setOnClickListener(v -> toggleLauncherMode());
        LinearLayout.LayoutParams modeParams = new LinearLayout.LayoutParams(-2, dp(48));
        modeParams.setMarginStart(dp(18));
        outerHeader.addView(mode, modeParams);
        // News sits right next to the mode switch, in the same place in both modes. Always
        // shown, so nothing shifts; orange with a count when something is unread.
        Button news = null;
        if (Extras.HAS_NEWS) {
            news = button("News", SURFACE_ALT);
            news.setMinWidth(dp(110));
            news.setOnClickListener(v -> openNews());
            LinearLayout.LayoutParams newsParams = new LinearLayout.LayoutParams(-2, dp(48));
            newsParams.setMarginStart(dp(8));
            outerHeader.addView(news, newsParams);
            dashNews = news;
        }
        // Appears only while a newer Aether Forge is waiting, so it never clutters the bar.
        // Green with an arrow and a gentle pulse, so it stands apart from the orange buttons.
        Button update = button("Update", GREEN);
        update.setTypeface(Typeface.DEFAULT_BOLD);
        update.setPadding(dp(16), 0, dp(16), 0);
        // Always ask the sources again: a link remembered from earlier may have stopped working.
        update.setOnClickListener(v -> {
            L.toast(this, "Checking for the newest download link…", Toast.LENGTH_SHORT);
            checkForUpdate(true, false);
        });
        LinearLayout.LayoutParams updateParams = new LinearLayout.LayoutParams(-2, dp(48));
        updateParams.setMarginStart(dp(8));
        outerHeader.addView(update, updateParams);
        if (updatePulse != null) { updatePulse.cancel(); updatePulse = null; } // the bar is being rebuilt
        headerUpdate = update;
        headerTitle = titleBlock;
        headerTitleText = title;
        headerMode = mode;
        headerModeParams = modeParams;
        headerNewsButton = news;
        headerBar = outerHeader;
        headerCompact = false;
        refreshUpdateChip();
        refreshNewsChip();
        View spacer = new View(this);
        outerHeader.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));
        // The bar is full on a Quest panel. If the Update button (or a long News count) would
        // squeeze the buttons on the right, the title text steps aside (the logo stays), and
        // comes back once there is room again. The spacer's width is the room that is left.
        outerHeader.addOnLayoutChangeListener((v, l, tp, r, b, ol, ot, or, ob) -> outerHeader.post(() -> {
            int room = spacer.getWidth();
            int titleNeeds = Math.round(title.getPaint().measureText(title.getText().toString())) + dp(16) + dp(12);
            if (titleBlock.getVisibility() == View.VISIBLE && room == 0) titleBlock.setVisibility(View.GONE);
            else if (titleBlock.getVisibility() == View.GONE && room > titleNeeds) titleBlock.setVisibility(View.VISIBLE);
        }));

        header.addView(languageSwitch(), params(-2, -2));
        // "Setup" (server settings) moved into Settings: it is rarely needed and the header ran
        // out of room, which pushed Install APK off the edge.
        // Go to anything: one search over actions, installed apps and the library.
        Button palette = button("🔍", SURFACE_ALT);
        slim(palette);
        palette.setTextSize(18);
        palette.setContentDescription(L.t("Go to anything"));
        palette.setOnClickListener(v -> openPalette());
        header.addView(palette, headerButtonParams());
        Button settings = button("⚙", SURFACE_ALT);
        slim(settings);
        settings.setTextSize(20);
        settings.setContentDescription(L.t("Settings"));
        settings.setOnClickListener(v -> openSettings());
        header.addView(settings, headerButtonParams());
        // Advanced mode has its own button: the wrench.
        Button advancedButton = button("🔧", SURFACE_ALT);
        wrenchButton = advancedButton;
        slim(advancedButton);
        advancedButton.setTextSize(19);
        advancedButton.setContentDescription(L.t("Advanced mode"));
        advancedButton.setOnClickListener(v -> openAdvanced());
        header.addView(advancedButton, headerButtonParams());
        Button installApk = button("Install APK", ORANGE);
        installApk.setOnClickListener(v -> chooseManualApk());
        header.addView(installApk, headerButtonParams());
        return outerHeader;
    }

    /** Icon-only header buttons are kept narrow so the row always fits. */
    private void slim(Button button) {
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setPadding(dp(13), 0, dp(13), 0);
    }

    /**
     * Shown on the first open after an update: what is new in this version. The text written
     * into the app for this version is used; otherwise the release notes saved while the
     * update downloaded. Not shown on a fresh install or after going back to an older version.
     */
    private void showWhatsNew() {
        String current = ownVersion();
        String last = preferences.getString("last_run_version", "");
        boolean returning = !last.isEmpty() || preferences.contains("whats_new_seen");
        preferences.edit().putString("last_run_version", current).apply();
        if (current.isEmpty() || last.equals(current) || !returning) return;
        if (!last.isEmpty() && !Updater.isNewer(current, last)) return;
        String notes = WhatsNew.forVersion(current, L.isArabic());
        if (notes.isEmpty()) notes = Updater.readableNotes(preferences.getString("whats_new_notes_" + current, ""), L.isArabic());
        if (notes.isEmpty()) return;
        startupPopupShown = true;
        Sheet sheet = new Sheet("What's new", L.t("Aether Forge") + " " + current);
        addNotesBox(sheet.body, notes, 340);
        sheet.action("Got it", true, v -> sheet.dialog.dismiss());
        sheet.show();
    }

    // ---- Advanced mode stopped working --------------------------------------------------

    private Button wrenchButton;
    private Sheet brokenNotice;

    /** The wrench shows a warning while advanced mode needs fixing. */
    private void refreshWrench() {
        if (wrenchButton == null) return;
        boolean broken = AdbClient.broken(this);
        wrenchButton.setText(broken ? "🔧!" : "🔧");
        wrenchButton.setTextColor(broken ? ORANGE : TEXT);
    }

    /**
     * Once each time it breaks: a popup saying advanced mode stopped working, why, and a
     * button to fix it. Until it is fixed, installs use Android's normal window.
     */
    private void maybeShowAdvancedBroken() {
        refreshWrench();
        if (isFinishing() || isDestroyed() || !AdbClient.broken(this)) return;
        if (preferences.getBoolean(AdbClient.PREF_BROKEN_NOTIFIED, false)) return;
        if (brokenNotice != null && brokenNotice.dialog.isShowing()) return;
        preferences.edit().putBoolean(AdbClient.PREF_BROKEN_NOTIFIED, true).apply();
        boolean needsComputer = "permission".equals(preferences.getString(AdbClient.PREF_BROKEN_REASON, "key"));
        Sheet sheet = new Sheet("Advanced mode stopped working", L.t("Advanced mode"));
        brokenNotice = sheet;
        String[] paragraphs = needsComputer
                ? new String[]{"Wireless debugging is off, and the app cannot switch it on by itself.",
                               "This needs a computer once. Use the setup helper (see the steps below)."}
                : new String[]{"The headset no longer trusts Aether Forge, so installs will ask you to confirm again.",
                               "This usually happens when \"Always allow\" was not ticked, or the headset forgot the app."};
        for (String paragraph : paragraphs) {
            LinearLayout.LayoutParams p = params(-1, -2);
            p.bottomMargin = dp(12);
            sheet.body.addView(text(paragraph, 15, TEXT, false), p);
        }
        sheet.action("Later", false, v -> sheet.dialog.dismiss());
        sheet.action("Fix now", true, v -> { sheet.dialog.dismiss(); fixAdvanced(); });
        sheet.show();
    }

    /** Reconnects, which makes the headset ask again; or, when a computer is needed, shows how. */
    private void fixAdvanced() {
        if ("permission".equals(preferences.getString(AdbClient.PREF_BROKEN_REASON, "key"))) {
            L.toast(this, "This needs a computer once. Use the setup helper (see the steps below).", Toast.LENGTH_LONG);
            openAdvanced();
            return;
        }
        L.toast(this, "Put the headset on. When it asks, tick \"Always allow\", then press Allow.", Toast.LENGTH_LONG);
        adb("echo ok", 8, (output, error) -> L.toast(this, error == null
                ? "Fixed. Advanced mode is working again."
                : "It still is not working. Try again, or use the setup helper.", Toast.LENGTH_LONG));
    }

    /**
     * Right after the wearer approved this app: is it in the headset's list of approved keys?
     * Pressing Allow without ticking "Always allow" lets the app in once but saves nothing,
     * so the next connection fails. Runs on the advanced-mode thread. If the list cannot be
     * read on this headset, nothing is said.
     */
    private void checkApprovedForGood() {
        String found;
        try { found = AdbClient.shell(getApplicationContext(), "grep -c aetherforge@headset /data/misc/adb/adb_keys 2>&1", 10, 5).trim(); }
        catch (IOException | RuntimeException ex) { return; }
        if (!found.matches("[0-9]+")) { Diag.log(this, "Advanced mode: could not read the approved-key list."); return; }
        boolean forGood = Integer.parseInt(found) > 0;
        Diag.log(this, "Advanced mode: approved " + (forGood ? "for good." : "only this once."));
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            if (forGood) L.toast(this, "Approved for good. You will not need to allow it again.", Toast.LENGTH_LONG);
            else new Dlg().setTitle("Advanced mode")
                    .setMessage("You pressed Allow without ticking \"Always allow\", so the headset will ask again next time. Press Connect again and tick \"Always allow\".")
                    .setPositiveButton("Close", null).show();
        });
    }

    // ---- Custom builds: the official app installed next to this one ---------------------

    private final BroadcastReceiver officialAddedReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            Uri data = intent.getData();
            if (data != null && OFFICIAL_PACKAGE.equals(data.getSchemeSpecificPart())) maybeShowOfficialInstalled();
        }
    };

    private boolean officialInstalled() {
        try { getPackageManager().getPackageInfo(OFFICIAL_PACKAGE, 0); return true; }
        catch (PackageManager.NameNotFoundException ex) { return false; }
    }

    private Sheet officialNotice;

    /**
     * A build made without the official signing key cannot update itself from the official
     * release: Android refuses an update signed with another key. So it installs the official
     * app as a separate app, and only once that is done explains what happened.
     */
    private void maybeShowOfficialInstalled() {
        if (BuildConfig.OFFICIAL || isFinishing() || isDestroyed()) return;
        if (!preferences.getBoolean("official_install_started", false) || preferences.getBoolean("official_notice_done", false)) return;
        if (!officialInstalled()) return;
        if (officialNotice != null && officialNotice.dialog.isShowing()) return;
        preferences.edit().putBoolean("official_notice_done", true).apply();
        Sheet sheet = new Sheet("Official version installed", L.t("Aether Forge"));
        officialNotice = sheet;
        String[] paragraphs = {
                "The official Aether Forge is now installed as its own app, next to this one.",
                "This copy was built from the source code with a different signing key, so Android cannot update it. That is why the official version was installed separately.",
                "Settings in this copy are not moved to the official app. You can keep both, or delete this copy."};
        for (String paragraph : paragraphs) {
            TextView words = text(paragraph, 15, TEXT, false);
            LinearLayout.LayoutParams p = params(-1, -2);
            p.bottomMargin = dp(12);
            sheet.body.addView(words, p);
        }
        sheet.quietAction("Delete this copy", v -> {
            sheet.dialog.dismiss();
            try { startActivity(new Intent(Intent.ACTION_DELETE, Uri.parse("package:" + getPackageName()))); }
            catch (ActivityNotFoundException ex) { L.toast(this, "Could not open the uninstall window.", Toast.LENGTH_LONG); }
        });
        sheet.action("Keep both", false, v -> sheet.dialog.dismiss());
        sheet.action("Open official app", true, v -> {
            sheet.dialog.dismiss();
            Intent open = getPackageManager().getLaunchIntentForPackage(OFFICIAL_PACKAGE);
            if (open != null) startActivity(open);
            else L.toast(this, "Open Aether Forge from your apps.", Toast.LENGTH_LONG);
        });
        sheet.show();
    }

    private LinearLayout.LayoutParams headerButtonParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(48));
        p.setMarginStart(dp(8));
        return p;
    }

    private View createRefreshSlot() {
        FrameLayout refreshSlot = new FrameLayout(this);
        refreshButton = button("Refresh", SURFACE_ALT);
        refreshButton.setOnClickListener(v -> { manualRefresh = true; connectToCatalog(); });
        refreshSlot.addView(refreshButton, new FrameLayout.LayoutParams(-1, -1));
        refreshSpinner = new ProgressBar(this);
        if (!simpleUi) refreshSpinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ORANGE));
        refreshSlot.addView(refreshSpinner, new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
        refreshSpinner.setVisibility(View.GONE);
        refreshSlot.setMinimumWidth(dp(96));
        return refreshSlot;
    }

    private void toggleViewMode() {
        gridMode = !gridMode;
        preferences.edit().putBoolean("gallery_mode", gridMode).apply();
        galleryControls.setVisibility(gridMode || launcherMode ? View.VISIBLE : View.GONE);
        viewModeButton.setText(L.t(gridMode ? "Tiles" : "Compact"));
        renderEntries();
    }

    /** Arabic / English switch on the main screen. The choice is saved the moment it is tapped. */
    private View languageSwitch() {
        LinearLayout box = row(Gravity.CENTER_VERTICAL);
        box.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        box.setPadding(dp(4), dp(4), dp(4), dp(4));
        box.setBackground(simpleUi ? rounded(SURFACE_ALT, 12) : outlined(SURFACE, STROKE, 24));
        box.addView(languageOption("العربية", "ar"), params(-2, dp(40)));
        box.addView(languageOption("English", "en"), params(-2, dp(40)));
        return box;
    }

    private TextView languageOption(String label, String code) {
        boolean selected = code.equals(L.isArabic() ? "ar" : "en");
        TextView option = new TextView(this);
        option.setText(label);
        option.setTextSize(14);
        option.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        option.setGravity(Gravity.CENTER);
        option.setPadding(dp(16), 0, dp(16), 0);
        option.setTextColor(selected ? Color.WHITE : MUTED);
        if (selected) option.setBackground(simpleUi ? rounded(ACCENT, 10) : fill(ORANGE, 20));
        option.setClickable(true);
        option.setFocusable(true);
        option.setOnClickListener(v -> { if (!selected) changeLanguage(code); });
        return option;
    }

    private void changeLanguage(String code) {
        L.set(this, code);
        applyLanguage();
        rebuildScreen();
    }

    /** Applies the saved language and its reading direction to this window and its dialogs. */
    private void applyLanguage() {
        L.init(this);
        Locale locale = L.isArabic() ? new Locale("ar") : Locale.ENGLISH;
        android.content.res.Configuration config = new android.content.res.Configuration(getResources().getConfiguration());
        config.setLocale(locale);
        config.setLayoutDirection(locale);
        getResources().updateConfiguration(config, getResources().getDisplayMetrics());
        getWindow().getDecorView().setLayoutDirection(L.isArabic()
                ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyLanguage();
    }

    /** Rebuilds the whole screen after a language, theme or layout change. Queue state is untouched. */
    private void rebuildScreen() {
        queueVisible = false;
        applyTheme();
        setContentView(createScreen());
        setStatus(lastStatus);
        renderEntries();
        renderQueue();
    }

    private void setStatus(String raw) {
        lastStatus = raw == null ? "" : raw;
        if (statusView != null) statusView.setText(L.t(lastStatus));
    }

    private LinearLayout createQueuePanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22), dp(24), dp(22), dp(24));
        if (simpleUi) panel.setBackground(rounded(SURFACE, 0));
        else {
            GradientDrawable glass = new GradientDrawable();
            glass.setColor(SURFACE);
            glass.setStroke(dp(1), STROKE);
            glass.setCornerRadii(new float[]{dp(26), dp(26), 0, 0, 0, 0, dp(26), dp(26)});
            panel.setBackground(glass);
        }
        LinearLayout header = row(Gravity.CENTER_VERTICAL);
        header.addView(text("Install queue", 23, TEXT, true), new LinearLayout.LayoutParams(0, -2, 1f));
        Button close = button("Close", SURFACE_ALT);
        close.setOnClickListener(v -> toggleQueue());
        header.addView(close, params(-2, dp(44)));
        panel.addView(header);
        TextView hint = text("Current and recent install activity", 14, MUTED, false);
        LinearLayout.LayoutParams hintParams = params(-1, -2);
        hintParams.topMargin = dp(6);
        panel.addView(hint, hintParams);
        queueFreeView = text("", 13, MUTED, false);
        panel.addView(queueFreeView, params(-1, -2));

        // Install without the "Install?" window. Saved: it stays as you leave it.
        boolean advanced = preferences.getBoolean("advanced_connected_once", false);
        View silent = toggle("Install without asking", preferences.getBoolean("silent_install", true),
                checked -> preferences.edit().putBoolean("silent_install", checked).apply());
        LinearLayout.LayoutParams silentParams = params(-1, -2); silentParams.topMargin = dp(8);
        panel.addView(silent, silentParams);
        // Switch the headset off when everything is done. Never saved: it is off again next time.
        View powerOff = toggle("Turn the headset off when the queue is done", powerOffWhenDone, checked -> {
            if (checked && !queueHasWork()) {
                L.toast(this, "There is nothing in the queue yet.", Toast.LENGTH_SHORT);
                rebuildScreenKeepingQueue();
                return;
            }
            powerOffWhenDone = checked;
            powerOffWaitingSince = 0;
            if (checked) checkPowerOff();
        });
        panel.addView(powerOff, params(-1, -2));
        if (!advanced) {
            setEnabledDeep(silent, false);
            setEnabledDeep(powerOff, false);
            panel.addView(text("These two need advanced mode (the wrench).", 12, MUTED, false));
        }
        installReadyButton = button("Install ready apps", GREEN);
        LinearLayout.LayoutParams installReadyParams = params(-1, dp(48)); installReadyParams.topMargin = dp(12);
        panel.addView(installReadyButton, installReadyParams);
        installReadyButton.setVisibility(View.GONE);
        installReadyButton.setOnClickListener(v -> {
            if (activeJob == null && pendingJobs.isEmpty() && !readyJobs.isEmpty()) {
                batchInstallSequence = true;
                startNextReadyInstall();
            }
        });
        clearFinishedButton = button("Clear finished items", SURFACE_ALT);
        LinearLayout.LayoutParams clearParams = params(-1, dp(44)); clearParams.topMargin = dp(10);
        panel.addView(clearFinishedButton, clearParams);
        clearFinishedButton.setVisibility(View.GONE);
        clearFinishedButton.setOnClickListener(v -> clearFinishedJobs());
        queueBody = new LinearLayout(this);
        queueBody.setOrientation(LinearLayout.VERTICAL);
        ScrollView queueScroll = new ScrollView(this);
        queueScroll.addView(queueBody);
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(-1, 0, 1f);
        bodyParams.topMargin = dp(10);
        panel.addView(queueScroll, bodyParams);
        return panel;
    }

    /** Removes rows that are only messages now: cancelled, deleted or completed items. */
    private void clearFinishedJobs() {
        List<Job> done = new ArrayList<>();
        for (Job job : jobs) if (job.finished && !job.failed) done.add(job);
        for (Job job : done) dismissJob(job);
        renderQueue();
    }

    private void dismissJob(Job job) {
        if (job == null || !job.finished || job.failed || job == activeJob) return;
        jobs.remove(job);
        pendingJobs.remove(job);
        readyJobs.remove(job);
    }

    private void toggleQueue() {
        if (Looper.myLooper() != Looper.getMainLooper()) { runOnUiThread(this::toggleQueue); return; }
        queueVisible = !queueVisible;
        if (queueVisible) {
            renderQueue();
            queueScrim.setVisibility(View.VISIBLE);
            queuePanel.setVisibility(View.VISIBLE);
            queuePanel.post(() -> queuePanel.animate().translationX(0).setDuration(230).start());
        } else {
            queuePanel.animate().translationX(queuePanel.getWidth() == 0 ? dp(420) : queuePanel.getWidth())
                    .setDuration(210).withEndAction(() -> { queuePanel.setVisibility(View.GONE); queueScrim.setVisibility(View.GONE); }).start();
        }
    }

    private void addFilter(LinearLayout parent, String label) {
        Button chip = button(label, SURFACE_ALT);
        chip.setTag(label);
        chip.setTextSize(14);
        chip.setPadding(dp(18), 0, dp(18), 0);
        chip.setBackground(chipBackground(label.equals(activeFilter), false));
        chip.setOnClickListener(v -> {
            if (activeFilter.equals(label)) return;
            activeFilter = label; preferences.edit().putString("active_filter", label).apply(); renderEntries(); refreshChips();
        });
        LinearLayout.LayoutParams p = params(-2, dp(42));
        p.setMarginEnd(dp(8));
        parent.addView(chip, p);
        filterChips.add(chip);
    }

    private void addSort(LinearLayout parent, String label) {
        Button chip = button(sortLabel(label), SURFACE_ALT);
        chip.setTag(label);
        chip.setTextSize(13);
        chip.setPadding(dp(16), 0, dp(16), 0);
        chip.setBackground(chipBackground(label.equals(activeSort), true));
        chip.setOnClickListener(v -> {
            if (activeSort.equals(label)) sortAscending = !sortAscending;
            else { activeSort = label; sortAscending = false; }
            preferences.edit().putString("active_sort", activeSort).putBoolean("sort_ascending", sortAscending).apply();
            renderEntries(); refreshChips();
        });
        LinearLayout.LayoutParams p = params(-2, dp(38));
        p.setMarginEnd(dp(8));
        parent.addView(chip, p);
        sortChips.add(chip);
    }

    /** Already translated; safe to pass through button() again. */
    private String sortLabel(String label) {
        String shown = L.t(label);
        return label.equals(activeSort) ? shown + (sortAscending ? " ↑" : " ↓") : shown;
    }

    private android.graphics.drawable.Drawable chipBackground(boolean selected, boolean sort) {
        if (simpleUi) return rounded(selected ? (sort ? PURPLE : ACCENT) : SURFACE_ALT, 12);
        return selected ? fill(sort ? PURPLE : ORANGE, 21) : outlined(SURFACE_ALT, STROKE, 21);
    }

    private void refreshChips() {
        // Chips are found by their tag (the English key), never by the text on them,
        // because that text is translated.
        for (Button chip : filterChips) {
            chip.setBackground(chipBackground(String.valueOf(chip.getTag()).equals(activeFilter), false));
        }
        for (Button chip : sortChips) {
            String key = String.valueOf(chip.getTag());
            chip.setText(sortLabel(key));
            chip.setBackground(chipBackground(key.equals(activeSort), true));
        }
    }

    /** Set by the Refresh button: a refresh the owner asked for always runs, and keeps the headset awake. */
    private volatile boolean manualRefresh;

    private void connectToCatalog() {
        if (catalogLoading) { refreshRequestedWhileLoading = true; return; }
        setCatalogLoading(true);
        setStatus("Checking for a saved catalogue…");
        catalogNetwork.execute(() -> {
            // Loading the list can take minutes; keep the headset and its Wi-Fi awake for it,
            // the same way downloads do, so setting the headset down cannot break it.
            PowerManager.WakeLock listLock = null;
            boolean keptAwake = false;
            try {
                PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
                if (powerManager != null) {
                    listLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AetherForge:catalogue");
                    listLock.acquire(20 * 60 * 1000L);
                }
            } catch (RuntimeException ignored) { }
            final boolean manual = manualRefresh;
            manualRefresh = false;
            try {
                ForgeServerClient.initialize(getApplicationContext());
                // Server settings are imported, or read online (official builds). With a saved copy the
                // library shows at once and the settings refresh quietly; without one we wait.
                boolean hadServer = RemoteConfig.hasServer(preferences);
                if (!hadServer) {
                    if (Extras.HAS_ONLINE_SERVER) runOnUiThread(() -> setStatus("Getting the server settings…"));
                    Extras.refreshServer(getApplicationContext());
                    if (!RemoteConfig.hasServer(preferences)) {
                        runOnUiThread(() -> {
                            setCatalogLoading(false);
                            setStatus(Extras.HAS_ONLINE_SERVER ? "Could not get the server settings. Check the internet connection, then press Refresh."
                                    : "No server yet. Open Setup and import a config file.");
                        });
                        return;
                    }
                }
                List<CatalogEntry> cached = ForgeServerClient.readCachedCatalog(getApplicationContext(), configuredBaseUri());
                catalogHasUsableCache = !cached.isEmpty();
                if (!cached.isEmpty()) runOnUiThread(() -> {
                    clearCatalogWaitMessages();
                    if (entries.isEmpty()) {
                        entries.clear(); entries.addAll(cached); installedVersions.clear(); calculatePopularityRanks();
                        setStatus("Showing your saved library while it refreshes…");
                        renderEntries();
                    }
                });
                else runOnUiThread(this::scheduleCatalogWaitMessages);
                if (hadServer) Extras.refreshServer(getApplicationContext());

                // Refresh only when it is worth it, and keep the headset awake only when there is
                // nothing saved to show (a server being loaded for the first time) or the owner
                // pressed Refresh. An everyday refresh is a quiet background nicety.
                final String server = configuredBaseUri();
                final String okKey = "catalog_ok:" + server, printKey = "catalog_print:" + server;
                String print = null;
                if (!cached.isEmpty() && !manual) {
                    boolean recent = System.currentTimeMillis() - preferences.getLong(okKey, 0) < 6L * 60L * 60L * 1000L;
                    if (!recent) print = ForgeServerClient.catalogFingerprint(server, RemoteConfig.apiKey(preferences));
                    boolean unchanged = print != null && print.equals(preferences.getString(printKey, ""));
                    if (recent || unchanged) {
                        if (unchanged) preferences.edit().putLong(okKey, System.currentTimeMillis()).apply();
                        final int count = cached.size();
                        runOnUiThread(() -> {
                            setCatalogLoading(false);
                            setStatus("Library is up to date · " + count + " releases loaded");
                            renderEntries();
                        });
                        return;
                    }
                }
                if ((cached.isEmpty() || manual) && QuestKeepAwake.enabled(this)) {
                    QuestKeepAwake.begin(this);
                    keptAwake = true;
                    if (cached.isEmpty()) runOnUiThread(() -> L.toast(this,
                            "Loading this server's library for the first time. The headset stays awake until it finishes.", Toast.LENGTH_LONG));
                }
                if (print == null) print = ForgeServerClient.catalogFingerprint(server, RemoteConfig.apiKey(preferences));
                final String loadedPrint = print;
                File libraryCache = new File(getCacheDir(), "library-cache");
                List<CatalogEntry> loaded = ForgeServerClient.fetchCatalog(
                        configuredBaseUri(), RemoteConfig.apiKey(preferences),
                        configuredArchivePassword(), libraryCache, parsed -> runOnUiThread(() -> {
                            entries.clear();
                            entries.addAll(parsed);
                            installedVersions.clear();
                            calculatePopularityRanks();
                            if (catalogLoading) updateCatalogStatus("Catalogue list received · unpacking its artwork and descriptions…");
                            renderEntries();
                        }),
                        (downloaded, total) -> runOnUiThread(() -> updateCatalogProgress(
                                "Downloading catalogue archive", downloaded, total)),
                        (unpacked, total) -> runOnUiThread(() -> updateCatalogProgress(
                                "Unpacking catalogue metadata", unpacked, total)),
                        stage -> runOnUiThread(() -> updateCatalogStage(stage)));
                preferences.edit().putLong(okKey, System.currentTimeMillis())
                        .putString(printKey, loadedPrint == null ? "" : loadedPrint).apply();
                RemoteConfig.recordLoad(getApplicationContext(), configuredBaseUri(), configuredArchivePassword(), loaded.size());
                Extras.note(this, "library", "ok");
                runOnUiThread(() -> {
                    setCatalogLoading(false);
                    entries.clear();
                    entries.addAll(loaded);
                    installedVersions.clear();
                    calculatePopularityRanks();
                    setStatus("Connected · " + entries.size() + " releases loaded");
                    renderEntries();
                    if (refreshRequestedWhileLoading) { refreshRequestedWhileLoading = false; connectToCatalog(); }
                });
            } catch (Exception ex) {
                Extras.note(this, "library", "failed");
                runOnUiThread(() -> {
                    setCatalogLoading(false);
                    setStatus("Could not load the server library: " + CatalogClient.safeError(ex));
                    if (refreshRequestedWhileLoading) { refreshRequestedWhileLoading = false; connectToCatalog(); }
                });
            } finally {
                try {
                    if (listLock != null && listLock.isHeld()) listLock.release();
                    // Downloads keep their own signal alive; only switch it off when none are running.
                    if (keptAwake && !TransferKeepAliveService.hasSavedWork(this)) QuestKeepAwake.end(this);
                } catch (RuntimeException ignored) { }
            }
        });
    }

    private void setCatalogLoading(boolean loading) {
        catalogLoading = loading;
        clearCatalogWaitMessages();
        if (refreshButton != null) refreshButton.setVisibility(loading ? View.GONE : View.VISIBLE);
        if (refreshSpinner != null) refreshSpinner.setVisibility(loading ? View.VISIBLE : View.GONE);
        if (libraryLoadBar != null) libraryLoadBar.setVisibility(loading ? View.VISIBLE : View.GONE);
        if (!loading) return;
        catalogLoadStartedAt = System.currentTimeMillis();
        catalogLongWait = false;
        catalogHasUsableCache = false;
        catalogStage = "Checking for a saved catalogue…";
        if (libraryLoadBar != null) {
            libraryLoadBar.setMax(1000);
            libraryLoadBar.setProgress(0);
            libraryLoadBar.setIndeterminate(true);
        }
    }

    private void clearCatalogWaitMessages() {
        if (stillLoadingMessage != null) loadingHandler.removeCallbacks(stillLoadingMessage);
        if (longLoadingMessage != null) loadingHandler.removeCallbacks(longLoadingMessage);
        if (veryLongLoadingMessage != null) loadingHandler.removeCallbacks(veryLongLoadingMessage);
    }

    private void scheduleCatalogWaitMessages() {
        clearCatalogWaitMessages();
        if (!catalogLoading || catalogHasUsableCache) return;
        long elapsed = System.currentTimeMillis() - catalogLoadStartedAt;
        stillLoadingMessage = () -> {
            if (catalogLoading && !catalogHasUsableCache) updateCatalogStatus(catalogStage);
        };
        veryLongLoadingMessage = () -> {
            if (catalogLoading && !catalogHasUsableCache) {
                catalogLongWait = true;
                updateCatalogStatus(catalogStage);
            }
        };
        loadingHandler.postDelayed(stillLoadingMessage, Math.max(0L, 15_000L - elapsed));
        loadingHandler.postDelayed(veryLongLoadingMessage, Math.max(0L, 60_000L - elapsed));
    }

    private void updateCatalogStage(String stage) {
        catalogStage = stage == null || stage.isEmpty() ? "Loading catalogue…" : stage;
        if (libraryLoadBar != null) libraryLoadBar.setIndeterminate(true);
        updateCatalogStatus(catalogStage);
    }

    private void updateCatalogProgress(String phase, long done, long total) {
        catalogStage = phase;
        if (libraryLoadBar != null) {
            if (total > 0) {
                libraryLoadBar.setIndeterminate(false);
                libraryLoadBar.setMax(1000);
                libraryLoadBar.setProgress((int) Math.max(0, Math.min(1000, done * 1000d / total)));
            } else libraryLoadBar.setIndeterminate(true);
        }
        String progress = total > 0 ? " · " + formatProgressBytes(done) + " / " + formatProgressBytes(total)
                + " (" + Math.min(100, (int) (done * 100d / total)) + "%)" : "";
        // One estimate for the whole refresh: what is left of this step, plus the unpacking
        // still to come (how long that took last time) while the download is running.
        long now = System.currentTimeMillis();
        boolean downloading = phase.toLowerCase(Locale.ROOT).contains("download");
        if (!phase.equals(catalogEtaPhase)) {
            if (catalogEtaPhase != null && !downloading && now - catalogEtaStart > 2000 && catalogEtaWasDownload)
                preferences.edit().putLong("eta_catalog_download_ms", now - catalogEtaStart).apply();
            catalogEtaPhase = phase;
            catalogEtaStart = now;
            catalogEtaWasDownload = downloading;
        }
        String eta = "";
        long elapsed = now - catalogEtaStart;
        if (total > 0 && done > 0 && elapsed > 3000) {
            long remaining = -1;
            long lastUnpack = preferences.getLong("eta_catalog_unpack_ms", 0);
            // The library archive is one solid block: the start of unpacking moves very little
            // while skipped files are worked through, so a straight-line guess from the first
            // few seconds came out at hundreds of hours. Guess from the rate only once a real
            // share is done; before that, use how long it took last time, or show nothing.
            boolean enoughSeen = done * 20 >= total && elapsed > 5000;
            if (downloading || enoughSeen) remaining = (long) (elapsed * ((total - done) / (double) done));
            else if (lastUnpack > 0) remaining = Math.max(0, lastUnpack - elapsed);
            if (downloading && remaining >= 0) remaining += lastUnpack;
            if (!downloading && done >= total) preferences.edit().putLong("eta_catalog_unpack_ms", elapsed).apply();
            if (remaining >= 0 && remaining < 6 * 3600_000L) eta = " · " + timeLeft(remaining);
        }
        updateCatalogStatus(phase + progress + eta);
    }

    private String catalogEtaPhase;
    private long catalogEtaStart;
    private boolean catalogEtaWasDownload;

    /** "about 3 min left", in the app's language. */
    private String timeLeft(long millis) {
        if (millis < 8000) return L.t("almost done").toString();
        long seconds = millis / 1000;
        String amount = seconds < 90 ? seconds / 5 * 5 + " " + L.t("s") : seconds < 5400 ? Math.round(seconds / 60.0) + " " + L.t("min")
                : seconds / 3600 + " " + L.t("h") + " " + (seconds % 3600) / 60 + " " + L.t("min");
        return L.t("about") + " " + amount + " " + L.t("left");
    }

    /**
     * One estimate for a queued item across all three steps: what is left of the step it is
     * on, plus the steps still to come. Unpacking and installing are estimated from how long
     * they took, relative to the download, on this headset before.
     */
    private String etaFor(Job job) {
        long now = System.currentTimeMillis();
        String stage = job.stage == null ? "" : job.stage.toLowerCase(Locale.ROOT);
        String phase = job.finished ? "" : stage.contains("download") ? "download"
                : stage.contains("unpack") || stage.contains("extract") ? "unpack"
                : stage.contains("install") || stage.contains("expansion") ? "install" : "";
        if (!phase.equals(job.etaPhase)) {
            long spent = now - job.etaPhaseStart;
            if ("download".equals(job.etaPhase)) job.etaDownloadMillis = spent;
            if ("unpack".equals(job.etaPhase) && job.etaDownloadMillis > 10000 && spent > 1000)
                learnRatio("eta_ratio_unpack", spent / (float) job.etaDownloadMillis);
            if ("install".equals(job.etaPhase) && job.finished && !job.failed && job.etaDownloadMillis > 10000 && spent > 1000)
                learnRatio("eta_ratio_install", spent / (float) job.etaDownloadMillis);
            job.etaPhase = phase;
            job.etaPhaseStart = now;
            job.etaPhaseStartProgress = job.progress;
        }
        if (phase.isEmpty()) return "";
        float unpackRatio = preferences.getFloat("eta_ratio_unpack", 0.30f), installRatio = preferences.getFloat("eta_ratio_install", 0.20f);
        long elapsed = now - job.etaPhaseStart;
        int gained = job.progress - job.etaPhaseStartProgress;
        boolean measurable = !job.indeterminate && gained >= 2 && elapsed >= 4000;
        long remaining;
        if (phase.equals("download")) {
            if (!measurable) return "";
            double perPercent = elapsed / (double) gained;
            remaining = (long) ((100 - job.progress) * perPercent + 100 * perPercent * (unpackRatio + installRatio));
        } else if (phase.equals("unpack")) {
            long base = job.etaDownloadMillis;
            if (measurable) remaining = (long) ((100 - job.progress) * (elapsed / (double) gained)) + (long) (base * installRatio);
            else if (base > 0) remaining = Math.max(0, (long) (base * unpackRatio) - elapsed) + (long) (base * installRatio);
            else return "";
        } else {
            if (job.etaDownloadMillis <= 0) return "";
            remaining = Math.max(0, (long) (job.etaDownloadMillis * installRatio) - elapsed);
        }
        return timeLeft(remaining);
    }

    private void learnRatio(String key, float seen) {
        if (seen <= 0 || seen > 20) return;
        float known = preferences.getFloat(key, -1f);
        preferences.edit().putFloat(key, known < 0 ? seen : known * 0.6f + seen * 0.4f).apply();
    }

    private void updateCatalogStatus(String message) {
        if (statusView == null || !catalogLoading) return;
        String prefix = catalogHasUsableCache ? "Refreshing saved catalogue · "
                : catalogLongWait ? "This might take a while… "
                : System.currentTimeMillis() - catalogLoadStartedAt >= 15_000L ? "Still loading… " : "";
        setStatus(prefix + message);
    }

    private String formatProgressBytes(long bytes) {
        if (bytes >= 1024L * 1024L) return String.format(Locale.ROOT, "%.1f MB", bytes / (1024d * 1024d));
        if (bytes >= 1024L) return String.format(Locale.ROOT, "%.0f KB", bytes / 1024d);
        return bytes + " B";
    }

    private void calculatePopularityRanks() {
        Map<String, Double> scoreByPackage = new HashMap<>();
        for (CatalogEntry entry : entries) {
            if (entry.packageName.isEmpty()) continue;
            double score = entry.popularityScore();
            Double old = scoreByPackage.get(entry.packageName.toLowerCase(Locale.ROOT));
            if (old == null || score > old) scoreByPackage.put(entry.packageName.toLowerCase(Locale.ROOT), score);
        }
        List<Map.Entry<String, Double>> ranked = new ArrayList<>(scoreByPackage.entrySet());
        ranked.removeIf(item -> item.getValue() <= 0);
        ranked.sort((a, b) -> Double.compare(b.getValue(), a.getValue()));
        popularityRanks.clear();
        for (int i = 0; i < ranked.size(); i++) popularityRanks.put(ranked.get(i).getKey(), i + 1);
    }

    private void renderEntries() {
        if (cards == null) return;
        entranceIndex = 0;
        refreshDashboard();
        if (launcherMode) { currentGroups = new ArrayList<>(); renderLauncher(); return; }
        refreshUpdateAll();
        cards.removeAllViews();
        currentGroups = visibleGroups();
        loadedCount = 0;
        appendingPage = false;
        if (currentGroups.isEmpty()) {
            String emptyMessage = entries.isEmpty()
                    ? (catalogLoading ? "Loading the library…" : "Refresh the library to load releases.")
                    : "No releases match these filters.";
            cards.addView(text(emptyMessage, 17, MUTED, false));
            loadMoreButton.setVisibility(View.GONE);
            return;
        }
        addFreshRow();
        appendPage();
        refreshChips();
    }

    private void appendPage() {
        if (launcherMode || appendingPage || cards == null || currentGroups.isEmpty() || loadedCount >= currentGroups.size()) return;
        appendingPage = true;
        int pageSize = gridMode ? tileColumns * 10 : 50;
        int end = Math.min(currentGroups.size(), loadedCount + pageSize);
        if (!gridMode) {
            for (int i = loadedCount; i < end; i++) { View row = createGameCard(currentGroups.get(i), false); cards.addView(row); entrance(row); }
            loadedCount = end;
        } else {
            int i = loadedCount;
            while (i < end) {
                LinearLayout line = row(Gravity.TOP | Gravity.START);
                line.setClipChildren(false);
                line.setClipToPadding(false);
                line.setPadding(dp(18), dp(8), dp(18), dp(8));
                int col = 0;
                for (; col < tileColumns && i < end; col++, i++) {
                    if (col > 0) line.addView(new View(this), new LinearLayout.LayoutParams(dp(5), 1));
                    View tile = createGameCard(currentGroups.get(i), true);
                    LinearLayout.LayoutParams tileParams = new LinearLayout.LayoutParams(0, -2, 1f);
                    tileParams.leftMargin = dp(3); tileParams.rightMargin = dp(3);
                    line.addView(tile, tileParams);
                    entrance(tile);
                }
                for (; col < tileColumns; col++) {
                    if (col > 0) line.addView(new View(this), new LinearLayout.LayoutParams(dp(5), 1));
                    View filler = new View(this);
                    filler.setVisibility(View.INVISIBLE);
                    LinearLayout.LayoutParams fillerParams = new LinearLayout.LayoutParams(0, dp(1), 1f);
                    fillerParams.leftMargin = dp(3); fillerParams.rightMargin = dp(3);
                    line.addView(filler, fillerParams);
                }
                LinearLayout.LayoutParams lp = params(-1, -2); lp.bottomMargin = dp(5); cards.addView(line, lp);
            }
            loadedCount = end;
        }
        String loadedText = String.format(Locale.ROOT, "%,d games loaded of %,d", loadedCount, currentGroups.size());
        loadMoreButton.setText(L.t(loadedCount < currentGroups.size() ? loadedText + " · Load more" : String.format(Locale.ROOT, "All %,d games loaded", currentGroups.size())));
        loadMoreButton.setEnabled(loadedCount < currentGroups.size());
        loadMoreButton.setAlpha(loadedCount < currentGroups.size() ? 1f : 0.75f);
        loadMoreButton.setVisibility(View.VISIBLE);
        appendingPage = false;
    }

    private List<GameGroup> visibleGroups() {
        String query = searchInput == null ? "" : searchInput.getText().toString().trim();
        List<CatalogEntry> selected = new ArrayList<>();
        for (CatalogEntry entry : entries) {
            if (!entry.matches(query)) continue;
            if (!showAdultContent && entry.isAdultContent()) continue;
            selected.add(entry);
        }
        int[] parents = new int[selected.size()];
        for (int i = 0; i < parents.length; i++) parents[i] = i;
        Map<String, Integer> byTitle = new HashMap<>();
        Map<String, Integer> byPackage = new HashMap<>();
        for (int i = 0; i < selected.size(); i++) {
            CatalogEntry entry = selected.get(i);
            Integer sameTitle = byTitle.putIfAbsent(normalizeGroupTitle(entry.gameName), i);
            if (sameTitle != null) unionGroups(parents, i, sameTitle);
            String packageKey = entry.packageName.trim().toLowerCase(Locale.ROOT);
            if (!packageKey.isEmpty()) {
                Integer samePackage = byPackage.putIfAbsent(packageKey, i);
                if (samePackage != null) unionGroups(parents, i, samePackage);
            }
        }
        Map<Integer, GameGroup> grouped = new LinkedHashMap<>();
        for (int i = 0; i < selected.size(); i++) {
            int rootIndex = findGroupRoot(parents, i);
            CatalogEntry entry = selected.get(i);
            GameGroup group = grouped.get(rootIndex);
            if (group == null) { group = new GameGroup(entry.gameName); grouped.put(rootIndex, group); }
            group.releases.add(entry);
        }
        List<GameGroup> list = new ArrayList<>(grouped.values());
        list.removeIf(group -> {
            if (activeFilter.equals("Updates") && !groupState(group).equals("Update available")) return true;
            if (activeFilter.equals("Installed") && !isInstalledState(groupState(group))) return true;
            if (activeFilter.equals("Favorites") && !isFavorite(group.name)) return true;
            if (activeFilter.equals("New") && !isNewSinceVisit(group)) return true;
            return false;
        });
        Comparator<GameGroup> comparator;
        if (activeSort.equals("Updated")) {
            comparator = Comparator.comparing(this::latestDate, String.CASE_INSENSITIVE_ORDER);
        } else if (activeSort.equals("Size")) {
            comparator = Comparator.comparingDouble(this::groupSize);
        } else if (activeSort.equals("Popularity")) {
            comparator = Comparator.comparingDouble(this::groupPopularity);
        } else {
            comparator = Comparator.comparing(group -> group.name, String.CASE_INSENSITIVE_ORDER);
        }
        if (!sortAscending) comparator = comparator.reversed();
        list.sort(comparator.thenComparing(group -> group.name, String.CASE_INSENSITIVE_ORDER));
        return list;
    }

    private String normalizeGroupTitle(String value) {
        String normalized = value == null ? "" : value.trim();
        normalized = normalized.replaceAll("(?i)[\\s\\-:–—]*(?:\\((?:optional\\s+)?(?:patch(?:es)?|hotfix|(?:[a-z][a-z -]*\\s+)?language(?:\\s+pack)?|translation(?:\\s+pack)?|optional\\s+content|dlc)[^)]*\\)|\\[(?:optional\\s+)?(?:patch(?:es)?|hotfix|(?:[a-z][a-z -]*\\s+)?language(?:\\s+pack)?|translation(?:\\s+pack)?|optional\\s+content|dlc)[^]]*\\]|(?:optional\\s+)?(?:patch(?:es)?|hotfix|(?:[a-z][a-z -]*\\s+)?language(?:\\s+pack)?|translation(?:\\s+pack)?|optional\\s+content|dlc)\\b.*)$", "");
        normalized = normalized.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
        return normalized.isEmpty() ? (value == null ? "" : value.trim().toLowerCase(Locale.ROOT)) : normalized;
    }

    private int findGroupRoot(int[] parents, int index) {
        if (parents[index] != index) parents[index] = findGroupRoot(parents, parents[index]);
        return parents[index];
    }

    private void unionGroups(int[] parents, int left, int right) {
        int leftRoot = findGroupRoot(parents, left);
        int rightRoot = findGroupRoot(parents, right);
        if (leftRoot != rightRoot) parents[rightRoot] = leftRoot;
    }

    private View createGameCard(GameGroup group, boolean grid) {
        if (grid) return createGalleryTile(group);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(10), dp(2), dp(6), dp(2));
        GradientDrawable cardBackground = rounded(SURFACE, simpleUi ? 15 : 18);
        restStroke(cardBackground);
        card.setBackground(cardBackground);
        LinearLayout.LayoutParams cardParams = params(-1, -2);
        cardParams.bottomMargin = dp(2);
        card.setLayoutParams(cardParams);
        attachSurfaceHighlight(card, cardBackground);

        CatalogEntry representative = latestRelease(group);
        LinearLayout details = new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        card.addView(details, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView name = text(group.name, 13, TEXT, true);
        name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        name.setIncludeFontPadding(false);
        details.addView(name);
        String state = groupState(group);
        String subline = summaryLine(representative);
        if (group.releases.size() > 1) subline += " · " + group.releases.size() + " versions";
        int rank = groupRank(group);
        if (rank > 0) subline += " · #" + rank;
        int stars = myRating(group.name);
        if (stars > 0) subline += " · ★" + stars;
        subline += " · " + state;
        TextView meta = text(subline, 10, MUTED, false);
        meta.setSingleLine(true); meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        meta.setIncludeFontPadding(false);
        LinearLayout.LayoutParams metaParams = params(-1, -2); metaParams.topMargin = dp(1);
        details.addView(meta, metaParams);

        LinearLayout actions = row(Gravity.CENTER_VERTICAL);
        Button favorite = button(isFavorite(group.name) ? "★" : "☆", SURFACE_ALT);
        favorite.setTextSize(14);
        compactGlyph(favorite);
        favorite.setOnClickListener(v -> toggleFavorite(group.name));
        actions.addView(favorite, params(dp(32), dp(28)));
        Button primary = button(group.releases.size() > 1 ? group.releases.size() + " versions" : actionLabel(representative),
                SURFACE_ALT);
        primary.setTextColor(Color.WHITE);
        paintState(primary, group.releases.size() > 1 ? state : releaseState(representative), simpleUi ? 12 : 15);
        primary.setOnClickListener(v -> {
            if (group.releases.size() > 1) openReleaseChooser(group);
            else onReleaseAction(representative);
        });
        primary.setTextSize(12);
        LinearLayout.LayoutParams primaryParams = params(dp(92), dp(28));
        primaryParams.leftMargin = dp(5);
        actions.addView(primary, primaryParams);
        Button more = button("⋮", SURFACE_ALT);
        more.setTextSize(16);
        compactGlyph(more);
        compactGlyph(primary);
        more.setOnClickListener(v -> showReleaseMenu(v, representative));
        LinearLayout.LayoutParams moreParams = params(dp(30), dp(28));
        moreParams.leftMargin = dp(4);
        actions.addView(more, moreParams);
        card.addView(actions, params(-2, -2));
        // The row itself opens the game page; the button above stays the one-click action.
        card.setOnClickListener(v -> showDetails(representative, group));
        return card;
    }

    private View createGalleryTile(GameGroup group) {
        CatalogEntry release = latestRelease(group);
        FrameLayout tile = new FrameLayout(this);
        tile.setClipChildren(false);
        tile.setClipToPadding(false);
        tile.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        GradientDrawable tileBackground = rounded(SURFACE_ALT, simpleUi ? 6 : 16);
        restStroke(tileBackground);
        if (!simpleUi) tile.setClipToOutline(true);
        tile.setBackground(tileBackground);
        int widthPx = getResources().getDisplayMetrics().widthPixels - dp(100);
        int tileWidth = Math.max(dp(55), widthPx / tileColumns);
        int tileHeight = Math.max(dp(60), Math.round(tileWidth * 0.68f));
        View art = createArtwork(release, tileHeight);
        tile.addView(art, new FrameLayout.LayoutParams(-1, tileHeight));
        String titleText = group.releases.size() > 1 ? group.name + " · " + group.releases.size() + " versions" : group.name;
        TextView title = text(titleText, Math.max(8, Math.min(14, 22 / tileColumns + 7)), TEXT, true);
        title.setSingleLine(true); title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        if (simpleUi) { title.setBackgroundColor(0x99000000); title.setPadding(dp(3), dp(2), dp(3), dp(2)); }
        else {
            title.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xF0000000, 0x00000000}));
            title.setPadding(dp(8), dp(14), dp(8), dp(5));
        }
        FrameLayout.LayoutParams titleLp = new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM);
        tile.addView(title, titleLp);
        TextView meta = text(formatSize(release.sizeInMb()) + "\n" + release.updatedAt, 8, TEXT, true);
        meta.setGravity(Gravity.RIGHT); meta.setBackgroundColor(0xAA000000); meta.setPadding(dp(3), dp(2), dp(3), dp(2));
        meta.setMaxLines(2);
        meta.setMaxWidth(Math.max(dp(54), tileWidth / 2));
        meta.setEllipsize(android.text.TextUtils.TruncateAt.END);
        FrameLayout.LayoutParams metaLp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.RIGHT);
        tile.addView(meta, metaLp);
        String fullState = groupState(group);
        String icon = "●";
        // A single release is coloured by its own state so the dot always matches the button.
        String codedState = group.releases.size() > 1 ? fullState : releaseState(release);
        String highlightedState = "Installed newer".equals(codedState) ? "Newer version installed" : codedState;
        int dotColor = stateColor(codedState);
        TextView state = text(icon, 12, dotColor, true);
        state.setSingleLine(true); state.setMaxLines(1); state.setMaxWidth(Math.max(dp(35), tileWidth / 2));
        state.setEllipsize(android.text.TextUtils.TruncateAt.END);
        state.setGravity(Gravity.CENTER);
        state.setContentDescription(highlightedState);
        state.setPadding(dp(4), dp(1), dp(4), dp(1)); state.setBackgroundColor(0x99000000);
        tile.addView(state, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.LEFT));
        // The tile opens the game page; the round corner button is the one-click action.
        String quickLabel = actionLabel(release);
        TextView quick = text("Launch".equals(quickLabel) ? "▶" : "↓", 1, Color.WHITE, true);
        int quickSize = Math.max(dp(20), Math.min(dp(40), tileWidth / 4));
        quick.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, quickSize * 0.5f);
        quick.setGravity(Gravity.CENTER);
        quick.setIncludeFontPadding(false);
        GradientDrawable quickBackground = new GradientDrawable();
        quickBackground.setShape(GradientDrawable.OVAL);
        quickBackground.setColor(dotColor);
        quickBackground.setStroke(dp(1), 0xCC000000);
        quick.setBackground(quickBackground);
        quick.setContentDescription(L.t(quickLabel));
        quick.setOnClickListener(v -> { if (group.releases.size() > 1) openReleaseChooser(group); else onReleaseAction(release); });
        FrameLayout.LayoutParams quickLp = new FrameLayout.LayoutParams(quickSize, quickSize, Gravity.BOTTOM | Gravity.RIGHT);
        quickLp.rightMargin = dp(4); quickLp.bottomMargin = dp(4);
        tile.addView(quick, quickLp);
        title.setPadding(title.getPaddingLeft(), title.getPaddingTop(), quickSize + dp(8), title.getPaddingBottom());
        tile.setOnClickListener(v -> showDetails(release, group));
        tile.setOnLongClickListener(v -> { showReleaseMenu(v, release); return true; });
        attachTileHighlight(tile, tileBackground, state, icon, highlightedState);
        return tile;
    }

    private View createArtwork(CatalogEntry entry, int unused) {
        FrameLayout holder = new FrameLayout(this);
        holder.setBackground(rounded(SURFACE_ALT, 12));
        TextView fallback = text(entry.gameName.isEmpty() ? "?" : entry.gameName.substring(0, 1).toUpperCase(Locale.ROOT),
                46, ACCENT, true);
        fallback.setGravity(Gravity.CENTER);
        holder.addView(fallback, new FrameLayout.LayoutParams(-1, -1));
        ImageView image = new ImageView(this);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        holder.addView(image, new FrameLayout.LayoutParams(-1, -1));
        File source = thumbnailFile(entry.packageName);
        if (source != null) {
            String key = source.getAbsolutePath() + ":" + source.length() + ":" + source.lastModified();
            Bitmap cached = imageCache.get(key);
            if (cached != null) {
                image.setImageBitmap(cached);
                fallback.setVisibility(View.GONE);
            } else {
                image.setImageDrawable(null);
                image.setTag(key);
                if (imagesLoading.add(key)) artwork.execute(() -> {
                    Bitmap bitmap = decodeThumbnail(source);
                    if (bitmap != null) imageCache.put(key, bitmap);
                    imagesLoading.remove(key);
                    image.post(() -> {
                        if (bitmap != null && key.equals(image.getTag())) {
                            image.setImageBitmap(bitmap);
                            fallback.setVisibility(View.GONE);
                        }
                    });
                });
            }
        }
        return holder;
    }

    private Bitmap decodeThumbnail(File file) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        int sample = 1;
        while (bounds.outWidth / sample > 512 || bounds.outHeight / sample > 512) sample *= 2;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = Math.max(1, sample);
        try { return BitmapFactory.decodeFile(file.getAbsolutePath(), options); }
        catch (RuntimeException ignored) { return null; }
    }

    private File thumbnailFile(String packageName) {
        if (packageName == null || !packageName.matches("[A-Za-z0-9._-]{1,180}")) return null;
        File dir = new File(getCacheDir(), "library-cache/thumbnails");
        File jpg = new File(dir, packageName + ".jpg");
        if (jpg.isFile()) return jpg;
        File png = new File(dir, packageName + ".png");
        return png.isFile() ? png : null;
    }

    private void openReleaseChooser(GameGroup group) {
        List<CatalogEntry> releases = new ArrayList<>(group.releases);
        releases.sort(Comparator.comparingLong(CatalogEntry::versionNumber).reversed()
                .thenComparing(entry -> entry.updatedAt, String.CASE_INSENSITIVE_ORDER.reversed()));
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(18), dp(10), dp(18), dp(10));
        TextView heading = text("Choose a version · " + releases.size() + " available", 19, TEXT, true);
        list.addView(heading);
        for (CatalogEntry entry : releases) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(12), dp(10), dp(8), dp(10));
            row.setBackground(rounded(SURFACE_ALT, 10));
            LinearLayout.LayoutParams rowParams = params(-1, -2);
            rowParams.topMargin = dp(8);
            list.addView(row, rowParams);
            LinearLayout copy = new LinearLayout(this);
            copy.setOrientation(LinearLayout.VERTICAL);
            copy.addView(text(entry.releaseName, 15, TEXT, true));
            copy.addView(text(summaryLine(entry) + " · " + releaseState(entry), 13, MUTED, false));
            row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1f));
            Button choose = button(actionLabel(entry), SURFACE_ALT);
            choose.setTextColor(Color.WHITE);
            paintState(choose, releaseState(entry), simpleUi ? 12 : 15);
            choose.setOnClickListener(v -> onReleaseAction(entry));
            row.addView(choose, params(dp(112), dp(44)));
            Button more = button("⋮", SURFACE);
            more.setOnClickListener(v -> showReleaseMenu(v, entry));
            row.addView(more, params(dp(44), dp(44)));
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        new Dlg().setView(scroll).setPositiveButton("Close", null).show();
    }

    private void onReleaseAction(CatalogEntry entry) {
        String state = releaseState(entry);
        if ("Installed".equals(state) || "Installed newer".equals(state)) {
            confirmLaunch(entry);
            return;
        }
        if (pendingRelease != null && pendingEntry == entry) {
            if (!Environment.isExternalStorageManager()) { requestObbAccess(); return; }
            Job job = pendingJob;
            continueObbInstall(job);
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !getPackageManager().canRequestPackageInstalls()) {
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
            setStatus("Allow this app to install packages, return here, then choose the release again.");
            return;
        }
        showDownloadPrompt(entry);
    }

    private void confirmLaunch(CatalogEntry entry) {
        new Dlg().setTitle("Launch app?")
                .setMessage("Open " + entry.gameName + " now?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Launch", (dialog, which) -> {
                    Intent launch = getPackageManager().getLaunchIntentForPackage(entry.packageName);
                    if (launch == null) {
                        L.toast(this, "This installed app has no launch screen.", Toast.LENGTH_LONG);
                        return;
                    }
                    try { startActivity(launch); }
                    catch (ActivityNotFoundException | SecurityException ex) {
                        L.toast(this, "Android could not launch this app.", Toast.LENGTH_LONG);
                    }
                }).show();
    }

    // ---- Update all -------------------------------------------------------------------

    private Button updateAllButton;

    /** The newest release of every installed game that has an update and is not already queued. */
    private List<CatalogEntry> updatableReleases() {
        Map<String, CatalogEntry> latest = new LinkedHashMap<>();
        for (CatalogEntry entry : entries) {
            if (!showAdultContent && entry.isAdultContent()) continue;
            String key = entry.packageName.trim().toLowerCase(Locale.ROOT);
            if (key.isEmpty() || installedVersion(entry.packageName) < 0) continue;
            CatalogEntry best = latest.get(key);
            if (best == null || entry.versionNumber() > best.versionNumber()) latest.put(key, entry);
        }
        Set<String> queued = new HashSet<>();
        for (Job job : jobs) if (!job.finished && job.entry != null) queued.add(job.entry.releaseName);
        List<CatalogEntry> list = new ArrayList<>();
        for (CatalogEntry entry : latest.values())
            if ("Update available".equals(releaseState(entry)) && !queued.contains(entry.releaseName)) list.add(entry);
        return list;
    }

    private void refreshUpdateAll() {
        if (updateAllButton == null) return;
        int count = launcherMode || !"Updates".equals(activeFilter) ? 0 : updatableReleases().size();
        updateAllButton.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
        updateAllButton.setText(L.t("Update all (" + count + ")"));
    }

    private void updateAll() {
        List<CatalogEntry> updates = updatableReleases();
        if (updates.isEmpty()) { refreshUpdateAll(); return; }
        if (!canInstallPackages()) {
            requestInstallPermission();
            setStatus("Allow this app to install packages, return here, then choose the release again.");
            return;
        }
        int room = Math.max(0, 20 - pendingJobs.size());
        List<CatalogEntry> chosen = updates.size() > room ? updates.subList(0, room) : updates;
        if (chosen.isEmpty()) { L.toast(this, "The queue is full. Finish some installs first.", Toast.LENGTH_SHORT); return; }
        new Dlg().setTitle("Update all games?")
                .setMessage("This will download and install updates for " + chosen.size() + " games.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Update all", (dialog, which) -> {
                    for (CatalogEntry entry : new ArrayList<>(chosen)) startDownload(entry);
                    refreshUpdateAll();
                }).show();
    }

    /** Downloads start straight away; the old "before you download" notice is gone. */
    private void showDownloadPrompt(CatalogEntry entry) {
        startDownload(entry);
    }

    private void startDownload(CatalogEntry entry) {
        if (pendingJobs.size() >= 20) {
            L.toast(this, "The queue is full. Finish some installs first.", Toast.LENGTH_SHORT);
            return;
        }
        askFileAccessBeforeDownload();
        Job job = new Job(entry);
        jobs.add(0, job);
        if (activeJob != null || !pendingJobs.isEmpty() || !readyJobs.isEmpty() || hasPausedDownloads()) batchMode = true;
        if (activeJob != null && !activeJob.finished) {
            job.stage = "Queued · waiting to download";
            job.indeterminate = false;
            pendingJobs.add(job);
            pruneJobs();
            saveQueueState();
            renderQueue();
            return;
        }
        if (batchMode) {
            job.stage = "Queued · waiting to download";
            job.indeterminate = false;
            pendingJobs.add(job);
            saveQueueState();
            startNextQueued();
            renderQueue();
            return;
        }
        activeJob = job;
        pruneJobs();
        saveQueueState();
        executeDownload(job);
    }

    private boolean fileAccessAskedThisLaunch;

    /**
     * Many games bring data that must go into Android/obb, which needs All files access.
     * Asked as the download starts (once per launch), so it is sorted before the install,
     * not discovered after it. The download carries on either way.
     */
    private void askFileAccessBeforeDownload() {
        if (fileAccessAskedThisLaunch || Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()) return;
        fileAccessAskedThisLaunch = true;
        new Dlg().setTitle("Allow All files access?")
                .setMessage("Many games come with data that has to be put in the Android/obb folder, and Aether Forge needs All files access to do that. Without it those games will not work. The download carries on either way.")
                .setNegativeButton("Not now", null)
                .setPositiveButton("Allow", (d, w) -> openPermissionScreen(this::requestObbAccess)).show();
    }

    private void startNextQueued() {
        if (activeJob != null && !activeJob.finished) return;
        activeJob = null;
        // An Aether Forge update the owner asked to install goes before the next download.
        if (installWaitingUpdate()) return;
        if (pendingJobs.isEmpty()) {
            if (batchInstallSequence && !readyJobs.isEmpty()) startNextReadyInstall();
            else if (!batchInstallSequence && readyJobs.isEmpty()) updateBatchModeIfEmpty();
            saveQueueState();
            renderQueue(); return;
        }
        Job next = pendingJobs.remove(0);
        activeJob = next;
        saveQueueState();
        executeDownload(next);
    }

    private void retryFailedJob(Job job) {
        if (job == null || !job.failed || pendingJobs.size() >= 20) return;
        job.failed = false;
        job.finished = false;
        job.cancelRequested = false;
        job.pauseRequested = false;
        job.paused = false;
        job.downloadReady = false;
        job.awaitingConfirmation = false;
        job.awaitingObbPermission = false;
        job.awaitingInstallPermission = false;
        job.individuallyInstallRequested = false;
        job.releaseFiles = null;
        job.sessionId = -1;
        job.cancellation = new ForgeServerClient.CancellationToken();
        // A new attempt: lets this screen's "download" replace the saved "failed" row.
        job.epoch++;
        job.progress = 0;
        job.indeterminate = true;
        job.stage = "Queued · retrying";
        if (activeJob != null || !pendingJobs.isEmpty() || !readyJobs.isEmpty()) batchMode = true;
        pendingJobs.add(job);
        saveQueueState();
        startNextQueued();
        renderQueue();
    }

    /** Drops a failed row for good and deletes whatever it left in private staging. */
    private void removeFailedJob(Job job) {
        if (job == null || !job.failed) return;
        jobs.remove(job);
        pendingJobs.remove(job);
        readyJobs.remove(job);
        job.failed = false;
        job.finished = true;
        job.cancelRequested = true;
        if (!job.manualApk) ForgeServerClient.cleanupReleaseForEntry(new File(getFilesDir(), "downloads"), job.entry);
        else if (job.releaseFiles != null) cleanupReleaseStaging(job, job.releaseFiles);
        updateBatchModeIfEmpty();
        saveQueueState();
        renderQueue();
    }

    private void updateBatchModeIfEmpty() {
        if (pendingJobs.isEmpty() && readyJobs.isEmpty() && !hasPausedDownloads()) batchMode = false;
        if (activeJob == null && pendingJobs.isEmpty() && readyJobs.isEmpty()) batchInstallSequence = false;
    }

    private void startNextReadyInstall() {
        if (activeJob != null || !pendingJobs.isEmpty()) return;
        while (!readyJobs.isEmpty() && (readyJobs.get(0).finished || readyJobs.get(0).cancelRequested)) readyJobs.remove(0);
        if (readyJobs.isEmpty()) {
            batchInstallSequence = false;
            batchMode = false;
            renderQueue();
            return;
        }
        Job next = readyJobs.remove(0);
        startReadyInstallJob(next, true);
    }

    private void startSingleReadyInstall(Job job) {
        if (job == null || job.finished || !readyJobs.contains(job)) return;
        if (activeJob != null || !pendingJobs.isEmpty() || batchInstallSequence) {
            L.toast(this, "Wait for the current queue activity to finish, then install this item.", Toast.LENGTH_LONG);
            return;
        }
        readyJobs.remove(job);
        individuallyRequestedInstall = job;
        startReadyInstallJob(job, false);
    }

    private void startReadyInstallJob(Job next, boolean batchSequence) {
        if (next.releaseFiles == null) {
            next.failed = true; next.finished = true;
            if (!batchSequence) individuallyRequestedInstall = null;
            saveQueueState();
            if (batchSequence) startNextReadyInstall(); else renderQueue();
            return;
        }
        if (!canInstallPackages()) {
            readyJobs.add(0, next);
            next.awaitingInstallPermission = true;
            next.stage = "Waiting for Android install permission…";
            if (!batchSequence) individuallyRequestedInstall = next;
            batchInstallSequence = false;
            activeJob = null; saveQueueState(); requestInstallPermission(); renderQueue(); return;
        }
        next.awaitingInstallPermission = false;
        if (next.releaseFiles.hasData() && !Environment.isExternalStorageManager()) {
            readyJobs.add(0, next);
            next.awaitingObbPermission = true;
            next.stage = "Waiting for OBB file access…";
            if (!batchSequence) individuallyRequestedInstall = next;
            batchInstallSequence = false;
            activeJob = null; saveQueueState(); requestObbAccess();
            renderQueue();
            return;
        }
        next.awaitingObbPermission = false;
        next.awaitingInstallPermission = false;
        next.downloadReady = false;
        next.individuallyInstallRequested = !batchSequence;
        if (!batchSequence) individuallyRequestedInstall = null;
        activeJob = next;
        saveQueueState();
        submitInstall(next.entry, next.releaseFiles, next);
    }

    private void continueObbInstall(Job job) {
        if (job == null || job.finished) return;
        if (!Environment.isExternalStorageManager()) { requestObbAccess(); return; }
        if (activeJob != null && activeJob != job) return;
        ForgeServerClient.ReleaseFiles release = job.releaseFiles;
        if (release == null && pendingJob == job) release = pendingRelease;
        if (release == null) return;
        readyJobs.remove(job);
        if (pendingJob == job) { pendingJob = null; pendingEntry = null; pendingRelease = null; }
        job.awaitingObbPermission = false;
        job.downloadReady = false;
        activeJob = job;
        if (!readyJobs.isEmpty() && !job.individuallyInstallRequested) batchInstallSequence = true;
        if (job.individuallyInstallRequested) individuallyRequestedInstall = null;
        submitInstall(job.entry, release, job);
    }

    private void resumeJob(Job job) {
        if (!job.paused || job.finished) return;
        job.cancelRequested = false;
        job.pauseRequested = false;
        job.paused = false;
        // A new attempt: lets this screen's "download" replace the saved "paused" row.
        job.epoch++;
        job.indeterminate = true;
        job.stage = "Resuming download…";
        if (activeJob != null) {
            batchMode = true;
            if (!pendingJobs.contains(job)) pendingJobs.add(0, job);
            saveQueueState();
            renderQueue();
        } else {
            activeJob = job;
            saveQueueState();
            executeDownload(job);
        }
    }

    private void pauseJob(Job job) {
        if (job != activeJob || job.finished || job.downloadReady || job.awaitingConfirmation
                || job.stage.startsWith("Copying")) return;
        if (!job.transferring || job.pauseRequested) return;
        job.pauseRequested = true;
        job.stage = "Pausing download…";
        if (TransferKeepAliveService.requestPause(getApplicationContext(), job.id)) {
            // The service is working on it and will report "paused" in a moment.
            renderQueue();
        } else {
            // The service had not started this job yet; its saved row is already paused.
            applyPaused(job);
        }
    }

    /** True while the job is with the transfer service (queued there, downloading or unpacking). */
    private boolean isPausableDownload(Job job) {
        return job == activeJob && job.transferring && !job.finished && !job.awaitingConfirmation;
    }

    private boolean hasPausedDownloads() {
        for (Job job : jobs) if (job.paused && !job.finished) return true;
        return false;
    }

    private void movePendingJob(Job job, int delta) {
        int index = pendingJobs.indexOf(job);
        int target = index + delta;
        if (index < 0 || target < 0 || target >= pendingJobs.size()) return;
        Collections.swap(pendingJobs, index, target);
        saveQueueState();
        renderQueue();
    }

    private void pruneJobs() {
        while (jobs.size() > 27) {
            Job oldest = jobs.get(jobs.size() - 1);
            if (oldest == activeJob || pendingJobs.contains(oldest) || !oldest.finished) return;
            jobs.remove(jobs.size() - 1);
        }
    }

    private void executeDownload(Job job) {
        job.cancellation = new ForgeServerClient.CancellationToken();
        job.pauseRequested = false;
        job.paused = false;
        job.transferring = true;
        setJobStage(job, "Starting download…", true);
        setControlsBusy(true);
        saveQueueState();
        TransferKeepAliveService.start(getApplicationContext());
    }

    private void submitInstall(CatalogEntry entry, ForgeServerClient.ReleaseFiles release, Job job) {
        setJobStage(job, "Preparing Android installation…", true);
        setControlsBusy(true);
        if (!job.installWakeLockLease) job.installWakeLockLease = acquireDownloadWakeLock();
        ExecutorService installerExecutor = job.manualApk ? apkImports : transferNetwork;
        installerExecutor.execute(() -> {
            File downloadsRoot = new File(getFilesDir(), "downloads");
            try {
                // Updating a game that is already installed: keep a copy of its saves first.
                if (!job.manualApk && installedVersion(entry.packageName) >= 0) autoBackupBlocking(entry.packageName);
                // Game data first, while the app is kept alive: a big copy after the install could be
                // cut off by Android, leaving the game with half its data. Works without advanced mode.
                ForgeServerClient.ReleaseFiles toInstall = release;
                if (release.hasData() && Environment.isExternalStorageManager()) {
                    runOnUiThread(() -> { job.stage = "Copying game data…"; job.indeterminate = true; renderQueue(); });
                    try {
                        PackageInstallReceiver.copyGameData(getApplicationContext(), entry.packageName, release, job.id);
                        toInstall = new ForgeServerClient.ReleaseFiles(release.apks, new ArrayList<>(), new ArrayList<>(), release.stagingDirectory);
                    } catch (IOException copyFailed) {
                        if (job.cancelRequested) throw copyFailed;
                        Diag.log(this, "Game data copy before install failed (" + Diag.describe(copyFailed) + "); trying again after the install.");
                    }
                }
                // With advanced mode on, install with no confirmation window; otherwise the normal way.
                final ForgeServerClient.ReleaseFiles installing = toInstall;
                final boolean silent = PackageInstallerClient.installSilently(this, installing, entry.packageName, job.id, job.cancellation);
                if (!silent) job.sessionId = PackageInstallerClient.install(this, installing, entry.packageName, job.id, job.cancellation);
                if (!installing.hasData()) cleanupReleaseStaging(job, release);
                runOnUiThread(() -> {
                    if (job.finished || silent) return;
                    job.stage = AdbClient.broken(getApplicationContext())
                            ? "Waiting for you to confirm the install (advanced mode needs fixing)."
                            : "Waiting for Android install confirmation…";
                    job.indeterminate = true;
                    renderQueue();
                });
            } catch (Exception ex) {
                if (!job.cancellation.shouldKeepPartialFiles()) cleanupReleaseStaging(job, release);
                String error = CatalogClient.safeError(ex);
                runOnUiThread(() -> {
                    job.stage = job.cancelRequested ? "Cancelled." : "Failed: " + error;
                    job.failed = !job.cancelRequested; job.finished = true; job.indeterminate = false;
                    releaseJobWakeLock(job);
                    if (activeJob == job) activeJob = null;
                    setControlsBusy(false); renderQueue();
                    startNextQueued();
                });
            }
        });
    }

    private void requestObbAccess() {
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            Intent permission = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                    Uri.parse("package:" + getPackageName()));
            startActivity(permission);
        }
    }

    private void cleanupReleaseStaging(Job job, ForgeServerClient.ReleaseFiles release) {
        File root = job.manualApk ? new File(getFilesDir(), "manual-installs") : new File(getFilesDir(), "downloads");
        ForgeServerClient.cleanupRelease(root, release.stagingDirectory);
    }

    private void updateJobProgress(Job job, long downloaded, long total) {
        long now = System.currentTimeMillis();
        if (now - job.lastProgressUiAt < 350 && (total <= 0 || downloaded < total)) return;
        job.lastProgressUiAt = now;
        int percent = total <= 0 ? 0 : (int) Math.min(100, (downloaded * 100d) / total);
        runOnUiThread(() -> {
            job.progress = percent;
            job.stage = "Downloading release files · " + percent + "%";
            job.indeterminate = false;
            renderQueue();
        });
    }

    private void updateUnpackProgress(Job job, long unpacked, long total) {
        long now = System.currentTimeMillis();
        if (now - job.lastProgressUiAt < 250 && (total <= 0 || unpacked < total)) return;
        job.lastProgressUiAt = now;
        int percent = total <= 0 ? 0 : (int) Math.min(100, (unpacked * 100d) / total);
        runOnUiThread(() -> {
            job.progress = percent;
            job.stage = total > 0 ? "Unpacking release · " + percent + "%" : "Unpacking release…";
            job.indeterminate = total <= 0;
            renderQueue();
        });
    }

    private void setJobStage(Job job, String stage, boolean indeterminate) {
        runOnUiThread(() -> {
            if (job.finished) return;
            job.stage = stage; job.indeterminate = indeterminate;
            renderQueue();
        });
    }

    private void setControlsBusy(boolean busy) {
        renderQueue();
    }

    private void setEnabledRecursive(View view, boolean enabled) {
        if (view instanceof Button) {
            String label = ((Button) view).getText().toString();
            if (!label.equals("Installed") && !label.equals("Close")) view.setEnabled(enabled);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) setEnabledRecursive(group.getChildAt(i), enabled);
        }
    }

    // ---- Turn the headset off when the queue is done ----------------------------------------
    // Not saved anywhere: a field only, so it is unticked again after the headset restarts.

    private boolean powerOffWhenDone;
    private boolean powerOffCountingDown;
    private long powerOffWaitingSince;
    private AlertDialog powerOffDialog;

    /** Anything still to download, unpack, install, or waiting to be installed. */
    private boolean queueHasWork() {
        if (activeJob != null && !activeJob.finished) return true;
        if (!pendingJobs.isEmpty() || !readyJobs.isEmpty()) return true;
        for (Job job : jobs) if (!job.finished && !job.paused) return true;
        return TransferKeepAliveService.hasSavedWork(this);
    }

    private void rebuildScreenKeepingQueue() {
        boolean open = queueVisible;
        rebuildScreen();
        if (open && !queueVisible) toggleQueue();
    }

    /**
     * Called whenever the queue changes. Turns the headset off once nothing is left that could
     * still finish by itself:
     *  - downloads still running, or waiting for the network to come back, keep it on;
     *  - downloaded items waiting to be installed are installed first, automatically;
     *  - failed and paused items do not hold it up (they would not finish on their own);
     *  - an install waiting for someone to press Install holds it for up to 5 minutes.
     * A 60-second countdown with Cancel comes first.
     */
    private void checkPowerOff() {
        if (!powerOffWhenDone || powerOffCountingDown) return;
        if (activeJob != null && !activeJob.finished) {
            if (activeJob.awaitingConfirmation && waitedLongEnough()) { /* nobody is there to press Install */ }
            else return;
        }
        if (!pendingJobs.isEmpty() || TransferKeepAliveService.hasSavedWork(this)) return;
        if (!readyJobs.isEmpty() && activeJob == null) {
            // Downloaded and waiting: install them now rather than leave them for the morning.
            batchInstallSequence = true;
            startNextReadyInstall();
            return;
        }
        for (Job job : jobs) {
            if (job.finished || job.paused) continue;
            if (job.awaitingConfirmation && waitedLongEnough()) continue;
            return;
        }
        startPowerOffCountdown();
    }

    private boolean waitedLongEnough() {
        long now = System.currentTimeMillis();
        if (powerOffWaitingSince == 0) {
            powerOffWaitingSince = now;
            loadingHandler.postDelayed(this::checkPowerOff, 5L * 60L * 1000L + 1000L);
        }
        return now - powerOffWaitingSince >= 5L * 60L * 1000L;
    }

    private void startPowerOffCountdown() {
        powerOffCountingDown = true;
        int done = 0, failed = 0, waiting = 0;
        for (Job job : jobs) {
            if (job.finished && job.failed) failed++;
            else if (job.finished) done++;
            else waiting++;
        }
        StringBuilder summary = new StringBuilder();
        summary.append(L.t("Finished:")).append(' ').append(done);
        if (failed > 0) summary.append("   ·   ").append(L.t("Failed:")).append(' ').append(failed);
        if (waiting > 0) summary.append("   ·   ").append(L.t("Not finished:")).append(' ').append(waiting);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(22), dp(16), dp(22), dp(8));
        TextView count = text("60", 44, TEXT, true);
        count.setGravity(Gravity.CENTER);
        body.addView(count);
        TextView line = text("", 15, MUTED, false);
        line.setText(summary);
        line.setGravity(Gravity.CENTER);
        body.addView(line);
        powerOffDialog = new Dlg().setTitle("Turning the headset off").setView(body)
                .setNegativeButton("Cancel", (d, w) -> cancelPowerOff()).create();
        powerOffDialog.setCancelable(false);
        try { powerOffDialog.show(); } catch (RuntimeException ignored) { }
        final int[] left = {60};
        Runnable tick = new Runnable() {
            @Override public void run() {
                if (!powerOffCountingDown) return;
                if (queueHasWorkAgain()) { cancelPowerOff(); return; } // something new was queued meanwhile
                left[0]--;
                count.setText(String.valueOf(Math.max(0, left[0])));
                if (left[0] > 0) { loadingHandler.postDelayed(this, 1000); return; }
                powerOffNow();
            }
        };
        loadingHandler.postDelayed(tick, 1000);
    }

    private boolean queueHasWorkAgain() {
        return (activeJob != null && !activeJob.finished && !activeJob.awaitingConfirmation)
                || !pendingJobs.isEmpty() || TransferKeepAliveService.hasSavedWork(this);
    }

    private void cancelPowerOff() {
        powerOffCountingDown = false;
        powerOffWhenDone = false;
        powerOffWaitingSince = 0;
        try { if (powerOffDialog != null) powerOffDialog.dismiss(); } catch (RuntimeException ignored) { }
        rebuildScreenKeepingQueue();
    }

    private void powerOffNow() {
        try { if (powerOffDialog != null) powerOffDialog.dismiss(); } catch (RuntimeException ignored) { }
        final android.content.Context app = getApplicationContext();
        adbWork.execute(() -> {
            // Put the owner's power settings back first: they would otherwise survive the restart.
            PowerFailsafe.end(app);
            boolean sent = false;
            try {
                if (AdbClient.available(app)) {
                    Diag.log(app, "Queue done: switching the headset off.");
                    AdbClient.shell(app, "reboot -p", 10, 5);
                    sent = true;
                }
            } catch (IOException | RuntimeException ex) {
                sent = true; // the connection drops as the headset powers down
            }
            final boolean worked = sent;
            runOnUiThread(() -> {
                powerOffCountingDown = false;
                powerOffWhenDone = false;
                if (!worked) {
                    // Advanced mode is not reachable: the headset cannot be switched off, so let it sleep normally.
                    QuestKeepAwake.end(app);
                    L.toast(this, "The headset could not be switched off: advanced mode is not connected. It will sleep normally.", Toast.LENGTH_LONG);
                    rebuildScreenKeepingQueue();
                }
            });
        });
    }

    private void renderQueue() {
        if (queueBody == null) return;
        loadingHandler.post(this::checkPowerOff);
        loadingHandler.post(this::autoInstallReady);
        String label = activeJob == null ? "Queue" : "Queue · 1 active";
        if (!pendingJobs.isEmpty()) label += " · " + pendingJobs.size() + " waiting";
        int failedCount = 0;
        for (Job job : jobs) if (job.failed) failedCount++;
        if (failedCount > 0) label += " · " + failedCount + " failed";
        queueButton.setText(L.t(label));
        int readyCount = readyJobs.size();
        if (installReadyButton != null) {
            installReadyButton.setText(L.t(batchInstallSequence ? "Installing ready apps…" : "Install ready apps · " + readyCount));
            installReadyButton.setEnabled(!batchInstallSequence && activeJob == null && pendingJobs.isEmpty() && readyCount > 0);
            installReadyButton.setVisibility(readyCount > 0 ? View.VISIBLE : View.GONE);
        }
        if (!queueVisible) return;
        boolean anyFinished = false;
        for (Job job : jobs) if (job.finished && !job.failed) { anyFinished = true; break; }
        if (clearFinishedButton != null) clearFinishedButton.setVisibility(anyFinished ? View.VISIBLE : View.GONE);
        if (queueFreeView != null) queueFreeView.setText(L.t("Free on headset: " + formatBytes(getFilesDir().getUsableSpace())));
        queueBody.removeAllViews();
        if (activeJob == null && pendingJobs.isEmpty() && readyJobs.isEmpty() && jobs.isEmpty()) {
            queueBody.addView(text("Nothing is being installed right now.", 15, MUTED, false));
        } else {
            List<Job> ordered = new ArrayList<>();
            if (activeJob != null) ordered.add(activeJob);
            ordered.addAll(pendingJobs);
            ordered.addAll(readyJobs);
            for (Job job : jobs) if (!ordered.contains(job)) ordered.add(job);
            for (Job job : ordered) {
                LinearLayout item = new LinearLayout(this);
                item.setOrientation(LinearLayout.VERTICAL);
                item.setPadding(dp(14), dp(14), dp(14), dp(14));
                item.setBackground(simpleUi ? rounded(SURFACE_ALT, 12) : outlined(SURFACE_ALT, STROKE, 16));
                LinearLayout.LayoutParams itemParams = params(-1, -2);
                itemParams.bottomMargin = dp(10);
                queueBody.addView(item, itemParams);
                item.addView(text(job.manualApk ? job.entry.gameName + " · Manual APK" : job.entry.releaseName, 16, TEXT, true));
                TextView stage = text(job.stage, 14, job.failed ? Color.rgb(255, 123, 123) : MUTED, false);
                String eta = etaFor(job);
                if (!eta.isEmpty()) stage.setText(stage.getText() + "  ·  " + eta);
                LinearLayout.LayoutParams stageParams = params(-1, -2);
                stageParams.topMargin = dp(6);
                item.addView(stage, stageParams);
                ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
                bar.setMax(100); bar.setProgress(job.progress); bar.setIndeterminate(job.indeterminate);
                tintProgress(bar);
                // A finished row is only a message; a bar there would look like work in progress.
                if (job.finished) bar.setVisibility(View.GONE);
                LinearLayout.LayoutParams barParams = params(-1, dp(8));
                barParams.topMargin = dp(10);
                item.addView(bar, barParams);
                if (job.paused) {
                    Button resume = button("Resume download", ACCENT);
                    LinearLayout.LayoutParams resumeParams = params(-1, dp(42)); resumeParams.topMargin = dp(8);
                    item.addView(resume, resumeParams); resume.setOnClickListener(v -> resumeJob(job));
                } else if (job.awaitingInstallPermission) {
                    Button continueInstall = button("Allow install access", ACCENT);
                    LinearLayout.LayoutParams continueParams = params(-1, dp(42)); continueParams.topMargin = dp(8);
                    item.addView(continueInstall, continueParams); continueInstall.setOnClickListener(v -> requestInstallPermission());
                    Button cancel = button("Cancel", Color.rgb(157, 61, 68));
                    LinearLayout.LayoutParams cancelParams = params(-1, dp(42)); cancelParams.topMargin = dp(8);
                    item.addView(cancel, cancelParams); cancel.setOnClickListener(v -> cancelJob(job));
                } else if (job.awaitingObbPermission) {
                    Button continueInstall = button("Continue install", ACCENT);
                    LinearLayout.LayoutParams continueParams = params(-1, dp(42)); continueParams.topMargin = dp(8);
                    item.addView(continueInstall, continueParams); continueInstall.setOnClickListener(v -> continueObbInstall(job));
                    Button cancel = button("Cancel", Color.rgb(157, 61, 68));
                    LinearLayout.LayoutParams cancelParams = params(-1, dp(42)); cancelParams.topMargin = dp(8);
                    item.addView(cancel, cancelParams); cancel.setOnClickListener(v -> cancelJob(job));
                } else if (job.downloadReady && !job.finished) {
                    item.addView(text("Ready; downloads in the queue can continue while you decide when to install.", 13, MUTED, false));
                    LinearLayout readyActions = row(Gravity.CENTER_VERTICAL);
                    Button installOne = button("Install", GREEN);
                    Button cancelReady = button("Cancel", Color.rgb(157, 61, 68));
                    readyActions.addView(installOne, new LinearLayout.LayoutParams(0, dp(44), 1f));
                    LinearLayout.LayoutParams cancelParams = new LinearLayout.LayoutParams(0, dp(44), 1f);
                    cancelParams.leftMargin = dp(8);
                    readyActions.addView(cancelReady, cancelParams);
                    LinearLayout.LayoutParams actionsParams = params(-1, dp(44)); actionsParams.topMargin = dp(8);
                    item.addView(readyActions, actionsParams);
                    installOne.setEnabled(activeJob == null && pendingJobs.isEmpty() && !batchInstallSequence);
                    installOne.setOnClickListener(v -> startSingleReadyInstall(job));
                    cancelReady.setOnClickListener(v -> cancelJob(job));
                } else if (job.failed) {
                    LinearLayout failedActions = row(Gravity.CENTER_VERTICAL);
                    if (!job.manualApk) {
                        Button retry = button("Retry download", ACCENT);
                        failedActions.addView(retry, new LinearLayout.LayoutParams(0, dp(44), 1f));
                        retry.setOnClickListener(v -> retryFailedJob(job));
                    }
                    Button remove = button("Remove", Color.rgb(157, 61, 68));
                    LinearLayout.LayoutParams removeParams = new LinearLayout.LayoutParams(0, dp(44), 1f);
                    if (!job.manualApk) removeParams.leftMargin = dp(8);
                    failedActions.addView(remove, removeParams);
                    remove.setOnClickListener(v -> removeFailedJob(job));
                    LinearLayout.LayoutParams failedParams = params(-1, dp(44)); failedParams.topMargin = dp(8);
                    item.addView(failedActions, failedParams);
                } else if (!job.finished && !job.stage.startsWith("Cancelling")) {
                    if (job == activeJob && isPausableDownload(job)) {
                        Button pause = button("Pause", SURFACE);
                        LinearLayout.LayoutParams pauseParams = params(-1, dp(42)); pauseParams.topMargin = dp(8);
                        item.addView(pause, pauseParams); pause.setOnClickListener(v -> pauseJob(job));
                    }
                    Button cancel = button("Cancel", Color.rgb(157, 61, 68));
                    LinearLayout.LayoutParams cancelParams = params(-1, dp(42)); cancelParams.topMargin = dp(8);
                    item.addView(cancel, cancelParams);
                    cancel.setOnClickListener(v -> cancelJob(job));
                }
                if (job.finished && !job.failed) {
                    Button dismiss = button("Dismiss", SURFACE);
                    LinearLayout.LayoutParams dismissParams = params(-1, dp(40)); dismissParams.topMargin = dp(8);
                    item.addView(dismiss, dismissParams);
                    dismiss.setOnClickListener(v -> { dismissJob(job); renderQueue(); });
                }
                if (pendingJobs.contains(job)) {
                    LinearLayout order = row(Gravity.CENTER_VERTICAL);
                    Button up = button("Move up", SURFACE); Button down = button("Move down", SURFACE);
                    order.addView(up, new LinearLayout.LayoutParams(0, dp(42), 1f));
                    order.addView(down, new LinearLayout.LayoutParams(0, dp(42), 1f));
                    LinearLayout.LayoutParams orderParams = params(-1, dp(42)); orderParams.topMargin = dp(8);
                    item.addView(order, orderParams);
                    up.setEnabled(pendingJobs.indexOf(job) > 0); down.setEnabled(pendingJobs.indexOf(job) < pendingJobs.size() - 1);
                    up.setOnClickListener(v -> movePendingJob(job, -1)); down.setOnClickListener(v -> movePendingJob(job, 1));
                }
            }
        }
    }

    private void cancelJob(Job job) {
        if (job.finished) return;
        String behavior = preferences.getString("cancel_file_behavior", "ask");
        if ("keep".equals(behavior)) { performCancelJob(job, true); return; }
        if ("delete".equals(behavior)) { performCancelJob(job, false); return; }

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(8), dp(20), dp(4));
        content.addView(text("Keep the downloaded pieces so you can resume or retry this release, or delete its temporary files to free space.", 15, TEXT, false));
        // Two side-by-side options instead of the old drop-down list.
        final boolean[] keepFiles = new boolean[]{false};
        content.addView(choice(new String[]{"Delete partial files", "Keep partial files"}, 0,
                position -> keepFiles[0] = position == 1));
        boolean[] remember = new boolean[]{false};
        content.addView(toggle("Save my preference", false, checked -> remember[0] = checked));
        TextView note = text("You can change this any time in Settings.", 13, MUTED, false);
        content.addView(note);
        new Dlg().setTitle("Cancel this item?").setView(content)
                .setNegativeButton("Keep downloading", null)
                .setPositiveButton("Cancel item", (dialog, which) -> {
                    boolean keep = keepFiles[0];
                    if (remember[0]) preferences.edit()
                            .putString("cancel_file_behavior", keep ? "keep" : "delete").apply();
                    performCancelJob(job, keep);
                }).show();
    }

    private void performCancelJob(Job job, boolean keepPartialFiles) {
        if (job.finished) return;
        job.cancelRequested = true;
        saveQueueState();
        if (pendingJobs.contains(job)) {
            job.cancellation.keepPartialFiles(keepPartialFiles);
            if (TransferKeepAliveService.requestCancel(getApplicationContext(), job.id, keepPartialFiles)) {
                // The service had already begun this one; it cleans up and reports back.
                job.stage = "Cancelling…"; renderQueue(); return;
            }
            pendingJobs.remove(job);
            // A retried or resumed job can have parts on disk from its earlier attempt.
            if (!keepPartialFiles) ForgeServerClient.cleanupReleaseForEntry(new File(getFilesDir(), "downloads"), job.entry);
            job.finished = true; job.indeterminate = false; job.stage = "Cancelled before starting.";
            updateBatchModeIfEmpty(); saveQueueState(); renderQueue(); return;
        }
        if (readyJobs.remove(job) || job.paused) {
            readyJobs.remove(job);
            if (!keepPartialFiles && job.releaseFiles != null) cleanupReleaseStaging(job, job.releaseFiles);
            else if (!keepPartialFiles && job.paused)
                ForgeServerClient.cleanupReleaseForEntry(new File(getFilesDir(), "downloads"), job.entry);
            job.finished = true; job.paused = false; job.downloadReady = false;
            job.stage = "Cancelled."; job.indeterminate = false;
            updateBatchModeIfEmpty();
            renderQueue();
            return;
        }
        if (job.awaitingInstallPermission && manualPermissionJob == job) {
            manualPermissionJob = null; activeJob = null;
            if (!keepPartialFiles && job.releaseFiles != null) ForgeServerClient.cleanupRelease(
                    new File(getFilesDir(), "manual-installs"), job.releaseFiles.stagingDirectory);
            job.finished = true; job.downloadReady = false; job.stage = "Cancelled."; job.indeterminate = false;
            renderQueue(); startNextQueued(); return;
        }
        if (job == activeJob) {
            job.pauseRequested = false;
            job.cancellation.keepPartialFiles(keepPartialFiles);
            if (job.stage.startsWith("Copying")) {
                PackageInstallReceiver.cancelObbCopy(job.id, keepPartialFiles);
                job.stage = "Cancelling expansion copy…"; renderQueue(); return;
            }
            if (isPausableDownload(job)) {
                if (!TransferKeepAliveService.requestCancel(getApplicationContext(), job.id, keepPartialFiles)) {
                    // The service had not started this job yet; finish the cancel here.
                    if (!keepPartialFiles) ForgeServerClient.cleanupReleaseForEntry(new File(getFilesDir(), "downloads"), job.entry);
                    finishCancelledTransfer(job, "Cancelled.");
                    return;
                }
                job.stage = "Cancelling…"; renderQueue();
                return;
            }
            job.cancellation.cancel();
            if (job.sessionId >= 0) {
                try { getPackageManager().getPackageInstaller().abandonSession(job.sessionId); }
                catch (RuntimeException ignored) { }
            }
            if (pendingRelease != null && pendingJob == job) {
                if (!keepPartialFiles) ForgeServerClient.cleanupRelease(new File(getFilesDir(), "downloads"), pendingRelease.stagingDirectory);
                pendingRelease = null; pendingEntry = null; pendingJob = null;
                job.stage = "Cancelled."; job.finished = true; activeJob = null;
                setControlsBusy(false); renderQueue(); startNextQueued();
            } else {
                job.stage = "Cancelling…"; renderQueue();
            }
        }
    }

    private void showReleaseMenu(View anchor, CatalogEntry entry) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(L.t("Install again")).setOnMenuItemClickListener(item -> { showDownloadPrompt(entry); return true; });
        if (installedVersion(entry.packageName) >= 0) {
            menu.getMenu().add(L.t("Launch")).setOnMenuItemClickListener(item -> { confirmLaunch(entry); return true; });
            menu.getMenu().add(L.t("Uninstall")).setOnMenuItemClickListener(item -> confirmUninstall(entry));
        }
        menu.getMenu().add(L.t(isFavorite(entry.gameName) ? "Remove favorite" : "Add favorite"))
                .setOnMenuItemClickListener(item -> { toggleFavorite(entry.gameName); return true; });
        menu.getMenu().add(L.t("Description and details")).setOnMenuItemClickListener(item -> {
            showDetails(entry, null);
            return true;
        });
        menu.show();
    }

    private boolean confirmUninstall(CatalogEntry entry) {
        if (entry.packageName == null || !entry.packageName.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")) {
            L.toast(this, "This catalog entry has no valid Android package name.", Toast.LENGTH_LONG);
            return false;
        }
        uninstallApp(entry.packageName, entry.gameName, null);
        return true;
    }

    /**
     * The game page: large picture, name, version line, state and description, with the
     * same action the one-click button performs. {@code group} may be null when the page
     * is opened for one specific release.
     */
    private void showDetails(CatalogEntry entry, GameGroup group) {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(20), dp(14), dp(20), dp(12));

        // The picture, with the trailer laid over it once one is found.
        FrameLayout stage = new FrameLayout(this);
        stage.setBackground(rounded(Color.BLACK, 14));
        stage.setClipToOutline(true);
        View art = createArtwork(entry, 0);
        stage.addView(art, new FrameLayout.LayoutParams(-1, -1));
        String trailerName = group != null ? group.name : entry.gameName;
        final android.webkit.WebView trailer = attachTrailer(stage, trailerName);
        body.addView(stage, params(-1, dp(trailer != null ? 300 : 230)));

        String heading = group != null ? group.name : entry.gameName;
        TextView name = text(heading == null || heading.isEmpty() ? entry.releaseName : heading, 22, TEXT, true);
        LinearLayout.LayoutParams nameParams = params(-1, -2); nameParams.topMargin = dp(14);
        body.addView(name, nameParams);

        String state = releaseState(entry);
        TextView stateView = text("● " + L.t(state), 13, stateColor(state), true);
        LinearLayout.LayoutParams stateParams = params(-1, -2); stateParams.topMargin = dp(4);
        body.addView(stateView, stateParams);

        String facts = summaryLine(entry);
        if (group != null && group.releases.size() > 1) facts += " · " + group.releases.size() + " versions";
        TextView factsView = text(facts, 14, TEXT, false);
        LinearLayout.LayoutParams factsParams = params(-1, -2); factsParams.topMargin = dp(8);
        body.addView(factsView, factsParams);
        body.addView(text(entry.releaseName + "\n" + entry.packageName, 12, MUTED, false));

        String description = loadDescription(entry);
        TextView note = text(description.isEmpty() ? "No description is available for this release." : description,
                15, description.isEmpty() ? MUTED : TEXT, false);
        LinearLayout.LayoutParams noteParams = params(-1, -2); noteParams.topMargin = dp(14);
        body.addView(note, noteParams);
        body.addView(ratingPanel(group != null ? group.name : entry.gameName));

        ScrollView scroll = new ScrollView(this); scroll.addView(body);
        boolean several = group != null && group.releases.size() > 1;
        String action = several ? group.releases.size() + " versions" : actionLabel(entry);
        AlertDialog page = new Dlg().setView(scroll)
                .setNegativeButton("Close", null)
                .setNeutralButton(isFavorite(entry.gameName) ? "Remove favorite" : "Add favorite",
                        (dialog, which) -> toggleFavorite(entry.gameName))
                .setPositiveButton(action, (dialog, which) -> {
                    if (several) openReleaseChooser(group); else onReleaseAction(entry);
                }).create();
        // Stop the video and its sound the moment the page closes.
        page.setOnDismissListener(dialog -> {
            if (trailer == null) return;
            try { stage.removeView(trailer); trailer.loadUrl("about:blank"); trailer.destroy(); }
            catch (RuntimeException ignored) { }
        });
        page.show();
    }

    private String loadDescription(CatalogEntry entry) {
        if (entry.releaseName == null || entry.releaseName.contains("/") || entry.releaseName.contains("\\")
                || entry.releaseName.contains(":") || entry.releaseName.equals(".") || entry.releaseName.equals("..")) return "";
        File dir = new File(getCacheDir(), "library-cache/notes");
        File file = new File(dir, entry.releaseName + ".txt");
        try {
            if (!file.getCanonicalFile().getParentFile().equals(dir.getCanonicalFile())
                    || !file.isFile() || file.length() > 1024 * 1024) return "";
            byte[] bytes = new byte[(int) file.length()];
            try (FileInputStream input = new FileInputStream(file)) {
                int offset = 0, count;
                while (offset < bytes.length && (count = input.read(bytes, offset, bytes.length - offset)) > 0) offset += count;
                if (offset != bytes.length) return "";
            }
            return new String(bytes, StandardCharsets.UTF_8).trim();
        } catch (IOException ex) { return ""; }
    }

    /** Every control here saves the moment it is changed; there is no Save button. */
    private void openSettings() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(4), dp(14), dp(4));
        body.addView(text("Changes are saved automatically.", 13, MUTED, false));
        final AlertDialog[] holder = new AlertDialog[1];

        // The app itself first: its version and the update check, easy to find.
        LinearLayout update = settingsCard(body, "Aether Forge");
        update.addView(text(L.t("Version") + " " + ownVersion(), 16, TEXT, true));
        settingsUpdateStatus = text("", 13, GREEN, false);
        update.addView(settingsUpdateStatus);
        update.addView(settingsButton("Check for updates", v -> checkForUpdate(true)));
        refreshUpdateChip();

        // What the app is allowed to do, each with a button to the headset's own switch.
        // Rechecked when the person comes back from that switch (see onResume).
        LinearLayout permissions = settingsCard(body, "Permissions");
        permissions.addView(hint("What the app is allowed to do. Press Allow to open the headset's own switch for it."));
        final List<Runnable> permissionChecks = new ArrayList<>();
        permissionChecks.add(permissionRow(permissions, "Install apps", "Needed to install games and app updates.",
                this::canInstallPackages, "Allow", () -> allowPermission(
                        "appops set " + getPackageName() + " REQUEST_INSTALL_PACKAGES allow",
                        () -> openPermissionScreen(this::requestInstallPermission))));
        permissionChecks.add(permissionRow(permissions, "All files access",
                "Needed to put game data in place, for save backups, the Files tool and Wi-Fi drop.",
                () -> Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager(), "Allow",
                () -> allowPermission("appops set --uid " + getPackageName() + " MANAGE_EXTERNAL_STORAGE allow",
                        () -> openPermissionScreen(this::requestObbAccess))));
        permissionChecks.add(permissionRow(permissions, "Run without battery limits",
                "Keeps long downloads going while the headset is idle.",
                () -> {
                    PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
                    return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
                }, "Allow", this::openBatteryOptimizationSettings));
        permissionChecks.add(permissionRow(permissions, "ADB permission (advanced mode)",
                "Needed for advanced mode. Given once from a computer: the setup helper does it (see Advanced mode).",
                () -> AdbClient.canEnableWireless(this), "Allow", () -> allowPermission(
                        "pm grant " + getPackageName() + " android.permission.WRITE_SECURE_SETTINGS", this::openAdvanced)));
        permissionsRefresh = () -> { for (Runnable check : permissionChecks) check.run(); };

        LinearLayout downloads = settingsCard(body, "Downloads");
        downloads.addView(toggle("Keep downloads active when the headset is set down",
                preferences.getBoolean("keep_downloads_awake", true),
                checked -> preferences.edit().putBoolean("keep_downloads_awake", checked).apply()));
        downloads.addView(hint("While a download or unpack is running, the headset is kept awake so the Quest does not switch Wi-Fi off. The screen stays on during that time, so leave it on the charger. Normal sleep returns by itself when the queue finishes. With this off, downloads pause when the headset sleeps and continue when you put it back on."));
        downloads.addView(toggle("Play a sound when all downloads finish",
                preferences.getBoolean("queue_sound", true),
                checked -> preferences.edit().putBoolean("queue_sound", checked).apply()));
        downloads.addView(toggle("Show install completion messages",
                preferences.getBoolean("show_completion_messages", true),
                checked -> preferences.edit().putBoolean("show_completion_messages", checked).apply()));
        TextView cancelLabel = text("When cancelling a download", 15, TEXT, false);
        LinearLayout.LayoutParams cancelLabelParams = params(-1, -2); cancelLabelParams.topMargin = dp(10);
        downloads.addView(cancelLabel, cancelLabelParams);
        String savedCancelBehavior = preferences.getString("cancel_file_behavior", "ask");
        downloads.addView(choice(new String[]{"Ask every time", "Delete partial files", "Keep partial files"},
                "delete".equals(savedCancelBehavior) ? 1 : "keep".equals(savedCancelBehavior) ? 2 : 0,
                position -> preferences.edit().putString("cancel_file_behavior",
                        position == 1 ? "delete" : position == 2 ? "keep" : "ask").apply()));

        LinearLayout look = settingsCard(body, "Look");
        look.addView(hint("The accent colour used across the app."));
        String[] accents = new String[]{"Ember", "Aurora", "Sakura", "Emerald", "Royal", "Gold"};
        int accentIndex = 0;
        for (int i = 0; i < accents.length; i++) if (accents[i].equals(preferences.getString("accent_theme", "Ember"))) accentIndex = i;
        look.addView(choice(accents, accentIndex, position -> {
            preferences.edit().putString("accent_theme", accents[position]).apply();
            applyTheme();
            if (holder[0] != null) holder[0].dismiss();
            rebuildScreen();
            openSettings();
        }));

        LinearLayout library = settingsCard(body, "Library");
        library.addView(toggle("Play the trailer on a game's page", preferences.getBoolean("show_trailers", true),
                checked -> preferences.edit().putBoolean("show_trailers", checked).apply()));
        library.addView(hint("Trailers are found on YouTube by the game's name, so YouTube sees which game pages you open. Turn this off to show the picture only."));
        library.addView(settingsButton("Server settings", v -> openSetup()));
        library.addView(toggle("Show the \"Fresh on the server\" row", preferences.getBoolean("show_fresh_row", true), checked -> {
            preferences.edit().putBoolean("show_fresh_row", checked).apply();
            renderEntries();
        }));
        library.addView(toggle("Show adult (18+) content", showAdultContent, checked -> {
            preferences.edit().putBoolean("show_adult_content", checked).apply();
            showAdultContent = checked;
            renderEntries();
        }));
        library.addView(toggle("Show system apps in launcher mode", preferences.getBoolean("launcher_show_system", false), checked -> {
            preferences.edit().putBoolean("launcher_show_system", checked).apply();
            renderEntries();
        }));
        library.addView(settingsButton("Hidden apps", v -> openHiddenApps()));
        library.addView(settingsButton("Players", v -> openPlayers()));

        LinearLayout keep = settingsCard(body, "Backup of your settings");
        keep.addView(hint("Players, favourites, tabs, folders, layout, tile settings, ratings, notes, play time and settings are saved to one file outside the app each time you leave it, with older copies kept, so a reinstall brings everything back."));
        keep.addView(settingsButton("Back up now", v -> {
            if (!Environment.isExternalStorageManager()) { requestObbAccess(); return; }
            L.toast(this, writeSettingsBackup() ? "Saved in AetherForge/Backups on the headset." : "The backup could not be written.", Toast.LENGTH_LONG);
        }));
        keep.addView(settingsButton("Restore from a backup", v -> chooseSettingsBackup()));

        LinearLayout headset = settingsCard(body, "Headset");
        headset.addView(toggle("Start app after headset restarts", preferences.getBoolean("launch_after_boot", true),
                checked -> preferences.edit().putBoolean("launch_after_boot", checked).apply()));
        headset.addView(hint("Opens this app when the headset is switched on from fully off. Waking from sleep does not count as a restart."));

        LinearLayout partial = settingsCard(body, "Partial files");
        partial.addView(hint("Shows the unfinished and leftover download files this app is keeping, how much space each one takes, and lets you delete them one by one or all at once."));
        partial.addView(settingsButton("Delete partial download files", v -> openStorageManager()));


        LinearLayout advanced = settingsCard(body, "Advanced");
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        boolean exempt = power != null && power.isIgnoringBatteryOptimizations(getPackageName());
        if (!exempt) {
            // Shown only while there is something to fix.
            batteryOptimizationStatus = text(batteryOptimizationText(), 13, MUTED, false);
            advanced.addView(batteryOptimizationStatus);
            advanced.addView(settingsButton("Open battery optimization settings", v -> openBatteryOptimizationSettings()));
        } else batteryOptimizationStatus = null;
        advanced.addView(settingsButton("Show transfer diagnostics", v -> showDiagnostics()));
        String version = "";
        try { version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException ignored) { }
        TextView about = text(getString(R.string.app_name) + " · " + "Version " + version, 12, MUTED, false);
        // The headset's code sits quietly next to the version.
        about.setText(about.getText() + " · " + headsetCode());
        about.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams aboutParams = params(-1, -2); aboutParams.topMargin = dp(14);
        body.addView(about, aboutParams);

        ScrollView settingsScroll = new ScrollView(this);
        settingsScroll.addView(body);
        AlertDialog settingsDialog = new Dlg().setTitle("Settings").setView(settingsScroll)
                .setPositiveButton("Close", null).create();
        holder[0] = settingsDialog;
        settingsDialog.setOnDismissListener(dialog -> { batteryOptimizationStatus = null; permissionsRefresh = null; });
        settingsDialog.show();
    }

    private TextView sectionTitle(String label) {
        TextView title = text(label, 17, simpleUi ? ACCENT : ORANGE, true);
        LinearLayout.LayoutParams p = params(-1, -2);
        p.topMargin = dp(18); p.bottomMargin = dp(4);
        title.setLayoutParams(p);
        return title;
    }

    /** One rounded panel per group of settings, with its title inside. */
    private LinearLayout settingsCard(LinearLayout body, String title) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(14));
        card.setBackground(outlined(SURFACE_ALT, STROKE, 18));
        TextView heading = text(title, 16, ORANGE, true);
        LinearLayout.LayoutParams headingParams = params(-1, -2); headingParams.bottomMargin = dp(4);
        card.addView(heading, headingParams);
        LinearLayout.LayoutParams p = params(-1, -2);
        p.topMargin = dp(12);
        body.addView(card, p);
        return card;
    }

    private TextView hint(String message) {
        TextView view = text(message, 12, MUTED, false);
        LinearLayout.LayoutParams p = params(-1, -2);
        p.bottomMargin = dp(4);
        view.setLayoutParams(p);
        return view;
    }

    /** A labelled on/off switch. The whole line is the touch target. */
    private View toggle(String label, boolean value, java.util.function.Consumer<Boolean> onChange) {
        LinearLayout line = row(Gravity.CENTER_VERTICAL);
        line.setMinimumHeight(dp(46));
        line.addView(text(label, 15, TEXT, false), new LinearLayout.LayoutParams(0, -2, 1f));
        android.widget.Switch control = new android.widget.Switch(this);
        control.setChecked(value);
        int[][] states = new int[][]{new int[]{android.R.attr.state_checked}, new int[]{}};
        control.setThumbTintList(new android.content.res.ColorStateList(states, new int[]{ORANGE, MUTED}));
        control.setTrackTintList(new android.content.res.ColorStateList(states,
                new int[]{Color.argb(140, Color.red(ORANGE), Color.green(ORANGE), Color.blue(ORANGE)), Color.argb(90, 255, 255, 255)}));
        control.setOnCheckedChangeListener((view, checked) -> onChange.accept(checked));
        LinearLayout.LayoutParams controlParams = params(-2, -2);
        controlParams.setMarginStart(dp(12));
        line.addView(control, controlParams);
        line.setOnClickListener(v -> control.toggle());
        return line;
    }

    /** A row of side-by-side options with the chosen one filled in; the callback fires on a real change. */
    private View choice(String[] labels, int selected, java.util.function.IntConsumer onChange) {
        LinearLayout line = row(Gravity.CENTER_VERTICAL);
        Button[] options = new Button[labels.length];
        int[] current = new int[]{selected};
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            Button option = button(labels[i], SURFACE);
            option.setTextSize(13);
            compactGlyph(option);
            option.setSingleLine(false);
            option.setBackground(i == selected ? fill(ORANGE, 14) : outlined(SURFACE, STROKE, 14));
            option.setOnClickListener(v -> {
                if (current[0] == index) return;
                current[0] = index;
                for (int j = 0; j < options.length; j++)
                    options[j].setBackground(j == index ? fill(ORANGE, 14) : outlined(SURFACE, STROKE, 14));
                onChange.accept(index);
            });
            options[i] = option;
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(44), 1f);
            if (i > 0) p.setMarginStart(dp(6));
            line.addView(option, p);
        }
        LinearLayout.LayoutParams lineParams = params(-1, -2);
        lineParams.topMargin = dp(6);
        line.setLayoutParams(lineParams);
        return line;
    }

    private Button settingsButton(String label, View.OnClickListener action) {
        Button button = button(label, SURFACE_ALT);
        LinearLayout.LayoutParams p = params(-1, dp(46));
        p.topMargin = dp(8);
        button.setLayoutParams(p);
        button.setOnClickListener(action);
        return button;
    }

    /**
     * Shows the private diagnostics log: service starts and stops, lock state, network
     * retries with error codes, and why the app's previous process ended. It contains no
     * release names, addresses or credentials. The log itself is kept in English.
     */
    private void showDiagnostics() {
        TextView log = new TextView(this);
        log.setText(Diag.tail(this, 12 * 1024));
        log.setTextSize(12);
        log.setTextColor(TEXT);
        log.setTypeface(android.graphics.Typeface.MONOSPACE);
        log.setTextIsSelectable(true);
        log.setTextDirection(View.TEXT_DIRECTION_LTR);
        log.setPadding(dp(16), dp(8), dp(16), dp(8));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(log);
        new Dlg().setTitle("Transfer diagnostics (newest at the bottom)")
                .setView(scroll).setPositiveButton("Close", null).show();
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private String batteryOptimizationText() {
        PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
        boolean exempt = power != null && power.isIgnoringBatteryOptimizations(getPackageName());
        return exempt
                ? "Battery optimization: this app is allowed to run unrestricted."
                : "Battery optimization may pause network activity while the headset is idle. You can allow this app to run unrestricted in Android settings.";
    }

    /**
     * Battery: switched on at once through advanced mode when it is connected, otherwise
     * Android's own one-tap question for this app, otherwise the full settings list.
     */
    private void openBatteryOptimizationSettings() {
        allowPermission("dumpsys deviceidle whitelist +" + getPackageName(), () -> {
            try {
                startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName())));
                return;
            } catch (ActivityNotFoundException | SecurityException ignored) { }
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (ActivityNotFoundException | SecurityException ex) {
                L.toast(this, "This headset does not provide the battery optimization settings screen.", Toast.LENGTH_LONG);
            }
        });
    }

    /**
     * Allows one of the app's permissions. When advanced mode can be reached without any
     * question in the headset, it is done at once with one ADB command and no screen;
     * otherwise the headset's own screen for this app opens.
     */
    private void allowPermission(String adbCommand, Runnable screen) {
        new Thread(() -> {
            boolean quiet = false;
            try { quiet = AdbClient.reachableWithoutPrompt(getApplicationContext()); } catch (RuntimeException ignored) { }
            if (!quiet) { runOnUiThread(screen); return; }
            runOnUiThread(() -> adb(adbCommand, 15, (output, error) -> {
                if (error != null) { screen.run(); return; }
                L.toast(this, "Allowed.", Toast.LENGTH_SHORT);
                if (permissionsRefresh != null) permissionsRefresh.run();
            }));
        }, "AetherForgeAllow").start();
    }

    // ---- Storage manager ---------------------------------------------------------------

    private static final class StoredItem {
        File root;
        File directory;
        String name;
        long bytes;
        boolean complete;
        boolean inQueue;
    }

    /**
     * Lists every downloaded or partly downloaded release this app is keeping, with its
     * size, and lets them be deleted one at a time or all together.
     */
    private void openStorageManager() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(8), dp(16), dp(4));
        TextView summary = text("Calculating…", 16, TEXT, true);
        body.addView(summary);
        TextView free = text("", 13, MUTED, false);
        body.addView(free);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams listParams = params(-1, -2); listParams.topMargin = dp(10);
        body.addView(list, listParams);
        Button deleteAll = button("Delete all", Color.rgb(157, 61, 68));
        LinearLayout.LayoutParams deleteAllParams = params(-1, dp(46)); deleteAllParams.topMargin = dp(8);
        body.addView(deleteAll, deleteAllParams);
        deleteAll.setVisibility(View.GONE);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        new Dlg().setTitle("Partial download files").setView(scroll).setPositiveButton("Close", null).show();
        loadStorage(list, summary, free, deleteAll);
    }

    private void loadStorage(LinearLayout list, TextView summary, TextView free, Button deleteAll) {
        summary.setText(L.t("Calculating…"));
        File downloads = new File(getFilesDir(), "downloads");
        File manual = new File(getFilesDir(), "manual-installs");
        List<CatalogEntry> known = new ArrayList<>(entries);
        // Folders that the queue still needs: anything not finished yet.
        Set<String> busyFolders = new HashSet<>();
        Map<String, String> queueNames = new HashMap<>();
        for (Job job : jobs) {
            if (job.manualApk) {
                if (!job.finished && job.releaseFiles != null && job.releaseFiles.stagingDirectory != null)
                    busyFolders.add(job.releaseFiles.stagingDirectory.getName());
                continue;
            }
            String folder = ForgeServerClient.stagingName(job.entry.releaseName);
            if (folder == null) continue;
            queueNames.put(folder, job.entry.releaseName);
            if (!job.finished) busyFolders.add(folder);
        }
        new Thread(() -> {
            Map<String, String> names = new HashMap<>();
            for (CatalogEntry entry : known) {
                String folder = ForgeServerClient.stagingName(entry.releaseName);
                if (folder != null) names.put(folder, entry.releaseName);
            }
            names.putAll(queueNames);
            List<StoredItem> items = new ArrayList<>();
            for (File rootDirectory : new File[]{downloads, manual}) {
                File[] children = rootDirectory.listFiles();
                if (children == null) continue;
                for (File child : children) {
                    StoredItem item = new StoredItem();
                    item.root = rootDirectory;
                    item.directory = child;
                    item.bytes = treeSize(child, 0);
                    item.complete = new File(child, "extract-complete").isFile() || rootDirectory == manual;
                    item.inQueue = busyFolders.contains(child.getName());
                    String name = rootDirectory == manual ? "Manual APK" : names.get(child.getName());
                    item.name = name == null ? "Unknown download" : name;
                    items.add(item);
                }
            }
            items.sort((a, b) -> Long.compare(b.bytes, a.bytes));
            long freeBytes = getFilesDir().getUsableSpace();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                showStorage(items, freeBytes, list, summary, free, deleteAll);
            });
        }, "AetherForgeStorage").start();
    }

    private void showStorage(List<StoredItem> items, long freeBytes, LinearLayout list, TextView summary,
                             TextView free, Button deleteAll) {
        list.removeAllViews();
        long total = 0, deletable = 0;
        for (StoredItem item : items) { total += item.bytes; if (!item.inQueue) deletable += item.bytes; }
        summary.setText(L.t("Used by partial files: " + formatBytes(total)));
        free.setText(L.t("Free on headset: " + formatBytes(freeBytes)));
        if (items.isEmpty()) list.addView(text("No partial files are stored.", 15, MUTED, false));
        boolean anyBusy = false;
        for (StoredItem item : items) {
            LinearLayout line = row(Gravity.CENTER_VERTICAL);
            line.setPadding(dp(14), dp(10), dp(10), dp(10));
            line.setBackground(simpleUi ? rounded(SURFACE_ALT, 12) : outlined(SURFACE_ALT, STROKE, 14));
            LinearLayout copy = new LinearLayout(this);
            copy.setOrientation(LinearLayout.VERTICAL);
            copy.addView(text(item.name, 15, TEXT, true));
            String state = item.inQueue ? "In the queue" : item.complete ? "Downloaded, not installed" : "Partial download";
            copy.addView(text(formatBytes(item.bytes) + " · " + state, 13, MUTED, false));
            line.addView(copy, new LinearLayout.LayoutParams(0, -2, 1f));
            Button delete = button("Delete", Color.rgb(157, 61, 68));
            delete.setEnabled(!item.inQueue);
            delete.setAlpha(item.inQueue ? 0.4f : 1f);
            delete.setOnClickListener(v -> deleteStored(Collections.singletonList(item), list, summary, free, deleteAll));
            LinearLayout.LayoutParams deleteParams = params(-2, dp(42));
            deleteParams.setMarginStart(dp(10));
            line.addView(delete, deleteParams);
            LinearLayout.LayoutParams lineParams = params(-1, -2);
            lineParams.bottomMargin = dp(8);
            list.addView(line, lineParams);
            if (item.inQueue) anyBusy = true;
        }
        if (anyBusy) list.addView(text("Items in the queue are kept. Cancel them in the queue to delete their files.", 13, MUTED, false));
        List<StoredItem> removable = new ArrayList<>();
        for (StoredItem item : items) if (!item.inQueue) removable.add(item);
        deleteAll.setVisibility(removable.isEmpty() ? View.GONE : View.VISIBLE);
        deleteAll.setText(L.t("Delete all (" + formatBytes(deletable) + ")"));
        final long freed = deletable;
        deleteAll.setOnClickListener(v -> new Dlg().setTitle("Delete all partial files?")
                .setMessage("This frees " + formatBytes(freed) + ". Items in the queue are kept.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete all", (dialog, which) -> deleteStored(removable, list, summary, free, deleteAll))
                .show());
    }

    private void deleteStored(List<StoredItem> items, LinearLayout list, TextView summary, TextView free, Button deleteAll) {
        summary.setText(L.t("Calculating…"));
        new Thread(() -> {
            for (StoredItem item : items) ForgeServerClient.cleanupRelease(item.root, item.directory);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                L.toast(this, "Deleted.", Toast.LENGTH_SHORT);
                loadStorage(list, summary, free, deleteAll);
            });
        }, "AetherForgeStorageDelete").start();
    }

    private static long treeSize(File file, int depth) {
        if (file == null || depth > 24) return 0;
        if (file.isFile()) return file.length();
        long total = 0;
        File[] children = file.listFiles();
        if (children != null) for (File child : children) total += treeSize(child, depth + 1);
        return total;
    }

    private String formatBytes(long bytes) {
        if (bytes >= 1024L * 1024L * 1024L) return String.format(Locale.ROOT, "%.2f GB", bytes / (1024d * 1024d * 1024d));
        if (bytes >= 1024L * 1024L) return String.format(Locale.ROOT, "%.0f MB", bytes / (1024d * 1024d));
        if (bytes >= 1024L) return String.format(Locale.ROOT, "%.0f KB", bytes / 1024d);
        return bytes + " B";
    }

    /**
     * Server settings: what is in use, the two ways to change it, and every config the app
     * has used before, each with when it was added and last used, how many releases its last
     * good load found, and buttons to switch back to it or forget it.
     */
    private void openSetup() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(6), dp(16), dp(6));
        final AlertDialog[] holder = new AlertDialog[1];
        final Runnable reopen = () -> { if (holder[0] != null) holder[0].dismiss(); openSetup(); };
        boolean manual = preferences.contains("server_base_uri");

        TextView status = text(manual ? "Using a config you chose."
                : Extras.HAS_ONLINE_SERVER ? "Using the online server settings." : "No server yet. Import a config file to add one.", 16, TEXT, true);
        body.addView(status);
        LinearLayout actions = row(Gravity.CENTER_VERTICAL);
        Button importFile = button("Import config file", ORANGE);
        importFile.setTextSize(13); compactGlyph(importFile);
        importFile.setOnClickListener(v -> { holder[0].dismiss(); pickConfigFile(); });
        actions.addView(importFile, new LinearLayout.LayoutParams(0, dp(44), 1f));
        Button online = button("Use online settings", SURFACE_ALT);
        online.setTextSize(13); compactGlyph(online);
        online.setEnabled(manual); online.setAlpha(manual ? 1f : 0.4f);
        online.setOnClickListener(v -> {
            preferences.edit().remove("server_base_uri").remove("server_archive_password")
                    .remove(RemoteConfig.PREF_BUILT_IN_KEY).remove(RemoteConfig.PREF_OWN_KEY).apply();
            holder[0].dismiss();
            connectToCatalog();
        });
        LinearLayout.LayoutParams onlineParams = new LinearLayout.LayoutParams(0, dp(44), 1f);
        onlineParams.setMarginStart(dp(8));
        if (Extras.HAS_ONLINE_SERVER) actions.addView(online, onlineParams);
        LinearLayout.LayoutParams actionsParams = params(-1, -2); actionsParams.topMargin = dp(10);
        body.addView(actions, actionsParams);

        TextView heading = text("Saved configs", 16, ORANGE, true);
        LinearLayout.LayoutParams headingParams = params(-1, -2); headingParams.topMargin = dp(18);
        body.addView(heading, headingParams);
        body.addView(hint(Extras.HAS_ONLINE_SERVER ? "Every config this app has used. Choosing one keeps it until you press Use online settings."
                : "Every config this app has used. Choose one to switch back to it."));

        String current = RemoteConfig.configKey(configuredBaseUri(), configuredArchivePassword());
        java.text.SimpleDateFormat date = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        org.json.JSONArray list = RemoteConfig.configHistory(this);
        if (list.length() == 0) body.addView(text("None yet. Each config is added here the first time the library loads with it.", 14, MUTED, false));
        for (int i = 0; i < list.length(); i++) {
            final org.json.JSONObject entry = list.optJSONObject(i);
            if (entry == null) continue;
            final String key = entry.optString("key");
            boolean inUse = key.equals(current);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(16), dp(12), dp(16), dp(12));
            card.setBackground(outlined(SURFACE, inUse ? ORANGE : STROKE, 14));

            LinearLayout top = row(Gravity.CENTER_VERTICAL);
            String source = entry.optString("source");
            TextView kind = text(source.equals("file") ? "Imported file" : source.startsWith("online") ? "Online" : "Saved earlier", 15, TEXT, true);
            top.addView(kind, new LinearLayout.LayoutParams(0, -2, 1f));
            if (inUse) top.addView(text("In use", 12, ORANGE, true));
            card.addView(top);

            String host = entry.optString("base");
            try { String parsed = Uri.parse(host).getHost(); if (parsed != null) host = parsed; } catch (RuntimeException ignored) { }
            TextView where = text("", 13, MUTED, false);
            where.setText(host);
            where.setTextDirection(View.TEXT_DIRECTION_LTR);
            card.addView(where);

            int count = entry.optInt("count", -1);
            TextView games = text("", 14, count > 0 ? GREEN : MUTED, true);
            games.setText(count >= 0 ? count + " " + L.t("releases at the last good load") : L.t("Not loaded successfully yet"));
            LinearLayout.LayoutParams gamesParams = params(-1, -2); gamesParams.topMargin = dp(6);
            card.addView(games, gamesParams);
            TextView when = text("", 12, MUTED, false);
            when.setText(L.t("Added") + " " + date.format(new java.util.Date(entry.optLong("added")))
                    + "   ·   " + L.t("Last used") + " " + date.format(new java.util.Date(entry.optLong("used"))));
            when.setTextDirection(View.TEXT_DIRECTION_LTR);
            card.addView(when);

            LinearLayout buttons = row(Gravity.CENTER_VERTICAL);
            if (!inUse) {
                Button use = button("Use this", ORANGE);
                use.setTextSize(13); compactGlyph(use);
                use.setOnClickListener(v -> {
                    boolean own = entry.optBoolean("ownkey", false) || "file".equals(entry.optString("source"));
                    SharedPreferences.Editor choose = preferences.edit().putString("server_base_uri", entry.optString("base"))
                            .putString("server_archive_password", entry.optString("password"))
                            .putBoolean(RemoteConfig.PREF_BUILT_IN_KEY, !own);
                    if (own) choose.putString(RemoteConfig.PREF_OWN_KEY, entry.optString("apikey"));
                    else choose.remove(RemoteConfig.PREF_OWN_KEY);
                    choose.apply();
                    holder[0].dismiss();
                    L.toast(this, "Switched. Refreshing the library…", Toast.LENGTH_LONG);
                    manualRefresh = true;
                    connectToCatalog();
                });
                buttons.addView(use, params(dp(120), dp(40)));
            }
            Button forget = button("Forget", Color.rgb(157, 61, 68));
            forget.setTextSize(13); compactGlyph(forget);
            forget.setOnClickListener(v -> new Dlg().setTitle("Forget this config?")
                    .setMessage(inUse ? "It is in use now, so the library keeps working with it; it is only removed from this list."
                            : "It is removed from this list.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Forget", (d, w) -> { RemoteConfig.forgetConfig(this, key); reopen.run(); }).show());
            LinearLayout.LayoutParams forgetParams = params(dp(120), dp(40));
            if (buttons.getChildCount() > 0) forgetParams.setMarginStart(dp(8));
            buttons.addView(forget, forgetParams);
            LinearLayout.LayoutParams buttonsParams = params(-1, -2); buttonsParams.topMargin = dp(10);
            card.addView(buttons, buttonsParams);

            LinearLayout.LayoutParams cardParams = params(-1, -2); cardParams.topMargin = dp(8);
            body.addView(card, cardParams);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        holder[0] = new Dlg().setTitle("Server settings").setView(scroll).setPositiveButton("Close", null).create();
        holder[0].show();
    }

    // ---- Launcher mode -----------------------------------------------------------------

    private static final class AppItem {
        String packageName;
        String label;
        boolean system;
        boolean game;
        boolean tool;
        boolean shelved;
    }

    private boolean launcherMode;
    private volatile List<AppItem> launcherApps;
    private boolean launcherLoading;

    /** Flips the whole screen between the download library and the app launcher; the choice is remembered. */
    private void toggleLauncherMode() {
        launcherMode = !launcherMode;
        preferences.edit().putBoolean("launcher_mode", launcherMode).apply();
        rebuildScreen();
    }

    private static final String[] TOOL_WORDS = {"aetherforge", "aether forge", "sidequest", "shizuku", "termux", "mixplorer",
            "explorer", "file manager", "filemanager", "launcher", "installer", "sideload", "wirelessadb", "wireless adb",
            "optimizer", "bugjaeger", "terminal", "backup"};
    private static final String[] GAME_LIBRARIES = {"libUE4.so", "libUnreal.so", "libunity.so", "libil2cpp.so",
            "libgodot_android.so", "libopenxr_loader.so", "libvrapi.so", "libOVRPlugin.so", "libovrplatformloader.so"};

    /** True when the app's package contains a game engine or VR runtime library. The answer is remembered per install. */
    private boolean looksLikeGame(ApplicationInfo info) {
        String cacheKey = "kind:" + info.sourceDir;
        if (preferences.contains(cacheKey)) return preferences.getBoolean(cacheKey, false);
        boolean game = false;
        List<String> archives = new ArrayList<>();
        archives.add(info.sourceDir);
        if (info.splitSourceDirs != null) Collections.addAll(archives, info.splitSourceDirs);
        for (String archive : archives) {
            if (game || archive == null) break;
            try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(archive)) {
                for (String abi : new String[]{"arm64-v8a", "armeabi-v7a"})
                    for (String library : GAME_LIBRARIES)
                        if (zip.getEntry("lib/" + abi + "/" + library) != null) { game = true; break; }
            } catch (IOException | RuntimeException ignored) { }
        }
        preferences.edit().putBoolean(cacheKey, game).apply();
        return game;
    }

    /** Every app on the headset that can be opened, read off the main thread. */
    private void loadLauncherApps() {
        if (launcherLoading) return;
        launcherLoading = true;
        new Thread(() -> {
            List<AppItem> found = new ArrayList<>();
            try {
                PackageManager manager = getPackageManager();
                for (ApplicationInfo info : manager.getInstalledApplications(0)) {
                    if (manager.getLaunchIntentForPackage(info.packageName) == null) continue;
                    AppItem item = new AppItem();
                    item.packageName = info.packageName;
                    item.label = String.valueOf(info.loadLabel(manager));
                    item.system = (info.flags & ApplicationInfo.FLAG_SYSTEM) != 0;
                    // Tools: sideloaders, launchers, file managers and the like, by name.
                    String text = (item.packageName + " " + item.label).toLowerCase(Locale.ROOT);
                    for (String word : TOOL_WORDS) if (text.contains(word)) { item.tool = true; break; }
                    // Games: told apart by what is inside the app, not by what its developer
                    // declared. Anything built on a game engine or a VR runtime carries that
                    // library; ordinary apps (chat, browsers, players) do not.
                    if (!item.tool && !item.system) item.game = info.category == ApplicationInfo.CATEGORY_GAME || looksLikeGame(info);
                    found.add(item);
                }
            } catch (RuntimeException ignored) { }
            found.sort((a, b) -> a.label.compareToIgnoreCase(b.label));
            runOnUiThread(() -> {
                launcherLoading = false;
                launcherApps = found;
                if (!isFinishing() && !isDestroyed() && launcherMode) renderEntries();
            });
        }, "AetherForgeLauncherApps").start();
    }

    // Launcher organisation, all kept in the app's settings:
    //   launcher_tabs      {"Tab name": ["package", ...]}        the owner's own tabs
    //   launcher_category  {"package": "Games"|"Apps"|"Tools"}   where the owner moved an app
    //   launcher_folders   {"id": {"name": "...", "apps": [...]}} made by dropping one app on another
    //   launcher_order     ["package" | "folder:id", ...]        the owner's own order ("My order")
    //   launcher_names     {"package": "Custom name"}
    //   launcher_recent    {"package": last-launch time}
    //   launcher_hidden    set of packages (managed from Settings)

    private static final String[] BUILT_IN_TABS = {"All", "Games", "Apps", "Tools", "Favorites"};
    /** The keys of the tiles on screen, in order; a drop uses it to work out the new order. */
    private final List<String> launcherGridKeys = new ArrayList<>();
    private boolean launcherLayoutMode;

    private org.json.JSONObject launcherJson(String key) {
        try { return new org.json.JSONObject(preferences.getString(key, "{}")); }
        catch (org.json.JSONException ex) { return new org.json.JSONObject(); }
    }

    private boolean isBuiltInTab(String name) {
        for (String tab : BUILT_IN_TABS) if (tab.equalsIgnoreCase(name)) return true;
        return false;
    }

    private List<String> tabNames() {
        List<String> names = new ArrayList<>();
        java.util.Iterator<String> keys = launcherJson("launcher_tabs").keys();
        while (keys.hasNext()) names.add(keys.next());
        Collections.sort(names, String.CASE_INSENSITIVE_ORDER);
        return names;
    }

    private Set<String> tabMembers(String tab) {
        Set<String> members = new HashSet<>();
        org.json.JSONArray array = launcherJson("launcher_tabs").optJSONArray(tab);
        for (int i = 0; array != null && i < array.length(); i++) members.add(array.optString(i));
        return members;
    }

    private void saveTab(String tab, Set<String> members) {
        org.json.JSONObject tabs = launcherJson("launcher_tabs");
        try {
            if (members == null) tabs.remove(tab);
            else tabs.put(tab, new org.json.JSONArray(members));
        } catch (org.json.JSONException ignored) { }
        preferences.edit().putString("launcher_tabs", tabs.toString()).apply();
    }

    /** Games, Apps or Tools: the owner's choice if they moved it, otherwise worked out from the app. */
    private String categoryOf(AppItem item) {
        String moved = launcherJson("launcher_category").optString(item.packageName, "");
        if (!moved.isEmpty()) return moved;
        return item.tool ? "Tools" : item.game ? "Games" : "Apps";
    }

    private String displayName(AppItem item) {
        String custom = launcherJson("launcher_names").optString(item.packageName, "");
        return custom.isEmpty() ? item.label : custom;
    }

    private Set<String> hiddenApps() {
        return new HashSet<>(preferences.getStringSet("launcher_hidden", Collections.emptySet()));
    }

    // ---- Folders ----

    private List<String> folderApps(org.json.JSONObject folders, String id) {
        List<String> apps = new ArrayList<>();
        org.json.JSONObject folder = folders.optJSONObject(id);
        org.json.JSONArray array = folder == null ? null : folder.optJSONArray("apps");
        for (int i = 0; array != null && i < array.length(); i++) apps.add(array.optString(i));
        return apps;
    }

    private String folderName(org.json.JSONObject folders, String id) {
        org.json.JSONObject folder = folders.optJSONObject(id);
        String name = folder == null ? "" : folder.optString("name", "");
        return name.isEmpty() ? L.t("Folder").toString() : name;
    }

    /** The whole saved layout: the tiles on screen in their order, then everything not shown right now. */
    private List<String> layoutOrder() {
        List<String> order = new ArrayList<>(launcherGridKeys);
        try {
            org.json.JSONArray old = new org.json.JSONArray(preferences.getString("launcher_order", "[]"));
            for (int i = 0; i < old.length(); i++) if (!order.contains(old.optString(i))) order.add(old.optString(i));
        } catch (org.json.JSONException ignored) { }
        return order;
    }

    private void saveLayoutOrder(List<String> order) {
        preferences.edit().putString("launcher_order", new org.json.JSONArray(order).toString()).apply();
    }

    /**
     * Writes a folder back. A folder removed (apps == null) or left with fewer than two apps
     * dissolves, and its apps take the folder's own place in the layout instead of jumping
     * to the end.
     */
    private void saveFolder(String id, String name, List<String> apps) {
        org.json.JSONObject folders = launcherJson("launcher_folders");
        try {
            if (apps == null || apps.size() < 2) {
                List<String> released = apps != null ? apps : folderApps(folders, id);
                List<String> order = layoutOrder();
                int at = order.indexOf("folder:" + id);
                order.remove("folder:" + id);
                order.removeAll(released);
                order.addAll(at < 0 ? order.size() : Math.min(at, order.size()), released);
                saveLayoutOrder(order);
                folders.remove(id);
            } else {
                folders.put(id, new org.json.JSONObject().put("name", name == null ? "" : name).put("apps", new org.json.JSONArray(apps)));
            }
        } catch (org.json.JSONException ignored) { }
        preferences.edit().putString("launcher_folders", folders.toString()).apply();
    }

    private String folderHolding(org.json.JSONObject folders, String packageName) {
        java.util.Iterator<String> ids = folders.keys();
        while (ids.hasNext()) {
            String id = ids.next();
            if (folderApps(folders, id).contains(packageName)) return id;
        }
        return null;
    }

    private void removeFromFolder(String packageName) {
        org.json.JSONObject folders = launcherJson("launcher_folders");
        String id = folderHolding(folders, packageName);
        if (id == null) return;
        List<String> apps = folderApps(folders, id);
        apps.remove(packageName);
        // The app that came out sits right after its folder.
        List<String> order = layoutOrder();
        order.remove(packageName);
        int at = order.indexOf("folder:" + id);
        order.add(at < 0 ? order.size() : at + 1, packageName);
        saveLayoutOrder(order);
        saveFolder(id, folders.optJSONObject(id).optString("name", ""), apps);
    }

    /** Asks for a short piece of text (a tab name, an app name) and hands it back. */
    private void askText(String title, String current, java.util.function.Consumer<String> onDone) {
        EditText box = inputBox("Name", false);
        box.setText(current);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(20), dp(4), dp(20), dp(4));
        wrap.addView(box);
        new Dlg().setTitle(title).setView(wrap).setNegativeButton("Cancel", null)
                .setPositiveButton("OK", (d, w) -> {
                    String typed = box.getText().toString().trim();
                    onDone.accept(typed.length() > 40 ? typed.substring(0, 40) : typed);
                }).show();
    }

    private Button launcherChip(String label, boolean selected) {
        Button chip = button(label, SURFACE_ALT);
        chip.setTextSize(13);
        chip.setPadding(dp(16), 0, dp(16), 0);
        chip.setBackground(selected ? fill(ORANGE, 21) : outlined(SURFACE_ALT, STROKE, 21));
        LinearLayout.LayoutParams p = params(-2, dp(40));
        p.setMarginEnd(dp(8));
        chip.setLayoutParams(p);
        return chip;
    }

    private void selectLauncherTab(String tab) {
        preferences.edit().putString("launcher_tab", tab).apply();
        renderEntries();
    }

    private void renderLauncher() {
        cards.removeAllViews();
        loadMoreButton.setVisibility(View.GONE);
        final List<AppItem> installedApps = launcherApps;
        if (installedApps == null) {
            cards.addView(text("Loading your apps…", 17, MUTED, false));
            loadLauncherApps();
            return;
        }
        // Shelved games are not installed, but they keep a (greyed) tile here.
        final List<AppItem> all = new ArrayList<>(installedApps);
        org.json.JSONObject shelved = shelf();
        java.util.Iterator<String> shelfKeys = shelved.keys();
        while (shelfKeys.hasNext()) {
            String pkg = shelfKeys.next();
            boolean present = false;
            for (AppItem item : installedApps) if (item.packageName.equals(pkg)) { present = true; break; }
            if (present) continue;
            AppItem item = new AppItem();
            item.packageName = pkg;
            org.json.JSONObject info = shelved.optJSONObject(pkg);
            item.label = info == null ? pkg : info.optString("label", pkg);
            item.game = true;
            item.shelved = true;
            all.add(item);
        }
        List<String> customTabs = tabNames();
        Set<String> hidden = hiddenApps();
        String selected = preferences.getString("launcher_tab", "All");
        if (!isBuiltInTab(selected) && !customTabs.contains(selected)) selected = "All";
        final String tab = selected;
        boolean custom = customTabs.contains(tab);
        final String sort = preferences.getString("launcher_sort", "Name");
        // Folders and dragging belong to "My layout" only; the other sorts show every app flat.
        launcherLayoutMode = sort.equals("Custom");

        // Row 1: tabs. Row 2: sorting.
        android.widget.HorizontalScrollView tabScroll = new android.widget.HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabRow = row(Gravity.CENTER_VERTICAL);
        tabRow.setPadding(dp(4), dp(2), dp(4), dp(2));
        tabScroll.addView(tabRow);
        for (String name : BUILT_IN_TABS) {
            Button chip = launcherChip(name, name.equals(tab));
            chip.setOnClickListener(v -> selectLauncherTab(name));
            tabRow.addView(chip);
        }
        for (String name : customTabs) {
            Button chip = launcherChip(name, name.equals(tab));
            chip.setText(name); // the owner's own words: never translated
            chip.setOnClickListener(v -> selectLauncherTab(name));
            chip.setOnLongClickListener(v -> { showTabMenu(v, name); return true; });
            tabRow.addView(chip);
        }
        Button newTab = launcherChip("+ New tab", false);
        newTab.setOnClickListener(v -> askText("New tab", "", name -> {
            if (name.isEmpty() || isBuiltInTab(name)) return;
            if (!tabNames().contains(name)) saveTab(name, new HashSet<>());
            selectLauncherTab(name);
        }));
        tabRow.addView(newTab);
        addPlayerSwitch(tabRow);
        cards.addView(tabScroll, params(-1, -2));

        LinearLayout sortRow = row(Gravity.CENTER_VERTICAL);
        sortRow.setPaddingRelative(dp(4), dp(8), 0, dp(4));
        LinearLayout.LayoutParams sortLabelParams = params(-2, -2);
        sortLabelParams.setMarginEnd(dp(12));
        sortRow.addView(text("Sort", 14, MUTED, true), sortLabelParams);
        for (String[] option : new String[][]{{"Name", "Name"}, {"Recent", "Recently played"}, {"Custom", "My layout"}}) {
            Button chip = launcherChip(option[1], sort.equals(option[0]));
            chip.setOnClickListener(v -> { preferences.edit().putString("launcher_sort", option[0]).apply(); renderEntries(); });
            sortRow.addView(chip);
        }
        if (custom) {
            sortRow.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
            Button manage = launcherChip("Rename or delete this tab", false);
            manage.setOnClickListener(v -> showTabMenu(v, tab));
            sortRow.addView(manage);
        }
        cards.addView(sortRow, params(-1, -2));
        addQuickToggles();
        if (launcherLayoutMode) {
            TextView tip = hint("Drag a tile onto another app to make a folder, or onto the edge of a tile to move it there. Press and hold without moving for the menu.");
            tip.setPaddingRelative(dp(6), 0, 0, 0);
            cards.addView(tip);
        }

        boolean showSystem = preferences.getBoolean("launcher_show_system", false);
        String query = searchInput == null ? "" : searchInput.getText().toString().trim().toLowerCase(Locale.ROOT);
        Set<String> members = custom ? tabMembers(tab) : null;
        final org.json.JSONObject recent = launcherJson("launcher_recent");
        final org.json.JSONObject folders = launcherJson("launcher_folders");
        final Map<String, AppItem> byPackage = new HashMap<>();
        for (AppItem item : all) byPackage.put(item.packageName, item);

        List<AppItem> shown = new ArrayList<>();
        for (AppItem item : all) {
            if (hidden.contains(item.packageName)) continue;
            if (tab.equals("Favorites") && !isFavorite(item.label)) continue;
            if (custom && !members.contains(item.packageName)) continue;
            if ((tab.equals("Games") || tab.equals("Apps") || tab.equals("Tools")) && !tab.equals(categoryOf(item))) continue;
            if (item.system && !showSystem && tab.equals("All")) continue;
            String name = displayName(item).toLowerCase(Locale.ROOT);
            if (!query.isEmpty() && !name.contains(query) && !item.label.toLowerCase(Locale.ROOT).contains(query)
                    && !item.packageName.toLowerCase(Locale.ROOT).contains(query)) continue;
            shown.add(item);
        }

        // Each tile is an app or a folder. While searching, folders open up so every app can be found.
        final List<String> keys = new ArrayList<>();
        Set<String> seenFolders = new HashSet<>();
        for (AppItem item : shown) {
            String folder = launcherLayoutMode && query.isEmpty() ? folderHolding(folders, item.packageName) : null;
            if (folder == null) keys.add(item.packageName);
            else if (seenFolders.add(folder)) keys.add("folder:" + folder);
        }
        final List<String> savedOrder = new ArrayList<>();
        try {
            org.json.JSONArray array = new org.json.JSONArray(preferences.getString("launcher_order", "[]"));
            for (int i = 0; i < array.length(); i++) savedOrder.add(array.optString(i));
        } catch (org.json.JSONException ignored) { }
        final java.util.function.Function<String, String> nameOf = key -> key.startsWith("folder:")
                ? folderName(folders, key.substring(7)) : displayName(byPackage.get(key));
        keys.sort((a, b) -> {
            if (sort.equals("Custom")) {
                int ia = savedOrder.indexOf(a), ib = savedOrder.indexOf(b);
                if (ia != ib) return ia < 0 ? 1 : ib < 0 ? -1 : Integer.compare(ia, ib);
            } else if (sort.equals("Recent")) {
                long ta = lastUsed(recent, folders, a), tb = lastUsed(recent, folders, b);
                if (ta != tb) return Long.compare(tb, ta);
            } else {
                boolean fa = !a.startsWith("folder:") && isFavorite(byPackage.get(a).label);
                boolean fb = !b.startsWith("folder:") && isFavorite(byPackage.get(b).label);
                if (fa != fb) return fa ? -1 : 1;
            }
            return nameOf.apply(a).compareToIgnoreCase(nameOf.apply(b));
        });
        launcherGridKeys.clear();
        launcherGridKeys.addAll(keys);

        if (statusView != null) setStatus(shown.size() + " apps");
        if (keys.isEmpty()) {
            cards.addView(text(custom ? "This tab is empty. Press and hold an app, then choose \"Add to a tab\"."
                    : "No apps match this search.", 17, MUTED, false));
            return;
        }
        if (!launcherLayoutMode && query.isEmpty() && tab.equals("All")) addJumpBackIn(all, hidden, recent);
        int columns = Math.max(2, tileColumns);
        for (int i = 0; i < keys.size(); ) {
            LinearLayout line = row(Gravity.TOP | Gravity.START);
            line.setClipChildren(false);
            line.setClipToPadding(false);
            line.setPadding(dp(18), dp(8), dp(18), dp(8));
            for (int col = 0; col < columns; col++, i++) {
                View cell;
                if (i >= keys.size()) { cell = new View(this); cell.setVisibility(View.INVISIBLE); }
                else if (keys.get(i).startsWith("folder:")) cell = createFolderTile(keys.get(i).substring(7), folders, byPackage, columns);
                else cell = createAppTile(byPackage.get(keys.get(i)), columns);
                LinearLayout.LayoutParams cellParams = new LinearLayout.LayoutParams(0, -2, 1f);
                cellParams.leftMargin = dp(5); cellParams.rightMargin = dp(5);
                line.addView(cell, cellParams);
                if (i < keys.size()) entrance(cell);
            }
            LinearLayout.LayoutParams lp = params(-1, -2); lp.bottomMargin = dp(5);
            cards.addView(line, lp);
        }
    }

    private long lastUsed(org.json.JSONObject recent, org.json.JSONObject folders, String key) {
        if (!key.startsWith("folder:")) return recent.optLong(key, 0);
        long newest = 0;
        for (String app : folderApps(folders, key.substring(7))) newest = Math.max(newest, recent.optLong(app, 0));
        return newest;
    }

    private void showTabMenu(View anchor, String tab) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(L.t("Rename")).setOnMenuItemClickListener(m -> {
            askText("Rename", tab, name -> {
                if (name.isEmpty() || name.equals(tab) || isBuiltInTab(name) || tabNames().contains(name)) return;
                Set<String> members = tabMembers(tab);
                saveTab(tab, null);
                saveTab(name, members);
                selectLauncherTab(name);
            });
            return true;
        });
        menu.getMenu().add(L.t("Delete this tab")).setOnMenuItemClickListener(m -> {
            new Dlg().setTitle("Delete this tab?").setMessage("The apps in it are not removed from the headset.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete", (d, w) -> { saveTab(tab, null); selectLauncherTab("All"); }).show();
            return true;
        });
        menu.show();
    }

    // ---- Drag and drop ----

    /**
     * Makes a tile draggable and a drop target. Dropped on the middle of another tile it
     * makes (or joins) a folder; dropped on a tile's edge it moves there and the order is
     * kept as "My order". Let go where it started and the tile's menu opens.
     */
    private void attachDrag(View tile, String key, GradientDrawable background, Runnable menu) {
        if (!launcherLayoutMode) {
            tile.setOnLongClickListener(v -> { menu.run(); return true; });
            return;
        }
        tile.setOnLongClickListener(v -> {
            try {
                v.startDragAndDrop(android.content.ClipData.newPlainText("tile", key),
                        new View.DragShadowBuilder(v), key, 0);
            } catch (RuntimeException ex) { menu.run(); }
            return true;
        });
        // Which marker this tile is showing right now (-1 = none), so it is only redrawn on a change.
        final int[] shownZone = {-1};
        tile.setOnDragListener((v, event) -> {
          // Nothing in here may ever throw: an error in the middle of a drag closes the app and
          // leaves the headset's own drag in a broken state.
          try {
            Object state = event.getLocalState();
            if (!(state instanceof String)) return false;
            String from = (String) state;
            // The left and right thirds of a tile mean "move it to this side"; the middle
            // third means "put them in a folder". The marker is drawn over the picture, so it
            // shows on every tile whatever its artwork.
            float side = v.getWidth() <= 0 ? 0.5f : event.getX() / v.getWidth();
            int zone = side < 0.33f ? 1 : side > 0.67f ? 2 : 0;
            switch (event.getAction()) {
                case android.view.DragEvent.ACTION_DRAG_STARTED:
                    return true;
                case android.view.DragEvent.ACTION_DRAG_ENTERED:
                case android.view.DragEvent.ACTION_DRAG_LOCATION:
                    if (!from.equals(key)) {
                        int shown = shownZone[0];
                        if (shown != zone) {
                            shownZone[0] = zone;
                            v.setForeground(dropMarker(zone));
                        }
                    }
                    return true;
                case android.view.DragEvent.ACTION_DRAG_EXITED:
                case android.view.DragEvent.ACTION_DRAG_ENDED:
                    shownZone[0] = -1;
                    v.setForeground(null);
                    return true;
                case android.view.DragEvent.ACTION_DROP:
                    shownZone[0] = -1;
                    v.setForeground(null);
                    // In a right-to-left layout the tile on the right comes first.
                    final boolean rtl = v.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                    // Rebuilding the grid removes this very tile, so it waits until the drag has finished.
                    cards.post(() -> {
                        try {
                            if (from.equals(key)) menu.run();
                            else if (zone == 1) moveTile(from, key, rtl);
                            else if (zone == 2) moveTile(from, key, !rtl);
                            else combineTiles(from, key);
                        } catch (RuntimeException ex) {
                            Diag.log(this, "Launcher drop failed (" + ex.getClass().getSimpleName() + ").");
                        }
                    });
                    return true;
                default:
                    return true;
            }
          } catch (RuntimeException ex) {
            Diag.log(this, "Launcher drag failed (" + ex.getClass().getSimpleName() + ").");
            return true;
          }
        });
    }

    private void moveTile(String from, String target, boolean after) {
        List<String> order = layoutOrder();
        if (!order.remove(from)) return;
        int index = order.indexOf(target);
        if (index < 0) return;
        order.add(after ? index + 1 : index, from);
        saveLayoutOrder(order);
        renderEntries();
    }

    private void combineTiles(String from, String target) {
        org.json.JSONObject folders = launcherJson("launcher_folders");
        // The result always sits where the tile that was dropped ON is; nothing jumps to the end.
        List<String> order = layoutOrder();
        if (from.startsWith("folder:") && target.startsWith("folder:")) {
            // Folder onto folder: pour the first into the second.
            String source = from.substring(7), into = target.substring(7);
            List<String> apps = folderApps(folders, into);
            for (String app : folderApps(folders, source)) if (!apps.contains(app)) apps.add(app);
            order.remove(from);
            saveLayoutOrder(order);
            folders.remove(source);
            preferences.edit().putString("launcher_folders", folders.toString()).apply();
            saveFolder(into, folders.optJSONObject(into).optString("name", ""), apps);
        } else if (target.startsWith("folder:")) {
            String id = target.substring(7);
            List<String> apps = folderApps(folders, id);
            if (!apps.contains(from)) apps.add(from);
            order.remove(from);
            saveLayoutOrder(order);
            saveFolder(id, folders.optJSONObject(id).optString("name", ""), apps);
        } else if (from.startsWith("folder:")) {
            // A folder dropped on an app: the app joins it, and the folder takes the app's place.
            String id = from.substring(7);
            List<String> apps = folderApps(folders, id);
            if (!apps.contains(target)) apps.add(target);
            order.remove(from);
            int at = order.indexOf(target);
            if (at >= 0) order.set(at, from); else order.add(from);
            saveLayoutOrder(order);
            saveFolder(id, folders.optJSONObject(id).optString("name", ""), apps);
        } else {
            String id = "f" + System.currentTimeMillis();
            List<String> apps = new ArrayList<>();
            apps.add(target); apps.add(from);
            order.remove(from);
            int at = order.indexOf(target);
            if (at >= 0) order.set(at, "folder:" + id); else order.add("folder:" + id);
            saveLayoutOrder(order);
            saveFolder(id, "", apps);
        }
        renderEntries();
    }

    /**
     * What is drawn over a tile while something is dragged across it, above its picture:
     * mode 0 = an outline (drop here to make or join a folder), 1 = a bar on the left edge,
     * 2 = a bar on the right edge (drop here to move the tile to that side).
     */
    private android.graphics.drawable.Drawable dropMarker(final int mode) {
        final android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setColor(CYAN);
        return new android.graphics.drawable.Drawable() {
            @Override public void draw(android.graphics.Canvas canvas) {
                android.graphics.Rect b = getBounds();
                if (mode == 0) {
                    float stroke = dp(4);
                    paint.setStyle(android.graphics.Paint.Style.STROKE);
                    paint.setStrokeWidth(stroke);
                    canvas.drawRoundRect(b.left + stroke / 2, b.top + stroke / 2, b.right - stroke / 2, b.bottom - stroke / 2,
                            dp(14), dp(14), paint);
                } else {
                    float width = dp(9);
                    paint.setStyle(android.graphics.Paint.Style.FILL);
                    float left = mode == 1 ? b.left : b.right - width;
                    canvas.drawRoundRect(left, b.top, left + width, b.bottom, width / 2, width / 2, paint);
                }
            }
            @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
            @Override public void setColorFilter(android.graphics.ColorFilter filter) { paint.setColorFilter(filter); }
            @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
        };
    }

    private int tileHeightFor(int columns) {
        int widthPx = getResources().getDisplayMetrics().widthPixels - dp(100);
        int tileWidth = Math.max(dp(55), widthPx / columns);
        return Math.max(dp(60), Math.round(tileWidth * 0.68f));
    }

    /** Fills an image view with the game's library artwork if there is any, otherwise the app's own icon. */
    private void loadAppPicture(ImageView picture, String packageName, int iconInset) {
        File art = thumbnailFile(packageName);
        if (art != null) {
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            artwork.execute(() -> {
                Bitmap bitmap = decodeThumbnail(art);
                picture.post(() -> { if (bitmap != null) picture.setImageBitmap(bitmap); });
            });
            return;
        }
        picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
        picture.setPadding(iconInset, iconInset, iconInset, iconInset);
        artwork.execute(() -> {
            android.graphics.drawable.Drawable icon = null;
            try { icon = getPackageManager().getApplicationIcon(packageName); }
            catch (PackageManager.NameNotFoundException | RuntimeException ignored) { }
            final android.graphics.drawable.Drawable loaded = icon;
            picture.post(() -> { if (loaded != null) picture.setImageDrawable(loaded); });
        });
    }

    private TextView tileTitle(String label, int columns) {
        TextView title = text("", Math.max(8, Math.min(14, 22 / columns + 7)), TEXT, true);
        title.setText(label);
        title.setSingleLine(true); title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setBackground(new GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, new int[]{0xF0000000, 0x00000000}));
        title.setPadding(dp(8), dp(14), dp(8), dp(5));
        return title;
    }

    /** A folder: up to four of its apps in a small grid, with its name and count underneath. */
    private View createFolderTile(String id, org.json.JSONObject folders, Map<String, AppItem> byPackage, int columns) {
        FrameLayout tile = new FrameLayout(this);
        tile.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        GradientDrawable background = rounded(SURFACE, 16);
        restStroke(background);
        tile.setBackground(background);
        tile.setClipToOutline(true);
        int tileHeight = tileHeightFor(columns);
        List<String> inside = new ArrayList<>();
        for (String app : folderApps(folders, id)) if (byPackage.containsKey(app)) inside.add(app);

        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        int gap = Math.max(dp(3), tileHeight / 24);
        grid.setPadding(gap * 2, gap * 2, gap * 2, gap * 2 + dp(22));
        for (int r = 0; r < 2; r++) {
            LinearLayout line = row(Gravity.CENTER);
            for (int c = 0; c < 2; c++) {
                int index = r * 2 + c;
                FrameLayout slot = new FrameLayout(this);
                slot.setBackground(rounded(SURFACE_ALT, 10));
                slot.setClipToOutline(true);
                if (index < inside.size()) {
                    ImageView picture = new ImageView(this);
                    loadAppPicture(picture, inside.get(index), gap);
                    slot.addView(picture, new FrameLayout.LayoutParams(-1, -1));
                }
                LinearLayout.LayoutParams slotParams = new LinearLayout.LayoutParams(0, -1, 1f);
                slotParams.setMargins(gap, gap, gap, gap);
                line.addView(slot, slotParams);
            }
            grid.addView(line, new LinearLayout.LayoutParams(-1, 0, 1f));
        }
        tile.addView(grid, new FrameLayout.LayoutParams(-1, tileHeight));
        tile.addView(tileTitle(folderName(folders, id) + "  ·  " + inside.size(), columns),
                new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));

        tile.setOnClickListener(v -> openFolder(id));
        attachSurfaceHighlight(tile, background);
        attachDrag(tile, "folder:" + id, background, () -> showFolderMenu(tile, id));
        return tile;
    }

    private View createAppTile(AppItem item, int columns) {
        FrameLayout tile = new FrameLayout(this);
        tile.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        GradientDrawable background = rounded(SURFACE_ALT, 16);
        restStroke(background);
        tile.setBackground(background);
        tile.setClipToOutline(true);
        int tileHeight = tileHeightFor(columns);
        ImageView picture = new ImageView(this);
        loadAppPicture(picture, item.packageName, Math.max(dp(8), tileHeight / 5));
        tile.addView(picture, new FrameLayout.LayoutParams(-1, tileHeight));
        tile.addView(tileTitle((item.shelved ? L.t("Shelved") + " · " : isFavorite(item.label) ? "★ " : "") + displayName(item), columns),
                new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        if (item.shelved) {
            // On the shelf: dimmed, and a tap offers to bring it back.
            picture.setAlpha(0.35f);
            tile.setOnClickListener(v -> unshelveApp(item));
            attachSurfaceHighlight(tile, background);
            attachDrag(tile, item.packageName, background, () -> unshelveApp(item));
            return tile;
        }
        tile.setOnClickListener(v -> launchApp(item));
        attachSurfaceHighlight(tile, background);
        attachDrag(tile, item.packageName, background, () -> showAppMenu(tile, item));
        return tile;
    }

    private void showFolderMenu(View anchor, String id) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(L.t("Open")).setOnMenuItemClickListener(m -> { openFolder(id); return true; });
        menu.getMenu().add(L.t("Rename")).setOnMenuItemClickListener(m -> { renameFolder(id, null); return true; });
        menu.getMenu().add(L.t("Remove this folder")).setOnMenuItemClickListener(m -> {
            saveFolder(id, "", null); // the apps go back to the grid
            renderEntries();
            return true;
        });
        menu.show();
    }

    private void renameFolder(String id, Runnable afterwards) {
        org.json.JSONObject folders = launcherJson("launcher_folders");
        org.json.JSONObject folder = folders.optJSONObject(id);
        if (folder == null) return;
        askText("Rename", folder.optString("name", ""), name -> {
            saveFolder(id, name, folderApps(launcherJson("launcher_folders"), id));
            renderEntries();
            if (afterwards != null) afterwards.run();
        });
    }

    /** The inside of a folder: its apps, each launchable, with ways to rename it or take apps out. */
    private void openFolder(String id) {
        org.json.JSONObject folders = launcherJson("launcher_folders");
        List<AppItem> all = launcherApps;
        if (folders.optJSONObject(id) == null || all == null) return;
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(4), dp(14), dp(4));
        AlertDialog[] holder = new AlertDialog[1];
        List<String> apps = folderApps(folders, id);
        for (AppItem item : all) {
            if (!apps.contains(item.packageName)) continue;
            LinearLayout line = row(Gravity.CENTER_VERTICAL);
            line.addView(appRow(item, v -> { if (holder[0] != null) holder[0].dismiss(); launchApp(item); }),
                    new LinearLayout.LayoutParams(0, -2, 1f));
            Button out = button("Take out", SURFACE_ALT);
            out.setTextSize(12);
            compactGlyph(out);
            out.setOnClickListener(v -> {
                removeFromFolder(item.packageName);
                renderEntries();
                if (holder[0] != null) holder[0].dismiss();
                openFolder(id);
            });
            LinearLayout.LayoutParams outParams = params(dp(96), dp(44));
            outParams.setMarginStart(dp(8)); outParams.topMargin = dp(8);
            line.addView(out, outParams);
            body.addView(line);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        holder[0] = new Dlg().setTitle(folderName(folders, id)).setView(scroll)
                .setNeutralButton("Rename", (d, w) -> renameFolder(id, () -> openFolder(id)))
                .setPositiveButton("Close", null).create();
        holder[0].show();
    }

    private void launchApp(AppItem item) {
        Intent launch = getPackageManager().getLaunchIntentForPackage(item.packageName);
        if (launch == null) { L.toast(this, "This installed app has no launch screen.", Toast.LENGTH_LONG); return; }
        try {
            org.json.JSONObject recent = launcherJson("launcher_recent");
            recent.put(item.packageName, System.currentTimeMillis());
            preferences.edit().putString("launcher_recent", recent.toString()).apply();
        } catch (org.json.JSONException ignored) { }
        if (item.packageName.equals(getPackageName())) return; // already here
        applyProfileFor(item.packageName);
        beginPlaySession(item.packageName);
        try { startActivity(launch); }
        catch (ActivityNotFoundException | SecurityException ex) {
            L.toast(this, "Android could not launch this app.", Toast.LENGTH_LONG);
        }
    }

    private void showAppMenu(View anchor, AppItem item) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(L.t("Launch")).setOnMenuItemClickListener(m -> { launchApp(item); return true; });
        menu.getMenu().add(L.t(isFavorite(item.label) ? "Remove favorite" : "Add favorite"))
                .setOnMenuItemClickListener(m -> { toggleFavorite(item.label); return true; });
        menu.getMenu().add(L.t("Rename")).setOnMenuItemClickListener(m -> {
            askText("Rename", displayName(item), name -> {
                org.json.JSONObject names = launcherJson("launcher_names");
                try {
                    // An empty name, or the app's own, puts the original back.
                    if (name.isEmpty() || name.equals(item.label)) names.remove(item.packageName);
                    else names.put(item.packageName, name);
                } catch (org.json.JSONException ignored) { }
                preferences.edit().putString("launcher_names", names.toString()).apply();
                renderEntries();
            });
            return true;
        });
        // Performance profile for this one game, applied when it is opened from here.
        if (preferences.getBoolean("advanced_connected_once", false)) {
            android.view.SubMenu profiles = menu.getMenu().addSubMenu(L.t("Performance profile"));
            String chosen = launcherJson("launcher_profiles").optString(item.packageName, "Default");
            for (String profile : PROFILE_NAMES) {
                profiles.add((profile.equals(chosen) ? "✓ " : "") + L.t(profile)).setOnMenuItemClickListener(m -> {
                    org.json.JSONObject saved = launcherJson("launcher_profiles");
                    try {
                        if (profile.equals("Default")) saved.remove(item.packageName);
                        else saved.put(item.packageName, profile);
                    } catch (org.json.JSONException ignored) { }
                    preferences.edit().putString("launcher_profiles", saved.toString()).apply();
                    return true;
                });
            }
        }
        android.view.SubMenu moveTo = menu.getMenu().addSubMenu(L.t("Move to"));
        String current = categoryOf(item);
        for (String category : new String[]{"Games", "Apps", "Tools"}) {
            moveTo.add((category.equals(current) ? "✓ " : "") + L.t(category)).setOnMenuItemClickListener(m -> {
                org.json.JSONObject categories = launcherJson("launcher_category");
                try { categories.put(item.packageName, category); } catch (org.json.JSONException ignored) { }
                preferences.edit().putString("launcher_category", categories.toString()).apply();
                renderEntries();
                return true;
            });
        }
        android.view.SubMenu addTo = menu.getMenu().addSubMenu(L.t("Add to a tab"));
        for (String tab : tabNames()) {
            boolean inside = tabMembers(tab).contains(item.packageName);
            addTo.add((inside ? "✓ " : "") + tab).setOnMenuItemClickListener(m -> {
                Set<String> members = tabMembers(tab);
                if (!members.remove(item.packageName)) members.add(item.packageName);
                saveTab(tab, members);
                renderEntries();
                return true;
            });
        }
        addTo.add(L.t("+ New tab")).setOnMenuItemClickListener(m -> {
            askText("New tab", "", name -> {
                if (name.isEmpty() || isBuiltInTab(name)) return;
                Set<String> members = tabMembers(name);
                members.add(item.packageName);
                saveTab(name, members);
                renderEntries();
            });
            return true;
        });
        // What the app has learned about this game's battery use: a quiet line, never a pop-up.
        String left = playLeft(item.packageName);
        if (!left.isEmpty()) menu.getMenu().add(left).setEnabled(false);
        if (!item.system && !item.packageName.equals(getPackageName()))
            menu.getMenu().add(L.t("Shelve (free the space, keep the save)")).setOnMenuItemClickListener(m -> { shelveApp(item); return true; });
        menu.getMenu().add(L.t("Hide from the launcher")).setOnMenuItemClickListener(m -> {
            Set<String> hidden = hiddenApps();
            hidden.add(item.packageName);
            preferences.edit().putStringSet("launcher_hidden", hidden).apply();
            L.toast(this, "Hidden. You can bring it back from Settings.", Toast.LENGTH_LONG);
            renderEntries();
            return true;
        });
        menu.getMenu().add(L.t("App info")).setOnMenuItemClickListener(m -> {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + item.packageName)));
            } catch (ActivityNotFoundException | SecurityException ex) {
                L.toast(this, "Android could not open this screen.", Toast.LENGTH_LONG);
            }
            return true;
        });
        if (!item.system && !item.packageName.equals(getPackageName())) menu.getMenu().add(L.t("Uninstall")).setOnMenuItemClickListener(m -> {
            uninstallApp(item.packageName, displayName(item), null);
            return true;
        });
        menu.show();
    }

    /** Hidden apps live here, out of the way: Settings opens this list to bring one back. */
    private void openHiddenApps() {
        Set<String> hidden = hiddenApps();
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(4), dp(14), dp(4));
        AlertDialog[] holder = new AlertDialog[1];
        List<AppItem> all = launcherApps;
        int count = 0;
        for (AppItem item : all == null ? new ArrayList<AppItem>() : all) {
            if (!hidden.contains(item.packageName)) continue;
            count++;
            // Pressing the app opens it; "Show again" brings it back to the launcher.
            LinearLayout line = row(Gravity.CENTER_VERTICAL);
            line.addView(appRow(item, v -> { if (holder[0] != null) holder[0].dismiss(); launchApp(item); }),
                    new LinearLayout.LayoutParams(0, -2, 1f));
            Button unhide = button("Show again", SURFACE_ALT);
            unhide.setTextSize(12);
            compactGlyph(unhide);
            unhide.setOnClickListener(v -> {
                Set<String> now = hiddenApps();
                now.remove(item.packageName);
                preferences.edit().putStringSet("launcher_hidden", now).apply();
                renderEntries();
                if (holder[0] != null) holder[0].dismiss();
                openHiddenApps();
            });
            LinearLayout.LayoutParams unhideParams = params(dp(110), dp(44));
            unhideParams.setMarginStart(dp(8)); unhideParams.topMargin = dp(8);
            line.addView(unhide, unhideParams);
            body.addView(line);
        }
        body.addView(hint(count == 0 ? (all == null ? "Open launcher mode once first, then come back here."
                : "No apps are hidden.") : "Press an app to open it. \"Show again\" puts it back in the launcher."), 0);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        holder[0] = new Dlg().setTitle("Hidden apps").setView(scroll).setPositiveButton("Close", null).create();
        holder[0].show();
    }

    /** A list row with the app's picture, used wherever the owner picks a game. */
    private View appRow(AppItem item, View.OnClickListener action) {
        LinearLayout line = row(Gravity.CENTER_VERTICAL);
        line.setPadding(dp(8), dp(6), dp(12), dp(6));
        GradientDrawable background = outlined(SURFACE, STROKE, 14);
        line.setBackground(background);
        ImageView picture = new ImageView(this);
        picture.setBackground(rounded(SURFACE_ALT, 10));
        picture.setClipToOutline(true);
        loadAppPicture(picture, item.packageName, dp(4));
        line.addView(picture, params(dp(92), dp(60)));
        TextView name = text("", 15, TEXT, true);
        name.setText(displayName(item));
        name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(0, -2, 1f);
        nameParams.setMarginStart(dp(14));
        line.addView(name, nameParams);
        line.setOnClickListener(action);
        attachSurfaceHighlight(line, background);
        LinearLayout.LayoutParams p = params(-1, -2);
        p.topMargin = dp(8);
        line.setLayoutParams(p);
        return line;
    }


    // ---- New since last visit ----------------------------------------------------------

    /** The day (yyyy-MM-dd) of the visit before this one; releases dated on or after it count as new. */
    private String newSince = "";

    private void recordVisit() {
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new java.util.Date());
        String current = preferences.getString("visit_day", "");
        String previous = preferences.getString("visit_day_previous", "");
        if (!today.equals(current)) {
            if (!current.isEmpty()) previous = current;
            preferences.edit().putString("visit_day", today).putString("visit_day_previous", previous).apply();
        }
        if (previous.isEmpty()) {
            // First ever visit: show the last two weeks.
            previous = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
                    .format(new java.util.Date(System.currentTimeMillis() - 14L * 24L * 60L * 60L * 1000L));
        }
        newSince = previous;
    }

    private boolean isNewSinceVisit(GameGroup group) {
        for (CatalogEntry entry : group.releases) {
            String date = entry.updatedAt == null ? "" : entry.updatedAt.trim();
            if (date.length() >= 10 && date.substring(0, 10).matches("\\d{4}-\\d{2}-\\d{2}")
                    && date.substring(0, 10).compareTo(newSince) >= 0) return true;
        }
        return false;
    }

    // ---- Trailers ----------------------------------------------------------------------

    private static final Pattern VIDEO_ID = Pattern.compile("\"videoId\":\"([A-Za-z0-9_-]{11})\"");

    /**
     * Puts the game's trailer where the big picture is. The trailer is found by searching
     * YouTube for the game's name; if anything fails the picture simply stays.
     */
    private android.webkit.WebView attachTrailer(FrameLayout stage, String gameName) {
        if (!preferences.getBoolean("show_trailers", true) || gameName == null || gameName.trim().isEmpty()) return null;
        final android.webkit.WebView player;
        try {
            player = new android.webkit.WebView(this);
        } catch (RuntimeException ex) {
            Diag.log(this, "Trailer: no web view on this headset (" + ex.getClass().getSimpleName() + ").");
            return null;
        }
        player.setBackgroundColor(Color.BLACK);
        player.setVisibility(View.INVISIBLE);
        android.webkit.WebSettings settings = player.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setDomStorageEnabled(true);
        player.setWebChromeClient(new android.webkit.WebChromeClient());
        stage.addView(player, new FrameLayout.LayoutParams(-1, -1));
        new Thread(() -> {
            String id = null;
            try {
                String query = java.net.URLEncoder.encode(gameName.trim() + " VR trailer", "UTF-8");
                HttpURLConnection connection = (HttpURLConnection)
                        new java.net.URL("https://www.youtube.com/results?search_query=" + query).openConnection();
                connection.setConnectTimeout(10000);
                connection.setReadTimeout(12000);
                connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36");
                connection.setRequestProperty("Accept-Language", "en");
                connection.setRequestProperty("Cookie", "CONSENT=YES+1; SOCS=CAI");
                try (InputStream input = connection.getInputStream()) {
                    java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
                    byte[] buffer = new byte[32 * 1024]; int count;
                    while ((count = input.read(buffer)) != -1 && bytes.size() < 3 * 1024 * 1024) bytes.write(buffer, 0, count);
                    Matcher match = VIDEO_ID.matcher(new String(bytes.toByteArray(), StandardCharsets.UTF_8));
                    if (match.find()) id = match.group(1);
                } finally { connection.disconnect(); }
            } catch (IOException | RuntimeException ex) {
                Diag.log(this, "Trailer search failed (" + ex.getClass().getSimpleName() + ").");
            }
            final String videoId = id;
            runOnUiThread(() -> {
                if (videoId == null || isFinishing() || isDestroyed() || player.getParent() == null) return;
                String page = "<html><body style='margin:0;background:#000'>"
                        + "<iframe width='100%' height='100%' frameborder='0' allow='autoplay; encrypted-media' allowfullscreen "
                        + "src='https://www.youtube-nocookie.com/embed/" + videoId + "?autoplay=1&playsinline=1&rel=0'></iframe>"
                        + "</body></html>";
                try {
                    player.loadDataWithBaseURL("https://www.youtube-nocookie.com/", page, "text/html", "UTF-8", null);
                    player.setVisibility(View.VISIBLE);
                    Diag.log(this, "Trailer found and loaded.");
                } catch (RuntimeException ex) {
                    Diag.log(this, "Trailer could not be shown (" + ex.getClass().getSimpleName() + ").");
                }
            });
        }, "AetherForgeTrailer").start();
        return player;
    }

    // ---- Advanced mode (ADB from inside the headset) ---------------------------------------

    private static final String SAVE_PATTERNS = "-path '*SaveGames*' -o -iname '*.sav' -o -iname '*.save'"
            + " -o -iname '*playerprefs*.xml' -o -iname '*save*.json' -o -iname '*save*.dat'";
    private static final String SAVE_ROOT = "/sdcard/AetherForge/Saves";
    private final java.util.concurrent.ExecutorService adbWork = java.util.concurrent.Executors.newSingleThreadExecutor();

    private interface AdbResult { void done(String output, String error); }

    /** Runs a shell command with ADB's privileges off the main thread and reports back on it. */
    private void adb(String command, int timeoutSeconds, AdbResult result) {
        adbWork.execute(() -> {
            String output = null, error = null;
            try {
                output = AdbClient.shell(getApplicationContext(), command, timeoutSeconds, 45);
                preferences.edit().putBoolean("advanced_connected_once", true).apply();
            } catch (AdbClient.ApprovalNeeded ex) {
                error = "The headset is asking you to allow this app. Put it on, tick \"Always allow\", press Allow, then try again.";
            } catch (AdbClient.SetupNeeded ex) {
                error = "waiting".equals(ex.reason)
                        ? "The headset is asking to allow wireless debugging. Put it on, choose \"Always allow on this network\", press Allow, then try again."
                        : "key".equals(ex.reason)
                        ? "This app has not been approved on this headset yet. Do the one-time setup below."
                        : "Advanced mode is not switched on. Follow the one-time setup below.";
            } catch (java.net.ConnectException ex) {
                error = "Advanced mode is not switched on. Follow the one-time setup below.";
            } catch (IOException | RuntimeException ex) {
                error = "The command could not be run (" + ex.getClass().getSimpleName() + ").";
                Diag.log(this, "Advanced mode command failed (" + ex.getClass().getSimpleName() + ").");
            }
            final String finalOutput = output, finalError = error;
            if (error == null && AdbClient.consumeJustApproved()) checkApprovedForGood();
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                refreshWrench();
                result.done(finalOutput, finalError);
            });
        });
    }

    /**
     * At start-up. If advanced mode can be reached without the headset showing anything,
     * reconnect quietly. If the headset was restarted, it cannot: switching it back on makes
     * the headset show its own "allow wireless debugging" window, so the app first explains
     * that on one screen and lets the wearer choose. It never opens that window unasked.
     */
    private void resumeAdvancedMode() {
        adbWork.execute(() -> {
            boolean ready = AdbClient.reachableWithoutPrompt(getApplicationContext());
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                // Not reachable means the headset was restarted. With "switch on when the app
                // starts" ticked (the default) the app asks the headset to turn wireless debugging
                // back on, which shows the headset's allow window. With it unticked nothing
                // happens until the owner presses Connect behind the wrench button.
                // Put back any power settings left changed by a download that was cut short.
                if (ready && !TransferKeepAliveService.hasSavedWork(this))
                    new Thread(() -> PowerFailsafe.end(getApplicationContext()), "AetherForgeFailsafeTidy").start();
                boolean switchOn = preferences.getBoolean("advanced_auto_start", true) && AdbClient.canEnableWireless(this);
                if ((ready || switchOn) && !AdbClient.broken(getApplicationContext())) adb("echo ok", 8, (output, error) -> {
                    if (error != null) return;
                    applyPerformance(false);
                    // A restart turns the wear sensor back on: put Stay awake back if it was on.
                    if (preferences.getBoolean("adv_sensor_off", false))
                        adb("am broadcast -a com.oculus.vrpowermanager.prox_close", 10, (o, e) -> { });
                });
                tidyAfterBoot(0);
            });
        });
    }

    private void tidyAfterBoot(int attempt) {
        if (!preferences.getBoolean("launch_after_boot", true) || android.os.SystemClock.elapsedRealtime() > 6L * 60L * 1000L || attempt > 8) return;
        adbWork.execute(() -> {
            boolean done = false;
            try {
                if (AdbClient.reachableWithoutPrompt(getApplicationContext())) {
                    AdbClient.shell(getApplicationContext(), "am force-stop com.oculus.store", 10, 5);
                    done = true;
                }
            } catch (IOException | RuntimeException ignored) { }
            if (!done) getWindow().getDecorView().postDelayed(() -> { if (!isFinishing() && !isDestroyed()) tidyAfterBoot(attempt + 1); }, 15000);
        });
    }

    private EditText inputBox(String hintText, boolean monospace) {
        EditText box = new EditText(this);
        box.setSingleLine(true);
        box.setTextSize(15);
        box.setHint(L.t(hintText));
        box.setHintTextColor(MUTED);
        box.setTextColor(TEXT);
        if (monospace) box.setTypeface(android.graphics.Typeface.MONOSPACE);
        box.setPadding(dp(14), dp(8), dp(14), dp(8));
        box.setBackground(outlined(SURFACE, STROKE, 14));
        LinearLayout.LayoutParams p = params(-1, dp(48));
        p.topMargin = dp(8);
        box.setLayoutParams(p);
        return box;
    }

    private void openAdvanced() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(4), dp(14), dp(4));
        if (AdbClient.broken(this)) body.addView(text("Advanced mode needs fixing.", 15, ORANGE, true));
        body.addView(hint("Advanced mode gives this app the same powers as a PC connected with ADB. It needs a one-time setup from a computer (the setup helper does it for you) and does nothing until then."));

        LinearLayout connection = settingsCard(body, "Connection");
        TextView status = text("Checking…", 15, TEXT, true);
        connection.addView(status);
        // Everything below the connection card stays greyed out until the connection works.
        final List<View> gated = new ArrayList<>();
        Runnable check = () -> {
            status.setText(L.t("Checking…"));
            adb("echo ok", 8, (output, error) -> {
                status.setText(L.t(error == null ? "Connected. Advanced mode is working." : error));
                status.setTextColor(error == null ? GREEN : TEXT);
                for (View card : gated) setEnabledDeep(card, error == null);
            });
        };
        connection.addView(settingsButton("Connect / check again", v -> check.run()));
        boolean canReconnect = AdbClient.canEnableWireless(this);
        TextView restart = text(canReconnect
                ? "After a headset restart: reconnects by itself. The headset may ask once to allow wireless debugging."
                : "After a headset restart: needs the computer again, until the one-time setup below is done.", 13, canReconnect ? GREEN : MUTED, true);
        LinearLayout.LayoutParams restartParams = params(-1, -2); restartParams.topMargin = dp(8);
        connection.addView(restart, restartParams);
        connection.addView(toggle("Switch advanced mode on when the app starts",
                preferences.getBoolean("advanced_auto_start", true),
                checked -> preferences.edit().putBoolean("advanced_auto_start", checked).apply()));
        connection.addView(hint("After a headset restart, opening this app makes the headset show its \"allow wireless debugging\" window straight away. Untick this to switch it on yourself with Connect."));
        // The setup helpers set up the official app only, so a custom build shows just the ADB way.
        if (BuildConfig.OFFICIAL) connection.addView(hint("Easiest: the setup helper (once, from a computer)\n"
                + "1. On a computer, download AetherForge-…-with-setup.zip from github.com/kanzann/AetherForge/releases and unzip it.\n"
                + "2. Turn on developer mode for the headset and plug it into the computer.\n"
                + "3. Run the helper: Setup-Windows.bat on Windows, Setup-Mac.command on Mac (right-click, then Open), or Setup-Mac-Linux.sh on Linux.\n"
                + "4. When the helper says so, press Connect here, put the headset on and allow the request, ticking \"Always allow\"."));
        connection.addView(hint((BuildConfig.OFFICIAL ? "Or by hand, if you already use ADB:" : "One-time setup with a computer and ADB:")
                + "\nadb shell pm grant " + getPackageName() + " android.permission.WRITE_SECURE_SETTINGS"
                + "\nadb tcpip 5555"
                + "\n" + "Then press Connect here and allow the request, ticking \"Always allow\"."));

        LinearLayout performance = settingsCard(body, "Performance and overclocking");
        performance.addView(hint("Applied at once, and again every time this app starts. Everything here resets when the headset restarts. Higher settings mean more heat and less battery, and the headset may ignore some of them."));
        addTweak(performance, "Refresh rate (Hz)", "perf_refresh",
                new String[]{"Default", "72", "90", "120"}, new String[]{"", "72", "90", "120"});
        addTweak(performance, "Render resolution", "perf_texture",
                new String[]{"Default", "Low", "High", "Very high", "Max"},
                new String[]{"", "1440x1584", "2048x2253", "2560x2816", "3072x3379"});
        addTweak(performance, "Processor speed level", "perf_cpu",
                new String[]{"Default", "2", "3", "4", "5"}, new String[]{"", "2", "3", "4", "5"});
        addTweak(performance, "Graphics speed level", "perf_gpu",
                new String[]{"Default", "2", "3", "4", "5"}, new String[]{"", "2", "3", "4", "5"});
        addTweak(performance, "Edge detail reduction (foveation)", "perf_ffr",
                new String[]{"Default", "Off", "Low", "Medium", "High"}, new String[]{"", "0", "1", "2", "3"});
        final AlertDialog[] holder = new AlertDialog[1];
        performance.addView(settingsButton("Reset all to default", v -> {
            preferences.edit().remove("perf_refresh").remove("perf_texture").remove("perf_cpu")
                    .remove("perf_gpu").remove("perf_ffr").apply();
            applyPerformance(true);
            if (holder[0] != null) holder[0].dismiss();
            openAdvanced();
        }));

        gated.add(captureCard(body));
        gated.add(behaviourCard(body));
        gated.add(appsCard(body));
        gated.add(deviceCard(body));

        LinearLayout saves = settingsCard(body, "Game saves");
        saves.addView(hint("Keep up to three saves per game and switch between them, or bring in a save file you downloaded."));
        saves.addView(settingsButton("Manage game saves", v -> openSavePicker()));
        saves.addView(settingsButton("Back up every game's saves now", v -> backupAllSaves()));
        saves.addView(settingsButton("Storage map: what is using space", v -> openStorageMap()));

        LinearLayout console = settingsCard(body, "Command console");
        console.addView(hint("Type any ADB shell command. You can leave \"adb shell\" off the front."));
        EditText input = inputBox("Command", true);
        console.addView(input);
        TextView outputView = new TextView(this);
        outputView.setTextSize(13);
        outputView.setTextColor(TEXT);
        outputView.setTypeface(android.graphics.Typeface.MONOSPACE);
        outputView.setTextIsSelectable(true);
        outputView.setTextDirection(View.TEXT_DIRECTION_LTR);
        outputView.setPadding(dp(12), dp(10), dp(12), dp(10));
        outputView.setBackground(rounded(BACKGROUND, 12));
        outputView.setVisibility(View.GONE);
        String[][] presets = new String[][]{
                {"Battery level", "dumpsys battery | grep -E 'level|temperature|status'"},
                {"Free storage", "df -h /sdcard"},
                {"Headset model and system version", "getprop ro.product.model; getprop ro.build.display.id; getprop ro.build.version.release"},
                {"Wi-Fi address", "ip -f inet addr show wlan0"},
                {"List my installed apps", "pm list packages -3"},
                {"Memory in use", "cat /proc/meminfo | head -3"},
                {"Hottest running apps", "top -b -n 1 -m 8"},
                {"Take a screenshot", "screencap -p /sdcard/Oculus/Screenshots/aetherforge_$(date +%s).png && echo saved"},
                {"Turn the proximity sensor off", "am broadcast -a com.oculus.vrpowermanager.prox_close"},
                {"Turn the proximity sensor back on", "am broadcast -a com.oculus.vrpowermanager.automation_disable"},
                {"Close background apps", "am kill-all && echo done"},
                {"Show current performance tweaks", "getprop | grep debug.oculus"},
                {"Restart the headset", "reboot"}};
        Runnable run = () -> {
            String command = input.getText().toString().trim()
                    .replaceFirst("^adb\\s+shell\\s+", "").replaceFirst("^adb\\s+", "");
            if (command.isEmpty()) return;
            outputView.setVisibility(View.VISIBLE);
            outputView.setText(L.t("Running…"));
            adb(command, 60, (output, error) -> outputView.setText(error != null ? L.t(error)
                    : output.trim().isEmpty() ? L.t("(finished, nothing printed)") : output.trim()));
        };
        console.addView(settingsButton("Run", v -> {
            // Remember the last dozen commands for the History list.
            String typed = input.getText().toString().trim();
            if (!typed.isEmpty()) {
                try {
                    org.json.JSONArray old = new org.json.JSONArray(preferences.getString("console_history", "[]"));
                    org.json.JSONArray updated = new org.json.JSONArray();
                    updated.put(typed);
                    for (int i = 0; i < old.length() && updated.length() < 12; i++)
                        if (!typed.equals(old.optString(i))) updated.put(old.optString(i));
                    preferences.edit().putString("console_history", updated.toString()).apply();
                } catch (org.json.JSONException ignored) { }
            }
            run.run();
        }));
        console.addView(settingsButton("History", v -> {
            PopupMenu menu = new PopupMenu(this, v);
            try {
                org.json.JSONArray history = new org.json.JSONArray(preferences.getString("console_history", "[]"));
                for (int i = 0; i < history.length(); i++) {
                    final String past = history.optString(i);
                    menu.getMenu().add(past).setOnMenuItemClickListener(item -> { input.setText(past); return true; });
                }
                if (history.length() == 0) menu.getMenu().add(L.t("Nothing yet")).setEnabled(false);
            } catch (org.json.JSONException ignored) { }
            menu.show();
        }));
        console.addView(settingsButton("Common commands", v -> {
            PopupMenu menu = new PopupMenu(this, v);
            for (String[] preset : presets)
                menu.getMenu().add(L.t(preset[0])).setOnMenuItemClickListener(item -> { input.setText(preset[1]); return true; });
            menu.show();
        }));
        LinearLayout.LayoutParams outputParams = params(-1, -2);
        outputParams.topMargin = dp(10);
        console.addView(outputView, outputParams);

        gated.add(performance); gated.add(saves); gated.add(console);
        for (View card : gated) setEnabledDeep(card, false);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        holder[0] = new Dlg().setTitle("Advanced mode").setView(scroll).setPositiveButton("Close", null).create();
        holder[0].show();
        check.run();
    }

    /** Greys out a whole panel and makes everything in it unclickable, or brings it back. */
    private void setEnabledDeep(View view, boolean enabled) {
        view.setEnabled(enabled);
        view.setAlpha(enabled ? 1f : 0.38f);
        setChildrenEnabled(view, enabled);
    }

    private void setChildrenEnabled(View view, boolean enabled) {
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            child.setEnabled(enabled);
            if (child.isClickable() || child instanceof EditText) child.setFocusable(enabled);
            setChildrenEnabled(child, enabled);
        }
    }

    private void addTweak(LinearLayout card, String label, String pref, String[] labels, String[] values) {
        TextView name = text(label, 15, TEXT, false);
        LinearLayout.LayoutParams nameParams = params(-1, -2); nameParams.topMargin = dp(10);
        card.addView(name, nameParams);
        String saved = preferences.getString(pref, "");
        int selected = 0;
        for (int i = 0; i < values.length; i++) if (values[i].equals(saved)) selected = i;
        card.addView(choice(labels, selected, position -> {
            preferences.edit().putString(pref, values[position]).apply();
            applyPerformance(true);
        }));
    }

    /** Sends every saved performance choice to the headset. An empty value clears that tweak. */
    private void applyPerformance(boolean report) { applyPerformance(report, report); }

    /** {@code force} sends the values even when every one is at its default (to clear earlier tweaks). */
    private void applyPerformance(boolean report, boolean force) {
        String refresh = preferences.getString("perf_refresh", ""), texture = preferences.getString("perf_texture", "");
        String cpu = preferences.getString("perf_cpu", ""), gpu = preferences.getString("perf_gpu", "");
        String ffr = preferences.getString("perf_ffr", ""), capture = preferences.getString("perf_capture", "");
        String bitrate = preferences.getString("perf_bitrate", ""), fullRate = preferences.getString("perf_fullrate", "");
        String guardian = preferences.getString("perf_guardian", ""), dynamic = preferences.getString("perf_dynffr", "");
        String chroma = preferences.getString("perf_chroma", "");
        if (!force && (refresh + texture + cpu + gpu + ffr + capture + bitrate + fullRate + guardian + dynamic + chroma).isEmpty()) return;
        String width = "", height = "", captureWidth = "", captureHeight = "";
        if (texture.matches("\\d+x\\d+")) { width = texture.split("x")[0]; height = texture.split("x")[1]; }
        if (capture.matches("\\d+x\\d+")) { captureWidth = capture.split("x")[0]; captureHeight = capture.split("x")[1]; }
        String command = prop("debug.oculus.refreshRate", refresh) + prop("debug.oculus.textureWidth", width)
                + prop("debug.oculus.textureHeight", height) + prop("debug.oculus.cpuLevel", cpu)
                + prop("debug.oculus.gpuLevel", gpu) + prop("debug.oculus.foveation.level", ffr)
                + prop("debug.oculus.capture.width", captureWidth) + prop("debug.oculus.capture.height", captureHeight)
                + prop("debug.oculus.capture.bitrate", bitrate) + prop("debug.oculus.fullRateCapture", fullRate)
                + prop("debug.oculus.foveation.dynamic", dynamic) + prop("debug.oculus.forceChroma", chroma)
                + prop("debug.oculus.guardian_pause", guardian.isEmpty() ? "0" : guardian) + "echo applied";
        adb(command, 10, (output, error) -> {
            if (report) L.toast(this, error != null ? error : "Applied.", Toast.LENGTH_SHORT);
        });
    }

    private static String prop(String name, String value) {
        return "setprop " + name + " \"" + (value.matches("[0-9]*") ? value : "") + "\"; ";
    }

    // ---- Game saves --------------------------------------------------------------------

    /** A searchable list of the owner's installed apps, each with its picture. */
    private void pickApp(String title, java.util.function.Consumer<AppItem> onPicked) {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(4), dp(14), dp(4));
        EditText filter = inputBox("Search your apps", false);
        body.addView(filter);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        body.addView(list);
        list.addView(text("Loading your apps…", 15, MUTED, false));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        AlertDialog dialog = new Dlg().setTitle(title).setView(scroll).setPositiveButton("Close", null).create();
        dialog.show();
        new Thread(() -> {
            List<AppItem> apps = new ArrayList<>();
            try {
                PackageManager manager = getPackageManager();
                for (ApplicationInfo info : manager.getInstalledApplications(0)) {
                    if ((info.flags & ApplicationInfo.FLAG_SYSTEM) != 0 || info.packageName.equals(getPackageName())) continue;
                    AppItem item = new AppItem();
                    item.packageName = info.packageName;
                    item.label = String.valueOf(info.loadLabel(manager));
                    apps.add(item);
                }
            } catch (RuntimeException ignored) { }
            apps.sort((a, b) -> a.label.compareToIgnoreCase(b.label));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Runnable show = () -> {
                    list.removeAllViews();
                    String query = filter.getText().toString().trim().toLowerCase(Locale.ROOT);
                    for (AppItem item : apps) {
                        if (!query.isEmpty() && !item.label.toLowerCase(Locale.ROOT).contains(query)) continue;
                        list.addView(appRow(item, v -> { dialog.dismiss(); onPicked.accept(item); }));
                    }
                };
                filter.addTextChangedListener(new TextWatcher() {
                    @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
                    @Override public void onTextChanged(CharSequence s, int start, int before, int count) { show.run(); }
                    @Override public void afterTextChanged(Editable s) { }
                });
                show.run();
            });
        }, "AetherForgeAppPicker").start();
    }

    private void openSavePicker() { pickApp("Choose a game", this::openSaveManager); }

    // ---- More advanced-mode panels -------------------------------------------------------

    /** A plain window showing what a command printed. */
    private void showOutput(String title, String command, int timeoutSeconds) {
        TextView view = new TextView(this);
        view.setTextSize(13);
        view.setTextColor(TEXT);
        view.setTypeface(android.graphics.Typeface.MONOSPACE);
        view.setTextIsSelectable(true);
        view.setTextDirection(View.TEXT_DIRECTION_LTR);
        view.setPadding(dp(18), dp(10), dp(18), dp(10));
        view.setText(L.t("Working…"));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(view);
        new Dlg().setTitle(title).setView(scroll).setPositiveButton("Close", null).show();
        adb(command, timeoutSeconds, (output, error) -> view.setText(error != null ? L.t(error)
                : output.trim().isEmpty() ? L.t("(finished, nothing printed)") : output.trim()));
    }

    private void confirmCommand(String title, String message, String command, String doneMessage) {
        new Dlg().setTitle(title).setMessage(message).setNegativeButton("Cancel", null)
                .setPositiveButton("OK", (d, w) -> adb(command, 60, (output, error) ->
                        L.toast(this, error != null ? error : doneMessage, Toast.LENGTH_LONG))).show();
    }

    private LinearLayout captureCard(LinearLayout body) {
        LinearLayout card = settingsCard(body, "Recording and casting");
        card.addView(hint("How videos and casts are captured. Higher settings make bigger files and can lower game performance."));
        addTweak(card, "Recording size", "perf_capture",
                new String[]{"Default", "720p", "1080p", "1440p"}, new String[]{"", "1280x720", "1920x1080", "2560x1440"});
        addTweak(card, "Recording quality (bitrate)", "perf_bitrate",
                new String[]{"Default", "Low", "Medium", "High", "Max"},
                new String[]{"", "5000000", "10000000", "20000000", "40000000"});
        addTweak(card, "Smooth recording (full frame rate)", "perf_fullrate",
                new String[]{"Default", "On"}, new String[]{"", "1"});
        return card;
    }

    private LinearLayout behaviourCard(LinearLayout body) {
        LinearLayout card = settingsCard(body, "Headset behaviour");
        card.addView(hint("These last until the headset restarts, or until you switch them back."));
        addTweak(card, "Boundary (Guardian)", "perf_guardian", new String[]{"Normal", "Paused"}, new String[]{"", "1"});
        addTweak(card, "Automatic edge detail (dynamic foveation)", "perf_dynffr",
                new String[]{"Default", "Off", "On"}, new String[]{"", "0", "1"});
        addTweak(card, "Colour fringing fix (chromatic aberration)", "perf_chroma",
                new String[]{"Default", "Off", "On"}, new String[]{"", "0", "1"});
        TextView sensorLabel = text("Wear sensor", 15, TEXT, false);
        LinearLayout.LayoutParams labelParams = params(-1, -2); labelParams.topMargin = dp(10);
        card.addView(sensorLabel, labelParams);
        card.addView(choice(new String[]{"Normal", "Always act as worn"},
                preferences.getBoolean("adv_sensor_off", false) ? 1 : 0, position -> {
                    preferences.edit().putBoolean("adv_sensor_off", position == 1).apply();
                    adb("am broadcast -a com.oculus.vrpowermanager." + (position == 1 ? "prox_close" : "automation_disable"), 10,
                            (output, error) -> L.toast(this, error != null ? error : "Applied.", Toast.LENGTH_SHORT));
                }));
        TextView awakeLabel = text("Screen while plugged in", 15, TEXT, false);
        LinearLayout.LayoutParams awakeParams = params(-1, -2); awakeParams.topMargin = dp(10);
        card.addView(awakeLabel, awakeParams);
        card.addView(choice(new String[]{"Normal", "Stay awake"},
                preferences.getBoolean("adv_stay_awake", false) ? 1 : 0, position -> {
                    preferences.edit().putBoolean("adv_stay_awake", position == 1).apply();
                    adb("svc power stayon " + (position == 1 ? "true" : "false"), 10,
                            (output, error) -> L.toast(this, error != null ? error : "Applied.", Toast.LENGTH_SHORT));
                }));
        return card;
    }

    private LinearLayout appsCard(LinearLayout body) {
        LinearLayout card = settingsCard(body, "Apps");
        card.addView(toggle("Install without the confirmation window", preferences.getBoolean("silent_install", true),
                checked -> preferences.edit().putBoolean("silent_install", checked).apply()));
        card.addView(hint("While advanced mode is on, games install straight away with no \"Install?\" window. If that ever fails, the normal installer is used."));
        card.addView(toggle("Back up saves automatically", preferences.getBoolean("auto_save_backup", true),
                checked -> preferences.edit().putBoolean("auto_save_backup", checked).apply()));
        card.addView(hint("Before a game is updated or uninstalled from this app, its save files are copied to a separate list. Find them under Game saves."));
        card.addView(hint("Force-stop, clear, disable or back up any installed app."));
        card.addView(settingsButton("Manage an app", v -> pickApp("Choose an app", this::openAppManager)));
        card.addView(settingsButton("Close all background apps", v -> adb("am kill-all; echo done", 20,
                (output, error) -> L.toast(this, error != null ? error : "Done.", Toast.LENGTH_SHORT))));
        return card;
    }

    private LinearLayout deviceCard(LinearLayout body) {
        LinearLayout card = settingsCard(body, "Headset");
        card.addView(settingsButton("Show headset information", v -> showOutput("Headset information",
                "echo Model: $(getprop ro.product.model); echo System: $(getprop ro.build.display.id); "
                        + "echo Android: $(getprop ro.build.version.release); "
                        + "dumpsys battery | grep -E 'level|temperature|status|health' | sed 's/^ *//'; "
                        + "echo; df -h /sdcard | tail -1 | awk '{print \"Storage used: \" $3 \" of \" $2 \", free: \" $4}'; "
                        + "echo; head -3 /proc/meminfo; echo; echo Uptime: $(uptime); "
                        + "echo; ip -f inet addr show wlan0 | grep inet | sed 's/^ *//'", 20)));
        card.addView(settingsButton("Show what is using the processor", v -> showOutput("Processor use", "top -b -n 1 -m 12", 20)));
        card.addView(settingsButton("Show running performance settings", v -> showOutput("Performance settings", "getprop | grep -E 'debug.oculus' | sort", 15)));
        card.addView(settingsButton("Restart the headset", v -> confirmCommand("Restart the headset?",
                "Anything running will be closed.", "reboot", "Restarting…")));
        card.addView(settingsButton("Switch the headset off", v -> confirmCommand("Switch the headset off?",
                "Anything running will be closed.", "reboot -p", "Switching off…")));
        return card;
    }

    private void openAppManager(AppItem app) {
        final String pkg = app.packageName;
        if (!pkg.matches("[A-Za-z0-9_.]+")) return;
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(4), dp(14), dp(4));
        ImageView banner = new ImageView(this);
        banner.setBackground(rounded(SURFACE_ALT, 14));
        banner.setClipToOutline(true);
        loadAppPicture(banner, pkg, dp(24));
        body.addView(banner, params(-1, dp(150)));
        TextView info = hint(pkg);
        info.setTextDirection(View.TEXT_DIRECTION_LTR);
        body.addView(info);
        adb("dumpsys package " + pkg + " | grep -m1 versionName | sed 's/^ *//'; "
                + "pm list packages -d | grep -q 'package:" + pkg + "$' && echo disabled || echo enabled", 15, (output, error) -> {
            if (error == null) info.setText(pkg + "\n" + output.trim());
        });
        body.addView(settingsButton("Open", v -> launchApp(app)));
        body.addView(settingsButton("Force stop", v -> adb("am force-stop " + pkg + "; echo done", 15,
                (output, error) -> L.toast(this, error != null ? error : "Done.", Toast.LENGTH_SHORT))));
        body.addView(settingsButton("Back up the app (APK and game files)", v -> backupApp(app)));
        body.addView(settingsButton("Clear the app's data", v -> confirmCommand("Clear this app's data?",
                "Its saves and settings on this headset are deleted. This cannot be undone. A copy of its save files is kept in its automatic backups first, if any are found.",
                (autoBackupWanted(pkg) ? autoPack(pkg) + autoPrune(pkg) : "") + "pm clear " + pkg, "Done.")));
        body.addView(settingsButton("Disable the app", v -> confirmCommand("Disable this app?",
                "It stays installed but cannot be opened until you enable it again here.", "pm disable-user --user 0 " + pkg, "Done.")));
        body.addView(settingsButton("Enable the app", v -> adb("pm enable " + pkg, 15,
                (output, error) -> L.toast(this, error != null ? error : "Done.", Toast.LENGTH_SHORT))));
        body.addView(settingsButton("Game saves", v -> openSaveManager(app)));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        new Dlg().setTitle(app.label).setView(scroll).setPositiveButton("Close", null).show();
    }

    // ---- Per-game performance profiles ----

    private static final String[] PROFILE_NAMES = {"Default", "Battery saver", "Balanced", "High", "Max"};

    /** The settings one profile stands for: processor level, graphics level, render size, edge detail reduction. */
    private static String[] profileValues(String profile) {
        switch (profile) {
            case "Battery saver": return new String[]{"2", "2", "", "", "3"};
            case "Balanced": return new String[]{"3", "3", "", "", "2"};
            case "High": return new String[]{"4", "4", "2048", "2253", "1"};
            case "Max": return new String[]{"5", "5", "2560", "2816", "0"};
            default: return null;
        }
    }

    /** Applied just before a game is opened from this app; "Default" puts the owner's general choices back. */
    private void applyProfileFor(String packageName) {
        if (!preferences.getBoolean("advanced_connected_once", false)) return;
        String profile = launcherJson("launcher_profiles").optString(packageName, "Default");
        String[] values = profileValues(profile);
        if (values == null) {
            if (preferences.getBoolean("profile_active", false)) {
                preferences.edit().putBoolean("profile_active", false).apply();
                applyPerformance(false, true);
            }
            return;
        }
        preferences.edit().putBoolean("profile_active", true).apply();
        adb(prop("debug.oculus.cpuLevel", values[0]) + prop("debug.oculus.gpuLevel", values[1])
                + prop("debug.oculus.textureWidth", values[2]) + prop("debug.oculus.textureHeight", values[3])
                + prop("debug.oculus.foveation.level", values[4]) + "echo applied", 10, (output, error) -> { });
    }


    /** The command that packs a game's current save files into {@code folder}. */
    private String packSaves(String pkg, String folder) {
        return "D=" + folder + "; rm -rf $D; mkdir -p $D; "
                + "run-as " + pkg + " sh -c \"find . -type f \\( " + SAVE_PATTERNS + " \\) 2>/dev/null > cache/af.lst; "
                + "[ -s cache/af.lst ] && tar -cf - -T cache/af.lst 2>/dev/null; rm -f cache/af.lst\" 2>/dev/null | cat > $D/private.tar; "
                + "(cd /sdcard/Android/data/" + pkg + " 2>/dev/null && find . -type f \\( " + SAVE_PATTERNS + " \\) 2>/dev/null > $D/shared.lst; "
                + "[ -s $D/shared.lst ] && tar -cf $D/shared.tar -T $D/shared.lst 2>/dev/null); rm -f $D/shared.lst; "
                + "[ -s $D/private.tar ] || rm -f $D/private.tar; ";
    }

    // Automatic backups are kept apart from the three slots, in SAVE_ROOT/<package>/auto/<time>.
    // One is made before a game is updated or uninstalled from this app, and before a slot or
    // a brought-in save replaces the current one. The newest five are kept.

    private String autoPack(String pkg) {
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(new java.util.Date());
        String folder = SAVE_ROOT + "/" + pkg + "/auto/" + stamp;
        return packSaves(pkg, folder)
                + "[ -e " + folder + "/private.tar ] || [ -e " + folder + "/shared.tar ] || rm -rf " + folder + "; ";
    }

    private String autoPrune(String pkg) {
        String base = SAVE_ROOT + "/" + pkg + "/auto";
        return "for old in $(ls -1d " + base + "/* 2>/dev/null | sort -r | tail -n +6); do rm -rf \"$old\"; done; ";
    }

    private boolean autoBackupWanted(String pkg) {
        return pkg != null && pkg.matches("[A-Za-z0-9_.]+") && preferences.getBoolean("auto_save_backup", true)
                && preferences.getBoolean("advanced_connected_once", false);
    }

    /** For background threads. Never makes the headset show a window; does nothing if advanced mode is off. */
    private void autoBackupBlocking(String pkg) {
        if (!autoBackupWanted(pkg)) return;
        try {
            if (!AdbClient.available(getApplicationContext())) return;
            AdbClient.shell(getApplicationContext(), autoPack(pkg) + autoPrune(pkg) + "echo done", 180, 5);
            Diag.log(this, "Automatic save backup made.");
        } catch (IOException | RuntimeException ex) {
            Diag.log(this, "Automatic save backup skipped (" + ex.getClass().getSimpleName() + ").");
        }
    }

    /** Backs the game's saves up if it can, then carries on either way. */
    private void backupSavesThen(String pkg, Runnable next) {
        if (!autoBackupWanted(pkg)) { next.run(); return; }
        adbWork.execute(() -> {
            autoBackupBlocking(pkg);
            runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) next.run(); });
        });
    }

    private void openSaveManager(AppItem game) {
        final String pkg = game.packageName;
        if (!pkg.matches("[A-Za-z0-9_.]+")) return;
        final String base = SAVE_ROOT + "/" + pkg;
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(4), dp(14), dp(4));
        ImageView banner = new ImageView(this);
        banner.setBackground(rounded(SURFACE_ALT, 14));
        banner.setClipToOutline(true);
        loadAppPicture(banner, pkg, dp(24));
        LinearLayout.LayoutParams bannerParams = params(-1, dp(170)); bannerParams.bottomMargin = dp(10);
        body.addView(banner, bannerParams);
        TextView found = text("Looking for save files…", 15, TEXT, true);
        body.addView(found);
        TextView foundList = hint("");
        body.addView(foundList);
        LinearLayout slots = new LinearLayout(this);
        slots.setOrientation(LinearLayout.VERTICAL);
        body.addView(slots);
        List<String> detected = new ArrayList<>();
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        AlertDialog dialog = new Dlg().setTitle(game.label).setView(scroll).setPositiveButton("Close", null).create();

        final Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            String command = "(run-as " + pkg + " sh -c \"find . -type f \\( " + SAVE_PATTERNS + " \\) 2>/dev/null\" 2>/dev/null | head -60 | sed 's#^#private:#'); "
                    + "(cd /sdcard/Android/data/" + pkg + " 2>/dev/null && find . -type f \\( " + SAVE_PATTERNS + " \\) 2>/dev/null | head -60 | sed 's#^#shared:#'); "
                    + "for n in 1 2 3; do D=" + base + "/slot$n; if [ -s $D/private.tar ] || [ -s $D/shared.tar ]; then echo \"slot:$n:$(stat -c %Y $D)\"; else echo \"slot:$n:empty\"; fi; done; "
                    + "ls -1 " + base + "/auto 2>/dev/null | sort -r | head -5 | sed 's#^#auto:#'";
            adb(command, 25, (output, error) -> {
                slots.removeAllViews();
                detected.clear();
                if (error != null) { found.setText(L.t(error)); foundList.setText(""); return; }
                String[] slotInfo = new String[]{"empty", "empty", "empty"};
                List<String> automatic = new ArrayList<>();
                StringBuilder names = new StringBuilder();
                for (String line : output.split("\n")) {
                    line = line.trim();
                    if (line.matches("auto:\\d{8}-\\d{6}")) { automatic.add(line.substring(5)); continue; }
                    if (line.startsWith("private:") || line.startsWith("shared:")) {
                        detected.add(line);
                        if (detected.size() <= 6) names.append(line.substring(line.lastIndexOf('/') + 1)).append("   ");
                    } else if (line.matches("slot:[123]:.*")) slotInfo[line.charAt(5) - '1'] = line.substring(7);
                }
                found.setText(L.t(detected.isEmpty() ? "No save files were found that this app can reach."
                        : detected.size() + " save files found"));
                foundList.setText(detected.isEmpty()
                        ? L.t("Some games keep their saves where even ADB cannot read them. Start the game once if you have never played it.")
                        : names.toString().trim());
                for (int n = 1; n <= 3; n++) {
                    final int slot = n;
                    String nameKey = "save_slot_name:" + pkg + ":" + slot;
                    String slotName = preferences.getString(nameKey, "");
                    boolean empty = slotInfo[slot - 1].equals("empty");
                    String when = "";
                    if (!empty) {
                        try { when = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT)
                                .format(new java.util.Date(Long.parseLong(slotInfo[slot - 1].trim()) * 1000L)); }
                        catch (NumberFormatException ignored) { }
                    }
                    LinearLayout card = settingsCard(slots, slotName.isEmpty() ? "Slot " + slot : slotName);
                    card.addView(hint(empty ? "Empty" : "Saved " + when));
                    LinearLayout actions = row(Gravity.CENTER_VERTICAL);
                    Button save = button("Save here", SURFACE);
                    Button load = button("Load", SURFACE);
                    Button rename = button("Rename", SURFACE);
                    load.setEnabled(!empty); load.setAlpha(empty ? 0.4f : 1f);
                    save.setEnabled(!detected.isEmpty()); save.setAlpha(detected.isEmpty() ? 0.4f : 1f);
                    for (Button action : new Button[]{save, load, rename}) {
                        action.setTextSize(13); compactGlyph(action);
                        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(42), 1f);
                        if (actions.getChildCount() > 0) p.setMarginStart(dp(6));
                        actions.addView(action, p);
                    }
                    card.addView(actions);
                    save.setOnClickListener(v -> new Dlg().setTitle("Save to this slot?")
                            .setMessage(empty ? "The game's current save will be copied into this slot."
                                    : "The game's current save will replace what is in this slot.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Save here", (d, w) -> {
                                found.setText(L.t("Working…"));
                                adb(packSaves(pkg, base + "/slot" + slot) + "echo done", 120, (o, e) -> {
                                    L.toast(this, e != null ? e : "Saved to the slot.", Toast.LENGTH_LONG);
                                    refresh[0].run();
                                });
                            }).show());
                    load.setOnClickListener(v -> new Dlg().setTitle("Load this slot?")
                            .setMessage("The game will be closed and its current save replaced. The current save is kept as an automatic backup first.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Load", (d, w) -> {
                                found.setText(L.t("Working…"));
                                String loadCommand = "am force-stop " + pkg + "; " + autoPack(pkg)
                                        + "S=" + base + "/slot" + slot + "; "
                                        + "[ -s $S/private.tar ] && cat $S/private.tar | run-as " + pkg + " tar -xf -; "
                                        + "[ -s $S/shared.tar ] && tar -xf $S/shared.tar -C /sdcard/Android/data/" + pkg + "; "
                                        + autoPrune(pkg) + "echo done";
                                adb(loadCommand, 180, (o, e) -> {
                                    L.toast(this, e != null ? e : "Slot loaded. Start the game to use it.", Toast.LENGTH_LONG);
                                    refresh[0].run();
                                });
                            }).show());
                    rename.setOnClickListener(v -> {
                        EditText nameBox = inputBox("Slot name", false);
                        nameBox.setText(slotName);
                        FrameLayout wrap = new FrameLayout(this);
                        wrap.setPadding(dp(20), dp(4), dp(20), dp(4));
                        wrap.addView(nameBox);
                        new Dlg().setTitle("Rename").setView(wrap).setNegativeButton("Cancel", null)
                                .setPositiveButton("OK", (d, w) -> {
                                    String typed = nameBox.getText().toString().trim();
                                    if (typed.length() > 40) typed = typed.substring(0, 40);
                                    preferences.edit().putString(nameKey, typed).apply();
                                    refresh[0].run();
                                }).show();
                    });
                }
                // Automatic backups: their own list, separate from the three slots above.
                LinearLayout autoCard = settingsCard(slots, "Automatic backups");
                autoCard.addView(hint(automatic.isEmpty()
                        ? "None yet. One is made before this game is updated or uninstalled from this app, and before a slot or a brought-in save replaces the current one."
                        : "Made by the app before it changed or removed this game's save. The newest five are kept."));
                for (String stamp : automatic) {
                    String when = stamp;
                    try {
                        when = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(
                                new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).parse(stamp));
                    } catch (java.text.ParseException | RuntimeException ignored) { }
                    LinearLayout line = row(Gravity.CENTER_VERTICAL);
                    TextView label = text("", 14, TEXT, false);
                    label.setText(when);
                    label.setTextDirection(View.TEXT_DIRECTION_LTR);
                    line.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
                    Button restore = button("Restore", SURFACE);
                    restore.setTextSize(13); compactGlyph(restore);
                    restore.setOnClickListener(v -> new Dlg().setTitle("Restore this backup?")
                            .setMessage("The game will be closed and its current save replaced. The current save is kept as an automatic backup first.")
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Restore", (d, w) -> {
                                found.setText(L.t("Working…"));
                                String restoreCommand = "am force-stop " + pkg + "; " + autoPack(pkg)
                                        + "S=" + base + "/auto/" + stamp + "; "
                                        + "[ -s $S/private.tar ] && cat $S/private.tar | run-as " + pkg + " tar -xf -; "
                                        + "[ -s $S/shared.tar ] && tar -xf $S/shared.tar -C /sdcard/Android/data/" + pkg + "; "
                                        + autoPrune(pkg) + "echo done";
                                adb(restoreCommand, 180, (o, e) -> {
                                    L.toast(this, e != null ? e : "Backup restored. Start the game to use it.", Toast.LENGTH_LONG);
                                    refresh[0].run();
                                });
                            }).show());
                    line.addView(restore, params(dp(110), dp(40)));
                    LinearLayout.LayoutParams lineParams = params(-1, -2); lineParams.topMargin = dp(6);
                    autoCard.addView(line, lineParams);
                }
                slots.addView(settingsButton("Find save files on the headset to bring in", v -> findImportableSaves(game, detected, refresh[0])));
                slots.addView(hint("Looks in Download and Documents for save files, for example one you downloaded in the headset's browser."));
                Button export = settingsButton("Export saves", v -> exportSaves(game, detected));
                export.setEnabled(!detected.isEmpty()); export.setAlpha(detected.isEmpty() ? 0.4f : 1f);
                slots.addView(export);
                slots.addView(hint("Copies this game's save files to AetherForge/Exported saves, to keep, send with Wi-Fi drop or copy to a PC."));
            });
        };
        dialog.show();
        refresh[0].run();
    }

    /**
     * Copies the game's current save files, as they are, into
     * AetherForge/Exported saves/<game>/<date and time>/ (private/ and shared/ keep their
     * folders), where the Files app, Wi-Fi drop and a PC can reach them.
     */
    private void exportSaves(AppItem game, List<String> detected) {
        final String pkg = game.packageName;
        if (detected.isEmpty() || !pkg.matches("[A-Za-z0-9_.]+")) {
            L.toast(this, "This game has no save files to export yet.", Toast.LENGTH_LONG);
            return;
        }
        String name = (game.label == null ? "" : game.label).replaceAll("[^\\p{L}\\p{N} ._-]", "").trim();
        if (name.isEmpty() || name.startsWith(".")) name = pkg;
        if (name.length() > 60) name = name.substring(0, 60).trim();
        String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd HH-mm", Locale.ROOT).format(new java.util.Date());
        final String folder = "AetherForge/Exported saves/" + name + "/" + stamp;
        StringBuilder command = new StringBuilder("D='/sdcard/" + folder + "'; mkdir -p \"$D\"; ");
        int files = 0;
        for (String entry : detected) {
            String relative = entry.substring(entry.indexOf(':') + 1);
            if (relative.startsWith("./")) relative = relative.substring(2);
            if (relative.isEmpty() || relative.contains("'") || relative.contains("\"") || relative.contains("..")
                    || relative.contains("$") || relative.contains("`") || relative.contains("\\")) continue;
            String part = entry.startsWith("private:") ? "private" : "shared";
            String target = "\"$D/" + part + "/" + relative + "\"";
            command.append("mkdir -p \"$(dirname ").append(target).append(")\"; ");
            if (part.equals("private")) command.append("run-as ").append(pkg).append(" cat '").append(relative).append("' > ").append(target).append("; ");
            else command.append("cp '/sdcard/Android/data/").append(pkg).append("/").append(relative).append("' ").append(target).append("; ");
            files++;
        }
        if (files == 0) { L.toast(this, "The save could not be copied.", Toast.LENGTH_LONG); return; }
        command.append("echo exported:$(find \"$D\" -type f -size +0 | wc -l)");
        L.toast(this, "Working…", Toast.LENGTH_SHORT);
        adb(command.toString(), 120, (output, error) -> {
            java.util.regex.Matcher done = java.util.regex.Pattern.compile("exported:(\\d+)").matcher(output == null ? "" : output);
            int copied = done.find() ? Integer.parseInt(done.group(1)) : 0;
            if (error != null || copied == 0) {
                L.toast(this, error != null ? error : "The save could not be copied.", Toast.LENGTH_LONG);
                return;
            }
            new Dlg().setTitle("Saves exported")
                    .setMessage(L.t("Copied") + " " + copied + " " + L.t("files to") + "\n" + folder
                            + "\n\n" + L.t("Open it in the Files app, send it with Wi-Fi drop, or copy it to a PC. To bring a save back, use Find save files on the headset to bring in."))
                    .setPositiveButton("OK", null).show();
        });
    }

    private void findImportableSaves(AppItem game, List<String> detected, Runnable afterwards) {
        if (detected.isEmpty()) {
            L.toast(this, "This game has no save file to replace yet. Start the game once first.", Toast.LENGTH_LONG);
            return;
        }
        String command = "find /sdcard/Download /sdcard/Documents /sdcard/AetherForge/Import '/sdcard/AetherForge/Exported saves' -maxdepth 6 -type f "
                + "\\( -iname '*.sav' -o -iname '*.save' -o -iname '*save*.json' -o -iname '*save*.dat' \\) 2>/dev/null | head -60";
        adb(command, 30, (output, error) -> {
            if (error != null) { L.toast(this, error, Toast.LENGTH_LONG); return; }
            LinearLayout list = new LinearLayout(this);
            list.setOrientation(LinearLayout.VERTICAL);
            list.setPadding(dp(14), dp(4), dp(14), dp(4));
            int count = 0;
            AlertDialog[] holder = new AlertDialog[1];
            for (String line : output.split("\n")) {
                final String path = line.trim();
                if (!path.startsWith("/sdcard/") || path.contains("'") || path.contains("\"")) continue;
                count++;
                list.addView(settingsButton(path.substring("/sdcard/".length()), v -> {
                    if (holder[0] != null) holder[0].dismiss();
                    chooseImportTarget(game, path, detected, afterwards);
                }));
            }
            if (count == 0) list.addView(text("No save files were found in Download or Documents.", 15, MUTED, false));
            ScrollView scroll = new ScrollView(this);
            scroll.addView(list);
            holder[0] = new Dlg().setTitle("Save files on the headset").setView(scroll).setPositiveButton("Close", null).create();
            holder[0].show();
        });
    }

    /** Picks which of the game's save files the chosen file replaces: the same file name if there is one. */
    private void chooseImportTarget(AppItem game, String source, List<String> detected, Runnable afterwards) {
        String sourceName = source.substring(source.lastIndexOf('/') + 1);
        List<String> sameName = new ArrayList<>();
        for (String entry : detected) if (entry.substring(entry.lastIndexOf('/') + 1).equalsIgnoreCase(sourceName)) sameName.add(entry);
        if (sameName.size() == 1) { confirmImport(game, source, sameName.get(0), afterwards); return; }
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(14), dp(4), dp(14), dp(4));
        list.addView(hint("Which of the game's save files should it replace?"));
        AlertDialog[] holder = new AlertDialog[1];
        for (String entry : detected) {
            list.addView(settingsButton(entry.substring(entry.indexOf(':') + 1), v -> {
                if (holder[0] != null) holder[0].dismiss();
                confirmImport(game, source, entry, afterwards);
            }));
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(list);
        holder[0] = new Dlg().setTitle(sourceName).setView(scroll).setPositiveButton("Cancel", null).create();
        holder[0].show();
    }

    private void confirmImport(AppItem game, String source, String target, Runnable afterwards) {
        final String pkg = game.packageName;
        String relative = target.substring(target.indexOf(':') + 1);
        if (relative.contains("'") || relative.contains("\"") || relative.contains("..")) return;
        boolean isPrivate = target.startsWith("private:");
        new Dlg().setTitle("Bring in this save?")
                .setMessage("The game will be closed and this save file replaced. The current save is kept as an automatic backup first.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Replace", (d, w) -> {
                    String copy = isPrivate
                            ? "cat '" + source + "' | run-as " + pkg + " sh -c \"cat > '" + relative + "'\""
                            : "cp '" + source + "' '/sdcard/Android/data/" + pkg + "/" + relative + "'";
                    String command = "am force-stop " + pkg + "; " + autoPack(pkg) + autoPrune(pkg)
                            + copy + " && echo imported";
                    adb(command, 120, (output, error) -> {
                        boolean ok = error == null && output != null && output.contains("imported");
                        L.toast(this, error != null ? error : ok ? "Save brought in. Start the game to use it."
                                : "The save could not be copied.", Toast.LENGTH_LONG);
                        afterwards.run();
                    });
                }).show();
    }

    // ---- Dashboard strip, Surprise me, Jump back in, entrance animation -------------------

    /** "Update available" keeps this colour whatever accent the owner picks, so the colour code never changes meaning. */
    private static final int UPDATE_COLOR = Color.rgb(245, 105, 10);
    private TextView dashInstalled, dashUpdates, dashStorage, dashBattery, dashPlayed;
    private int entranceIndex;

    /** The library's showcase row: the ten most recently updated games, as large tiles that scroll sideways. */
    private void addFreshRow() {
        try {
            String query = searchInput == null ? "" : searchInput.getText().toString().trim();
            if (!activeFilter.equals("All") || !query.isEmpty() || currentGroups.size() < 12
                    || !preferences.getBoolean("show_fresh_row", true)) return;
            List<GameGroup> newest = new ArrayList<>(currentGroups);
            newest.sort((a, b) -> latestDate(b).compareToIgnoreCase(latestDate(a)));
            // The heading doubles as a fold/unfold control; the choice is remembered.
            final boolean folded = preferences.getBoolean("fresh_row_collapsed", false);
            LinearLayout headingRow = row(Gravity.CENTER_VERTICAL);
            headingRow.setPaddingRelative(dp(6), dp(4), dp(6), dp(6));
            TextView heading = text("Fresh on the server", 16, TEXT, true);
            headingRow.addView(heading, new LinearLayout.LayoutParams(0, -2, 1f));
            Button fold = button(folded ? "Show" : "Hide", SURFACE_ALT);
            fold.setTextSize(12);
            compactGlyph(fold);
            fold.setPadding(dp(14), 0, dp(14), 0);
            headingRow.addView(fold, params(-2, dp(32)));
            View.OnClickListener flip = v -> {
                preferences.edit().putBoolean("fresh_row_collapsed", !folded).apply();
                renderEntries();
            };
            fold.setOnClickListener(flip);
            heading.setOnClickListener(flip);
            cards.addView(headingRow);
            if (folded) return;
            android.widget.HorizontalScrollView scroller = new android.widget.HorizontalScrollView(this);
            scroller.setHorizontalScrollBarEnabled(false);
            scroller.setClipChildren(false);
            LinearLayout strip = row(Gravity.CENTER_VERTICAL);
            strip.setClipChildren(false);
            strip.setPadding(dp(18), dp(6), dp(18), dp(12));
            int saved = tileColumns;
            tileColumns = 4; // these tiles are sized as if the grid had four columns
            for (int i = 0; i < newest.size() && i < 10; i++) {
                View tile = createGalleryTile(newest.get(i));
                LinearLayout.LayoutParams p = params(dp(280), -2);
                p.setMarginEnd(dp(12));
                strip.addView(tile, p);
                entrance(tile);
            }
            tileColumns = saved;
            scroller.addView(strip);
            cards.addView(scroller, params(-1, -2));
            TextView rest = text("Everything", 16, TEXT, true);
            rest.setPaddingRelative(dp(6), dp(2), 0, dp(4));
            cards.addView(rest);
        } catch (RuntimeException ignored) { }
    }

    /** A live strip under the search box: what is installed, what needs updating, free space, battery. */
    private View createDashboard() {
        LinearLayout strip = row(Gravity.CENTER_VERTICAL);
        strip.setPaddingRelative(dp(4), dp(12), 0, 0);
        dashInstalled = statChip(strip);
        dashUpdates = statChip(strip);
        dashStorage = statChip(strip);
        dashBattery = statChip(strip);
        dashPlayed = statChip(strip);
        dashPlayed.setOnClickListener(v -> openStats());
        // Two of them are shortcuts as well as numbers.
        dashInstalled.setOnClickListener(v -> jumpToFilter("Installed"));
        dashUpdates.setOnClickListener(v -> jumpToFilter("Updates"));
        strip.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1f));
        Button files = button("Tools", SURFACE_ALT);
        files.setTextSize(13);
        files.setPadding(dp(18), 0, dp(18), 0);
        files.setOnClickListener(v -> openToolbox());
        LinearLayout.LayoutParams filesParams = params(-2, dp(40));
        filesParams.setMarginEnd(dp(8));
        strip.addView(files, filesParams);
        Button surprise = button("Surprise me", ORANGE);
        surprise.setTextSize(13);
        surprise.setPadding(dp(18), 0, dp(18), 0);
        surprise.setOnClickListener(v -> surpriseMe());
        strip.addView(surprise, params(-2, dp(40)));
        return strip;
    }

    private TextView statChip(LinearLayout parent) {
        TextView chip = new TextView(this);
        chip.setTextSize(13);
        chip.setTextColor(TEXT);
        chip.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        chip.setSingleLine(true);
        chip.setPadding(dp(14), dp(8), dp(14), dp(8));
        chip.setBackground(outlined(SURFACE, STROKE, 20));
        LinearLayout.LayoutParams p = params(-2, -2);
        p.setMarginEnd(dp(8));
        parent.addView(chip, p);
        return chip;
    }

    private void setStat(TextView chip, int color, String label) {
        if (chip == null) return;
        android.text.SpannableString styled = new android.text.SpannableString("●  " + L.t(label));
        styled.setSpan(new android.text.style.ForegroundColorSpan(color), 0, 1, 0);
        chip.setText(styled);
    }

    private void refreshDashboard() {
        if (dashInstalled == null) return;
        try {
            Set<String> installed = new HashSet<>();
            for (CatalogEntry entry : entries) {
                String key = entry.packageName.trim().toLowerCase(Locale.ROOT);
                if (!key.isEmpty() && !installed.contains(key) && installedVersion(entry.packageName) >= 0) installed.add(key);
            }
            setStat(dashInstalled, GREEN, installed.size() + " installed");
            setStat(dashUpdates, UPDATE_COLOR, updatableReleases().size() + " updates");
            setStat(dashStorage, CYAN, formatBytes(getFilesDir().getUsableSpace()) + " free");
            android.os.BatteryManager battery = (android.os.BatteryManager) getSystemService(BATTERY_SERVICE);
            int level = battery == null ? -1 : battery.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
            dashBattery.setVisibility(level < 0 || level > 100 ? View.GONE : View.VISIBLE);
            setStat(dashBattery, level <= 20 ? Color.rgb(230, 70, 80) : PURPLE, "Battery " + level + "%");
            setStat(dashPlayed, ORANGE, "Played " + duration(totalPlayTime()));
            refreshNewsChip();
        } catch (RuntimeException ignored) { }
    }

    private void jumpToFilter(String filter) {
        if (launcherMode) { launcherMode = false; preferences.edit().putBoolean("launcher_mode", false).apply(); activeFilter = filter; rebuildScreen(); return; }
        activeFilter = filter;
        renderEntries();
        refreshChips();
    }

    // ---- Play time ----
    // Opening something from the launcher starts a session; coming back to this app ends it.
    // Totals live in launcher_playtime {"package": milliseconds} and launcher_sessions {"package": count}.

    private void beginPlaySession(String packageName) {
        preferences.edit().putString("play_pending", packageName + "|" + System.currentTimeMillis())
                .putInt("play_pending_battery", batteryLevel()).apply();
    }

    private void endPlaySession() {
        String pending = preferences.getString("play_pending", "");
        if (pending.isEmpty()) return;
        preferences.edit().remove("play_pending").apply();
        try {
            int split = pending.lastIndexOf('|');
            String packageName = pending.substring(0, split);
            long length = System.currentTimeMillis() - Long.parseLong(pending.substring(split + 1));
            // Ignore a launch that bounced straight back, and anything implausibly long (headset left on).
            if (length < 30_000L || length > 8L * 60L * 60L * 1000L) return;
            learnDrain(packageName, preferences.getInt("play_pending_battery", -1), batteryLevel(), length);
            org.json.JSONObject time = launcherJson("launcher_playtime"), sessions = launcherJson("launcher_sessions");
            time.put(packageName, time.optLong(packageName, 0) + length);
            sessions.put(packageName, sessions.optInt(packageName, 0) + 1);
            // Per-day totals feed the 7-day chart; only the last 60 days are kept.
            org.json.JSONObject days = launcherJson("launcher_days");
            String today = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new java.util.Date());
            days.put(today, days.optLong(today, 0) + length);
            if (days.length() > 60) {
                List<String> all = new ArrayList<>();
                java.util.Iterator<String> it = days.keys();
                while (it.hasNext()) all.add(it.next());
                Collections.sort(all);
                for (int i = 0; i < all.size() - 60; i++) days.remove(all.get(i));
            }
            preferences.edit().putString("launcher_playtime", time.toString())
                    .putString("launcher_sessions", sessions.toString())
                    .putString("launcher_days", days.toString()).apply();
        } catch (RuntimeException | org.json.JSONException ignored) { }
    }

    private static String duration(long millis) {
        long minutes = millis / 60000L;
        if (minutes < 60) return minutes + "m";
        return (minutes / 60) + "h " + (minutes % 60) + "m";
    }

    private long totalPlayTime() {
        org.json.JSONObject time = launcherJson("launcher_playtime");
        long total = 0;
        java.util.Iterator<String> keys = time.keys();
        while (keys.hasNext()) total += time.optLong(keys.next(), 0);
        return total;
    }

    /** Your stats: total time, and what you play most, each with a bar scaled to the top one. */
    private void openStats() {
        final org.json.JSONObject time = launcherJson("launcher_playtime"), sessions = launcherJson("launcher_sessions");
        List<String> packages = new ArrayList<>();
        java.util.Iterator<String> keys = time.keys();
        while (keys.hasNext()) packages.add(keys.next());
        packages.sort((a, b) -> Long.compare(time.optLong(b, 0), time.optLong(a, 0)));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(6), dp(16), dp(6));
        int sessionCount = 0;
        for (String key : packages) sessionCount += sessions.optInt(key, 0);
        TextView headline = text("", 30, TEXT, true);
        headline.setText(duration(totalPlayTime()));
        headline.getPaint().setShader(new android.graphics.LinearGradient(0, 0, dp(220), 0,
                new int[]{ORANGE, PINK, PURPLE}, null, android.graphics.Shader.TileMode.CLAMP));
        body.addView(headline);
        body.addView(hint(packages.isEmpty() ? "Nothing yet. Open games from the launcher and your play time builds up here."
                : "Played from this launcher, over " + sessionCount + " sessions."));
        // The last seven days as a small bar chart.
        org.json.JSONObject days = launcherJson("launcher_days");
        long[] perDay = new long[7];
        String[] dayLabels = new String[7];
        long busiest = 1;
        java.util.Calendar calendar = java.util.Calendar.getInstance();
        calendar.add(java.util.Calendar.DAY_OF_YEAR, -6);
        for (int i = 0; i < 7; i++) {
            perDay[i] = days.optLong(new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(calendar.getTime()), 0);
            dayLabels[i] = new java.text.SimpleDateFormat("EEE", L.isArabic() ? new Locale("ar") : Locale.ENGLISH).format(calendar.getTime());
            busiest = Math.max(busiest, perDay[i]);
            calendar.add(java.util.Calendar.DAY_OF_YEAR, 1);
        }
        LinearLayout chart = row(Gravity.BOTTOM);
        chart.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        chart.setPadding(dp(8), dp(12), dp(8), dp(8));
        chart.setBackground(outlined(SURFACE, STROKE, 14));
        for (int i = 0; i < 7; i++) {
            LinearLayout column = new LinearLayout(this);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            TextView amount = text("", 10, MUTED, false);
            amount.setText(perDay[i] > 0 ? duration(perDay[i]) : "");
            amount.setGravity(Gravity.CENTER);
            column.addView(amount, params(-1, -2));
            View bar = new View(this);
            bar.setBackground(perDay[i] > 0 ? gradient(5, ORANGE, PINK) : rounded(SURFACE_ALT, 5));
            int height = perDay[i] > 0 ? Math.max(dp(6), Math.round(dp(84) * (perDay[i] / (float) busiest))) : dp(4);
            LinearLayout.LayoutParams barParams = params(dp(26), height);
            barParams.topMargin = dp(4);
            column.addView(bar, barParams);
            TextView day = text("", 11, i == 6 ? TEXT : MUTED, i == 6);
            day.setText(dayLabels[i]);
            day.setGravity(Gravity.CENTER);
            column.addView(day, params(-1, -2));
            chart.addView(column, new LinearLayout.LayoutParams(0, dp(130), 1f));
        }
        LinearLayout.LayoutParams chartParams = params(-1, -2); chartParams.topMargin = dp(10);
        body.addView(chart, chartParams);

        // Milestones: small badges that light up as the totals grow.
        long totalTime = totalPlayTime();
        String[][] milestones = new String[][]{
                {"First session", sessionCount >= 1 ? "1" : "0"}, {"1 hour played", totalTime >= 3_600_000L ? "1" : "0"},
                {"10 hours played", totalTime >= 36_000_000L ? "1" : "0"}, {"50 hours played", totalTime >= 180_000_000L ? "1" : "0"},
                {"5 different games", packages.size() >= 5 ? "1" : "0"}, {"20 different games", packages.size() >= 20 ? "1" : "0"},
                {"25 sessions", sessionCount >= 25 ? "1" : "0"}, {"100 sessions", sessionCount >= 100 ? "1" : "0"}};
        android.widget.HorizontalScrollView badgeScroll = new android.widget.HorizontalScrollView(this);
        badgeScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout badges = row(Gravity.CENTER_VERTICAL);
        badges.setPadding(0, dp(10), 0, dp(2));
        for (String[] milestone : milestones) {
            boolean earned = milestone[1].equals("1");
            TextView badge = text((earned ? "★ " : "☆ ") + L.t(milestone[0]), 12, earned ? Color.WHITE : MUTED, true);
            badge.setPadding(dp(12), dp(7), dp(12), dp(7));
            badge.setBackground(earned ? gradient(16, ORANGE, PINK, PURPLE) : outlined(SURFACE, STROKE, 16));
            LinearLayout.LayoutParams badgeParams = params(-2, -2);
            badgeParams.setMarginEnd(dp(8));
            badges.addView(badge, badgeParams);
        }
        badgeScroll.addView(badges);
        body.addView(badgeScroll);

        Map<String, AppItem> known = new HashMap<>();
        List<AppItem> all = launcherApps;
        for (AppItem item : all == null ? new ArrayList<AppItem>() : all) known.put(item.packageName, item);
        long top = packages.isEmpty() ? 1 : Math.max(1, time.optLong(packages.get(0), 1));
        int rank = 0;
        for (String key : packages) {
            if (++rank > 12) break;
            AppItem item = known.get(key);
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12), dp(10), dp(12), dp(12));
            card.setBackground(outlined(SURFACE, STROKE, 14));
            LinearLayout line = row(Gravity.CENTER_VERTICAL);
            ImageView picture = new ImageView(this);
            picture.setBackground(rounded(SURFACE_ALT, 10));
            picture.setClipToOutline(true);
            loadAppPicture(picture, key, dp(4));
            line.addView(picture, params(dp(76), dp(50)));
            TextView name = text("", 15, TEXT, true);
            name.setText(rank + ".  " + (item == null ? key : displayName(item)));
            name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(0, -2, 1f);
            nameParams.setMarginStart(dp(12));
            line.addView(name, nameParams);
            TextView amount = text("", 15, TEXT, true);
            double drainPerHour = launcherJson("launcher_drain").optDouble(key, 0);
            amount.setText(duration(time.optLong(key, 0)) + (drainPerHour > 0 ? "  ·  " + Math.round(drainPerHour) + "%/h" : ""));
            line.addView(amount, params(-2, -2));
            card.addView(line);
            // The bar: this game's share of the most-played one.
            LinearLayout track = row(Gravity.CENTER_VERTICAL);
            track.setBackground(rounded(SURFACE_ALT, 4));
            float share = Math.max(0.03f, time.optLong(key, 0) / (float) top);
            View bar = new View(this);
            bar.setBackground(gradient(4, ORANGE, PINK, PURPLE));
            track.addView(bar, new LinearLayout.LayoutParams(0, dp(8), share));
            track.addView(new View(this), new LinearLayout.LayoutParams(0, dp(8), 1f - share));
            LinearLayout.LayoutParams trackParams = params(-1, dp(8)); trackParams.topMargin = dp(10);
            card.addView(track, trackParams);
            LinearLayout.LayoutParams cardParams = params(-1, -2); cardParams.topMargin = dp(8);
            body.addView(card, cardParams);
            entrance(card);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        new Dlg().setTitle("Your play time").setView(scroll).setPositiveButton("Close", null).show();
    }

    /** Picks something at random from what is on screen: a game page in the library, an app in the launcher. */
    private void surpriseMe() {
        java.util.Random random = new java.util.Random();
        if (!launcherMode) {
            if (currentGroups.isEmpty()) { L.toast(this, "Nothing to pick from here.", Toast.LENGTH_SHORT); return; }
            GameGroup group = currentGroups.get(random.nextInt(currentGroups.size()));
            showDetails(latestRelease(group), group);
            return;
        }
        List<AppItem> all = launcherApps;
        Set<String> hidden = hiddenApps();
        List<AppItem> pool = new ArrayList<>();
        for (AppItem item : all == null ? new ArrayList<AppItem>() : all)
            if (!item.system && !hidden.contains(item.packageName) && !item.packageName.equals(getPackageName())) pool.add(item);
        if (pool.isEmpty()) { L.toast(this, "Nothing to pick from here.", Toast.LENGTH_SHORT); return; }
        AppItem pick = pool.get(random.nextInt(pool.size()));
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(8), dp(18), dp(4));
        ImageView picture = new ImageView(this);
        picture.setBackground(rounded(SURFACE_ALT, 14));
        picture.setClipToOutline(true);
        loadAppPicture(picture, pick.packageName, dp(28));
        body.addView(picture, params(-1, dp(190)));
        TextView name = text("", 20, TEXT, true);
        name.setText(displayName(pick));
        LinearLayout.LayoutParams nameParams = params(-1, -2); nameParams.topMargin = dp(12);
        body.addView(name, nameParams);
        new Dlg().setTitle("How about this one?").setView(body)
                .setNegativeButton("Close", null)
                .setNeutralButton("Another", (d, w) -> surpriseMe())
                .setPositiveButton("Launch", (d, w) -> launchApp(pick)).show();
    }

    /** The launcher's "Jump back in" row: the last few things opened from here, bigger than the grid. */
    private void addJumpBackIn(List<AppItem> all, Set<String> hidden, org.json.JSONObject recent) {
        List<AppItem> played = new ArrayList<>();
        for (AppItem item : all)
            if (recent.optLong(item.packageName, 0) > 0 && !hidden.contains(item.packageName)
                    && !item.packageName.equals(getPackageName())) played.add(item);
        if (played.size() < 2) return;
        played.sort((a, b) -> Long.compare(recent.optLong(b.packageName, 0), recent.optLong(a.packageName, 0)));
        TextView heading = text("Jump back in", 16, TEXT, true);
        heading.setPaddingRelative(dp(6), dp(10), 0, dp(6));
        cards.addView(heading);
        android.widget.HorizontalScrollView scroller = new android.widget.HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false);
        scroller.setClipChildren(false);
        LinearLayout strip = row(Gravity.CENTER_VERTICAL);
        strip.setClipChildren(false);
        strip.setPadding(dp(18), dp(6), dp(18), dp(10));
        boolean wasLayout = launcherLayoutMode;
        launcherLayoutMode = false; // these tiles are shortcuts, never draggable
        for (int i = 0; i < played.size() && i < 8; i++) {
            View tile = createAppTile(played.get(i), 4);
            LinearLayout.LayoutParams p = params(dp(260), -2);
            p.setMarginEnd(dp(12));
            strip.addView(tile, p);
            entrance(tile);
        }
        launcherLayoutMode = wasLayout;
        scroller.addView(strip);
        cards.addView(scroller, params(-1, -2));
        TextView rest = text("All apps", 16, TEXT, true);
        rest.setPaddingRelative(dp(6), dp(4), 0, dp(2));
        cards.addView(rest);
    }

    /** Tiles and rows fade and rise into place, a few milliseconds apart. */
    private void entrance(View view) {
        try {
            int step = Math.min(entranceIndex++, 24);
            view.setAlpha(0f);
            view.setTranslationY(dp(14));
            view.animate().alpha(1f).translationY(0f).setDuration(260).setStartDelay(step * 14L)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f)).start();
        } catch (RuntimeException ignored) { view.setAlpha(1f); view.setTranslationY(0f); }
    }

    /** The accent colours of the new look. The state colours (installed, update…) never change. */
    private void applyAccent() {
        switch (preferences.getString("accent_theme", "Ember")) {
            case "Aurora": ORANGE = Color.rgb(0, 190, 255); PINK = Color.rgb(64, 120, 255); break;
            case "Sakura": ORANGE = Color.rgb(255, 92, 158); PINK = Color.rgb(214, 70, 220); break;
            case "Emerald": ORANGE = Color.rgb(0, 200, 150); PINK = Color.rgb(0, 160, 210); break;
            case "Royal": ORANGE = Color.rgb(150, 92, 255); PINK = Color.rgb(226, 58, 190); break;
            case "Gold": ORANGE = Color.rgb(255, 176, 32); PINK = Color.rgb(255, 110, 60); break;
            default: ORANGE = Color.rgb(245, 105, 10); PINK = Color.rgb(226, 58, 136);
        }
    }

    // ---- Go to anything ------------------------------------------------------------------

    /** One box that finds actions, installed apps and library games, and opens whichever is picked. */
    private void openPalette() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(4), dp(14), dp(4));
        EditText box = inputBox("Search games, apps and actions", false);
        body.addView(box);
        LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        body.addView(results);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        final AlertDialog dialog = new Dlg().setTitle("Go to anything").setView(scroll).setPositiveButton("Close", null).create();

        final List<String> actionNames = new ArrayList<>();
        final List<Runnable> actionRuns = new ArrayList<>();
        java.util.function.BiConsumer<String, Runnable> action = (name, run) -> { actionNames.add(name); actionRuns.add(run); };
        action.accept(launcherMode ? "Library" : "Launcher", this::toggleLauncherMode);
        action.accept("Settings", this::openSettings);
        action.accept("Advanced mode", this::openAdvanced);
        action.accept("Your play time", this::openStats);
        if (Extras.HAS_NEWS) action.accept("News", this::openNews);
        action.accept("Tools", this::openToolbox);
        action.accept("Files", this::openFileManager);
        action.accept("Wi-Fi drop", this::openFileDrop);
        action.accept("Back up an app", () -> pickApp("Choose an app", this::backupApp));

        action.accept("Clean up leftovers", this::openCleaner);
        action.accept("Wireless ADB for a PC", this::openWirelessAdb);
        action.accept("Storage", this::openStorageMap);
        action.accept("Game saves", this::openSavePicker);
        action.accept("Queue", () -> { if (!queueVisible) toggleQueue(); });
        action.accept("Update all", this::updateAll);
        action.accept("Refresh", this::connectToCatalog);
        action.accept("Install APK", this::chooseManualApk);
        action.accept("Delete partial download files", this::openStorageManager);
        action.accept("Hidden apps", this::openHiddenApps);
        action.accept("Check for a new version of Aether Forge", () -> checkForUpdate(true));
        action.accept("Surprise me", this::surpriseMe);
        if (launcherApps == null) loadLauncherApps();

        Runnable show = () -> {
            results.removeAllViews();
            String query = box.getText().toString().trim().toLowerCase(Locale.ROOT);
            int count = 0;
            for (int i = 0; i < actionNames.size(); i++) {
                String english = actionNames.get(i), shown = L.t(english).toString();
                if (!query.isEmpty() && !english.toLowerCase(Locale.ROOT).contains(query)
                        && !shown.toLowerCase(Locale.ROOT).contains(query)) continue;
                final Runnable run = actionRuns.get(i);
                Button row = settingsButton(english, v -> { dialog.dismiss(); run.run(); });
                row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                row.setPadding(dp(16), 0, dp(16), 0);
                results.addView(row);
                if (++count >= (query.isEmpty() ? 14 : 6)) break;
            }
            if (query.length() < 2) return;
            List<AppItem> apps = launcherApps;
            int appCount = 0;
            for (AppItem item : apps == null ? new ArrayList<AppItem>() : apps) {
                if (!displayName(item).toLowerCase(Locale.ROOT).contains(query)
                        && !item.label.toLowerCase(Locale.ROOT).contains(query)) continue;
                if (appCount == 0) results.addView(paletteHeading("Installed"));
                results.addView(appRow(item, v -> { dialog.dismiss(); launchApp(item); }));
                if (++appCount >= 6) break;
            }
            Set<String> seen = new HashSet<>();
            int gameCount = 0;
            for (CatalogEntry entry : entries) {
                if (!showAdultContent && entry.isAdultContent()) continue;
                String name = entry.gameName == null ? "" : entry.gameName;
                if (!name.toLowerCase(Locale.ROOT).contains(query) || !seen.add(name.toLowerCase(Locale.ROOT))) continue;
                if (gameCount == 0) results.addView(paletteHeading("Library"));
                LinearLayout line = row(Gravity.CENTER_VERTICAL);
                line.setPadding(dp(8), dp(6), dp(12), dp(6));
                GradientDrawable background = outlined(SURFACE, STROKE, 14);
                line.setBackground(background);
                View art = createArtwork(entry, 0);
                art.setClipToOutline(true);
                line.addView(art, params(dp(92), dp(60)));
                TextView title = text("", 15, TEXT, true);
                title.setText(name);
                title.setSingleLine(true); title.setEllipsize(android.text.TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1f);
                titleParams.setMarginStart(dp(14));
                line.addView(title, titleParams);
                TextView state = text(releaseState(entry), 12, stateColor(releaseState(entry)), true);
                line.addView(state, params(-2, -2));
                line.setOnClickListener(v -> { dialog.dismiss(); showDetails(entry, null); });
                attachSurfaceHighlight(line, background);
                LinearLayout.LayoutParams lineParams = params(-1, -2); lineParams.topMargin = dp(8);
                results.addView(line, lineParams);
                if (++gameCount >= 8) break;
            }
        };
        box.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { show.run(); }
            @Override public void afterTextChanged(Editable s) { }
        });
        show.run();
        dialog.show();
    }

    private TextView paletteHeading(String label) {
        TextView heading = text(label, 13, MUTED, true);
        heading.setPaddingRelative(dp(4), dp(14), 0, dp(2));
        return heading;
    }

    // ---- Uninstalling, and the save data that goes with it -----------------------------------

    /**
     * The one way anything gets uninstalled from this app. Nobody needs telling that an
     * uninstall removes the app; the only thing worth interrupting for is save data that has
     * not been backed up yet. If there is none, or the newest save is already in the
     * automatic backups, this simply uninstalls.
     */
    private void uninstallApp(String pkg, String label, Runnable afterwards) {
        if (pkg == null || !pkg.matches("[A-Za-z0-9_.]+")) return;
        if (!preferences.getBoolean("advanced_connected_once", false)) { showUninstallPrompt(pkg, label, "unknown", afterwards); return; }
        String finder = "-type f \\( " + SAVE_PATTERNS + " \\) -exec stat -c %Y {} \\;";
        String command = "N=$( (run-as " + pkg + " sh -c \"find . " + finder + "\" 2>/dev/null; cd /sdcard/Android/data/" + pkg
                + " 2>/dev/null && find . " + finder + " 2>/dev/null) | sort -rn | head -1); "
                + "B=$(ls -1 " + SAVE_ROOT + "/" + pkg + "/auto 2>/dev/null | sort -r | head -1); echo \"save=$N backup=$B\"";
        adbWork.execute(() -> {
            String output = null;
            try { if (AdbClient.available(getApplicationContext())) output = AdbClient.shell(getApplicationContext(), command, 30, 5); }
            catch (IOException | RuntimeException ignored) { }
            final String result = output;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (result == null) { showUninstallPrompt(pkg, label, "unknown", afterwards); return; }
                long newestSave = 0, newestBackup = 0;
                Matcher save = Pattern.compile("save=(\\d+)").matcher(result);
                if (save.find()) newestSave = Long.parseLong(save.group(1)) * 1000L;
                Matcher backup = Pattern.compile("backup=(\\d{8}-\\d{6})").matcher(result);
                if (backup.find()) {
                    try { newestBackup = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).parse(backup.group(1)).getTime() + 1000L; }
                    catch (java.text.ParseException | RuntimeException ignored) { }
                }
                showUninstallPrompt(pkg, label, newestSave == 0 ? "none" : newestBackup >= newestSave ? "backed" : "unsaved", afterwards);
            });
        });
    }

    /**
     * The uninstall window. Always shown, always short. One line says what happens to the
     * save data, and the buttons fit the situation:
     *   "none"    no save data found            -> Uninstall
     *   "backed"  the newest save is backed up  -> Uninstall / Uninstall and delete saves
     *   "unsaved" the newest save is not        -> Back up, then uninstall / delete saves / Just uninstall
     *   "unknown" advanced mode is off          -> Uninstall (the app cannot see or keep saves)
     */
    private void showUninstallPrompt(String pkg, String label, String state, Runnable afterwards) {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(22), dp(18), dp(22), dp(10));
        LinearLayout top = row(Gravity.CENTER_VERTICAL);
        ImageView picture = new ImageView(this);
        picture.setBackground(rounded(SURFACE_ALT, 12));
        picture.setClipToOutline(true);
        loadAppPicture(picture, pkg, dp(6));
        top.addView(picture, params(dp(110), dp(72)));
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        TextView name = text("", 19, TEXT, true);
        name.setText(label);
        name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.END);
        words.addView(name);
        boolean unsaved = state.equals("unsaved"), backed = state.equals("backed"), unknown = state.equals("unknown");
        words.addView(text(unsaved ? "Your latest save is not backed up."
                : backed ? "Your save is backed up and will be kept."
                : unknown ? "Any save data inside it is removed with it."
                : "No save data was found.", 14, unsaved ? UPDATE_COLOR : backed ? GREEN : MUTED, true));
        LinearLayout.LayoutParams wordsParams = new LinearLayout.LayoutParams(0, -2, 1f);
        wordsParams.setMarginStart(dp(16));
        top.addView(words, wordsParams);
        body.addView(top);

        final AlertDialog[] holder = new AlertDialog[1];
        Button keep = button("Back up, then uninstall", ORANGE);
        keep.setOnClickListener(v -> { holder[0].dismiss(); L.toast(this, "Working…", Toast.LENGTH_SHORT);
            adb(autoPack(pkg) + autoPrune(pkg) + "echo done", 180, (o, e) -> silentUninstall(pkg, false, afterwards)); });
        Button wipe = button("Uninstall and delete all saves", Color.rgb(170, 52, 64));
        wipe.setOnClickListener(v -> { holder[0].dismiss(); silentUninstall(pkg, true, afterwards); });
        Button plain = button(unsaved ? "Just uninstall" : "Uninstall", unsaved ? SURFACE_ALT : ORANGE);
        plain.setOnClickListener(v -> {
            holder[0].dismiss();
            if (unknown) plainUninstall(pkg, afterwards); else silentUninstall(pkg, false, afterwards);
        });
        // Only the buttons that make sense for this situation.
        List<Button> choices = new ArrayList<>();
        if (unsaved) choices.add(keep);
        if (!unsaved) choices.add(plain);
        if (unsaved || backed) choices.add(wipe);
        if (unsaved) choices.add(plain);
        for (int i = 0; i < choices.size(); i++) {
            LinearLayout.LayoutParams p = params(-1, dp(52));
            p.topMargin = i == 0 ? dp(18) : dp(8);
            body.addView(choices.get(i), p);
        }
        holder[0] = new Dlg().setView(body).setNegativeButton("Cancel", null).create();
        holder[0].show();
    }

    /** Uninstalls through advanced mode with no further window; falls back to Android's own prompt. */
    private void silentUninstall(String pkg, boolean deleteBackups, Runnable afterwards) {
        adb("pm uninstall " + pkg + " 2>&1" + (deleteBackups ? "; rm -rf " + SAVE_ROOT + "/" + pkg : ""), 120, (output, error) -> {
            if (error != null || output == null || !output.contains("Success")) { plainUninstall(pkg, afterwards); return; }
            launcherApps = null;
            installedVersions.clear();
            renderEntries();
            L.toast(this, "Uninstalled.", Toast.LENGTH_SHORT);
            if (afterwards != null) afterwards.run();
        });
    }

    private void plainUninstall(String pkg, Runnable afterwards) {
        try {
            launcherApps = null;
            startActivity(new Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:" + pkg)));
        } catch (ActivityNotFoundException | SecurityException ex) {
            L.toast(this, "Android could not open the uninstall confirmation.", Toast.LENGTH_LONG);
        }
    }

    // ---- Storage ---------------------------------------------------------------------------

    private static final String[] STORAGE_TABS = {"Games", "Apps", "Tools", "Photos and videos", "Downloads", "Aether Forge"};

    private int storageColor(String tab) {
        switch (tab) {
            case "Games": return Color.rgb(64, 140, 255);
            case "Apps": return Color.rgb(24, 178, 130);
            case "Tools": return Color.rgb(255, 176, 32);
            case "Photos and videos": return Color.rgb(226, 58, 136);
            case "Downloads": return Color.rgb(140, 84, 255);
            case "Aether Forge": return Color.rgb(245, 105, 10);
            default: return Color.rgb(96, 100, 112);
        }
    }

    private static final class StorageRow {
        String key;      // a package name, or a file path
        String title;
        long size;
        boolean app;
    }

    private static void addFiles(File folder, List<StorageRow> into, int depth) {
        File[] children = folder == null ? null : folder.listFiles();
        if (children == null || depth > 3) return;
        for (File child : children) {
            if (child.isDirectory()) { addFiles(child, into, depth + 1); continue; }
            StorageRow row = new StorageRow();
            row.key = child.getPath();
            row.title = child.getName();
            row.size = child.length();
            into.add(row);
        }
    }

    /**
     * One screen for everything that takes space: a single bar coloured by kind, a tab per
     * kind, tick boxes, and "Remove selected" with the total it gives back. Replaces the old
     * storage map and the separate "uninstall several apps" screen.
     */
    private void openStorageMap() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(6), dp(16), dp(6));
        TextView headline = text("Measuring…", 20, TEXT, true);
        body.addView(headline);
        TextView note = hint("");
        body.addView(note);
        LinearLayout bar = row(Gravity.CENTER_VERTICAL);
        bar.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        bar.setBackground(rounded(SURFACE_ALT, 9));
        bar.setClipToOutline(true);
        LinearLayout.LayoutParams barParams = params(-1, dp(18)); barParams.topMargin = dp(8);
        body.addView(bar, barParams);
        android.widget.HorizontalScrollView tabScroll = new android.widget.HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabs = row(Gravity.CENTER_VERTICAL);
        tabs.setPadding(0, dp(10), 0, dp(4));
        tabScroll.addView(tabs);
        body.addView(tabScroll);
        Button remove = button("Remove selected", Color.rgb(170, 52, 64));
        remove.setVisibility(View.GONE);
        LinearLayout.LayoutParams removeParams = params(-1, dp(46)); removeParams.topMargin = dp(4);
        body.addView(remove, removeParams);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        body.addView(list);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        final AlertDialog dialog = new Dlg().setTitle("Storage").setView(scroll).setPositiveButton("Close", null).create();
        dialog.show();

        final Map<String, List<StorageRow>> groups = new LinkedHashMap<>();
        for (String tab : STORAGE_TABS) groups.put(tab, new ArrayList<>());
        final Set<String> chosen = new HashSet<>();
        final String[] current = {"Games"};
        final Runnable[] draw = new Runnable[1];
        final Runnable[] load = new Runnable[1];

        draw[0] = () -> {
            // The bar and the tabs.
            bar.removeAllViews();
            tabs.removeAllViews();
            long total = new File(FILE_ROOT).getTotalSpace(), free = new File(FILE_ROOT).getUsableSpace(), counted = 0;
            for (String tab : STORAGE_TABS) {
                long sum = 0;
                for (StorageRow row : groups.get(tab)) sum += row.size;
                counted += sum;
                if (sum > 0 && total > 0) {
                    View segment = new View(this);
                    segment.setBackgroundColor(storageColor(tab));
                    bar.addView(segment, new LinearLayout.LayoutParams(0, -1, Math.max(0.004f, sum / (float) total)));
                }
                Button chip = launcherChip("", tab.equals(current[0]));
                android.text.SpannableString label = new android.text.SpannableString("●  " + L.t(tab) + "  " + formatBytes(sum));
                label.setSpan(new android.text.style.ForegroundColorSpan(storageColor(tab)), 0, 1, 0);
                chip.setText(label);
                chip.setBackground(tab.equals(current[0]) ? outlined(SURFACE_ALT, storageColor(tab), 21) : outlined(SURFACE_ALT, STROKE, 21));
                chip.setOnClickListener(v -> { current[0] = tab; chosen.clear(); draw[0].run(); });
                tabs.addView(chip);
            }
            long other = Math.max(0, total - free - counted);
            if (other > 0 && total > 0) {
                View segment = new View(this);
                segment.setBackgroundColor(storageColor("Other"));
                bar.addView(segment, new LinearLayout.LayoutParams(0, -1, other / (float) total));
            }
            if (free > 0 && total > 0) bar.addView(new View(this), new LinearLayout.LayoutParams(0, -1, free / (float) total));
            headline.setText(formatBytes(free) + " " + L.t("free of") + " " + formatBytes(total));

            // The list for the chosen tab.
            list.removeAllViews();
            List<StorageRow> rows = groups.get(current[0]);
            rows.sort((a, b) -> Long.compare(b.size, a.size));
            long top = rows.isEmpty() ? 1 : Math.max(1, rows.get(0).size);
            int shown = 0;
            for (StorageRow row : rows) {
                if (++shown > 150) break;
                LinearLayout card = new LinearLayout(this);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setPadding(dp(10), dp(8), dp(12), dp(10));
                GradientDrawable background = outlined(SURFACE, STROKE, 14);
                card.setBackground(background);
                LinearLayout line = row(Gravity.CENTER_VERTICAL);
                final TextView tick = new TextView(this);
                tick.setTextSize(22);
                boolean ticked = chosen.contains(row.key);
                tick.setText(ticked ? "☑" : "☐");
                tick.setTextColor(ticked ? ORANGE : MUTED);
                boolean removable = !row.key.startsWith("#");
                tick.setVisibility(removable ? View.VISIBLE : View.INVISIBLE);
                line.addView(tick, params(dp(36), -2));
                if (row.app) {
                    ImageView picture = new ImageView(this);
                    picture.setBackground(rounded(SURFACE_ALT, 8));
                    picture.setClipToOutline(true);
                    loadAppPicture(picture, row.key, dp(3));
                    line.addView(picture, params(dp(64), dp(42)));
                }
                TextView name = text("", 15, TEXT, true);
                name.setText(row.title);
                name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(0, -2, 1f);
                nameParams.setMarginStart(dp(10));
                line.addView(name, nameParams);
                TextView amount = text("", 15, TEXT, true);
                amount.setText(formatBytes(row.size));
                line.addView(amount, params(-2, -2));
                card.addView(line);
                LinearLayout track = row(Gravity.CENTER_VERTICAL);
                track.setBackground(rounded(SURFACE_ALT, 3));
                float share = Math.max(0.02f, row.size / (float) top);
                View fill = new View(this);
                fill.setBackground(rounded(storageColor(current[0]), 3));
                track.addView(fill, new LinearLayout.LayoutParams(0, dp(6), share));
                track.addView(new View(this), new LinearLayout.LayoutParams(0, dp(6), 1f - share));
                LinearLayout.LayoutParams trackParams = params(-1, dp(6)); trackParams.topMargin = dp(8);
                card.addView(track, trackParams);
                if (removable) card.setOnClickListener(v -> {
                    boolean now = !chosen.remove(row.key);
                    if (now) chosen.add(row.key);
                    tick.setText(now ? "☑" : "☐");
                    tick.setTextColor(now ? ORANGE : MUTED);
                    long sum = 0;
                    for (StorageRow each : rows) if (chosen.contains(each.key)) sum += each.size;
                    remove.setVisibility(chosen.isEmpty() ? View.GONE : View.VISIBLE);
                    remove.setText(L.t("Remove selected") + "  ·  " + chosen.size() + "  ·  " + formatBytes(sum));
                });
                if (row.app) card.setOnLongClickListener(v -> {
                    AppItem item = new AppItem(); item.packageName = row.key; item.label = row.title;
                    dialog.dismiss(); openAppManager(item); return true;
                });
                attachSurfaceHighlight(card, background);
                LinearLayout.LayoutParams cardParams = params(-1, -2); cardParams.topMargin = dp(8);
                list.addView(card, cardParams);
            }
            if (rows.isEmpty()) list.addView(text("Nothing here.", 15, MUTED, false));
            remove.setVisibility(chosen.isEmpty() ? View.GONE : View.VISIBLE);
        };

        remove.setOnClickListener(v -> {
            final List<StorageRow> targets = new ArrayList<>();
            long sum = 0;
            for (StorageRow row : groups.get(current[0])) if (chosen.contains(row.key)) { targets.add(row); sum += row.size; }
            if (targets.isEmpty()) return;
            final boolean apps = targets.get(0).app;
            new Dlg().setTitle(targets.size() + " " + L.t("selected") + "  ·  " + formatBytes(sum))
                    .setMessage(apps ? "Saves are backed up first when advanced mode is on." : "These files will be deleted.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton(apps ? "Uninstall" : "Delete", (d, w) -> {
                        if (apps) {
                            List<String> packages = new ArrayList<>();
                            for (StorageRow row : targets) packages.add(row.key);
                            dialog.dismiss();
                            runBulkUninstall(packages);
                        } else {
                            new Thread(() -> {
                                for (StorageRow row : targets) { File file = new File(row.key); if (file.getPath().startsWith(FILE_ROOT + "/")) deleteTree(file); }
                                runOnUiThread(() -> { chosen.clear(); load[0].run(); });
                            }, "AetherForgeStorageDelete").start();
                        }
                    }).show();
        });

        load[0] = () -> {
            headline.setText(L.t("Measuring…"));
            // App sizes need advanced mode (the game-file and data folders are closed to apps).
            String command = "for d in /sdcard/Android/obb/* /sdcard/Android/data/*; do [ -d \"$d\" ] && echo \"$(du -sk \"$d\" 2>/dev/null | cut -f1) ${d##*/}\"; done";
            adbWork.execute(() -> {
                String output = null;
                try {
                    if (preferences.getBoolean("advanced_connected_once", false) && AdbClient.available(getApplicationContext()))
                        output = AdbClient.shell(getApplicationContext(), command, 180, 5);
                } catch (IOException | RuntimeException ignored) { }
                Map<String, Long> extra = new HashMap<>();
                if (output != null) for (String line : output.split("\n")) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length != 2) continue;
                    try { extra.merge(parts[1], Long.parseLong(parts[0]) * 1024L, Long::sum); } catch (NumberFormatException ignored) { }
                }
                Map<String, List<StorageRow>> fresh = new LinkedHashMap<>();
                for (String tab : STORAGE_TABS) fresh.put(tab, new ArrayList<>());
                try {
                    PackageManager manager = getPackageManager();
                    for (ApplicationInfo info : manager.getInstalledApplications(0)) {
                        if ((info.flags & ApplicationInfo.FLAG_SYSTEM) != 0 || info.packageName.equals(getPackageName())) continue;
                        AppItem item = new AppItem();
                        item.packageName = info.packageName;
                        item.label = String.valueOf(info.loadLabel(manager));
                        String text = (item.packageName + " " + item.label).toLowerCase(Locale.ROOT);
                        for (String word : TOOL_WORDS) if (text.contains(word)) { item.tool = true; break; }
                        if (!item.tool) item.game = info.category == ApplicationInfo.CATEGORY_GAME || looksLikeGame(info);
                        StorageRow row = new StorageRow();
                        row.key = info.packageName;
                        row.title = item.label;
                        row.app = true;
                        row.size = new File(info.sourceDir).length() + extra.getOrDefault(info.packageName, 0L);
                        if (info.splitSourceDirs != null) for (String split : info.splitSourceDirs) row.size += new File(split).length();
                        fresh.get(categoryOf(item)).add(row);
                    }
                } catch (RuntimeException ignored) { }
                if (Environment.isExternalStorageManager()) {
                    addFiles(new File(FILE_ROOT + "/Oculus/Screenshots"), fresh.get("Photos and videos"), 0);
                    addFiles(new File(FILE_ROOT + "/Oculus/VideoShots"), fresh.get("Photos and videos"), 0);
                    addFiles(new File(FILE_ROOT + "/Download"), fresh.get("Downloads"), 0);
                    addFiles(new File(FILE_ROOT + "/AetherForge"), fresh.get("Aether Forge"), 0);
                }
                StorageRow partial = new StorageRow();
                partial.key = "#partial";
                partial.title = L.t("Partial download files").toString();
                partial.size = treeSize(new File(getFilesDir(), "downloads"), 0) + treeSize(new File(getFilesDir(), "manual-installs"), 0);
                if (partial.size > 0) fresh.get("Aether Forge").add(partial);
                final boolean measured = output != null;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    groups.clear();
                    groups.putAll(fresh);
                    note.setText(L.t(measured ? "Tap to tick, then remove. Press and hold an app for more."
                            : "Advanced mode is off, so app sizes show the app file only, not its game files."));
                    draw[0].run();
                });
            });
        };
        load[0].run();
    }


    // ---- My rating and notes ---------------------------------------------------------------

    private int myRating(String gameName) {
        return gameName == null ? 0 : launcherJson("game_ratings").optInt(gameName.toLowerCase(Locale.ROOT), 0);
    }

    /** Five stars and a private note for a game, saved on this headset the moment they change. */
    private View ratingPanel(String gameName) {
        final String key = gameName == null ? "" : gameName.toLowerCase(Locale.ROOT);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        LinearLayout stars = row(Gravity.CENTER_VERTICAL);
        stars.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        final TextView[] views = new TextView[5];
        final Runnable[] paint = new Runnable[1];
        paint[0] = () -> {
            int rating = launcherJson("game_ratings").optInt(key, 0);
            for (int i = 0; i < 5; i++) {
                views[i].setText(i < rating ? "★" : "☆");
                views[i].setTextColor(i < rating ? Color.rgb(255, 196, 48) : MUTED);
            }
        };
        for (int i = 0; i < 5; i++) {
            final int value = i + 1;
            TextView star = new TextView(this);
            star.setTextSize(28);
            star.setPadding(dp(4), 0, dp(6), 0);
            star.setClickable(true);
            star.setFocusable(true);
            star.setOnClickListener(v -> {
                org.json.JSONObject ratings = launcherJson("game_ratings");
                try {
                    // Pressing the same star again clears the rating.
                    if (ratings.optInt(key, 0) == value) ratings.remove(key); else ratings.put(key, value);
                } catch (org.json.JSONException ignored) { }
                preferences.edit().putString("game_ratings", ratings.toString()).apply();
                paint[0].run();
            });
            views[i] = star;
            stars.addView(star);
        }
        paint[0].run();
        TextView label = text("My rating", 13, MUTED, true);
        panel.addView(label);
        panel.addView(stars);
        EditText note = inputBox("My note about this game", false);
        note.setText(launcherJson("game_notes").optString(key, ""));
        note.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                org.json.JSONObject notes = launcherJson("game_notes");
                try {
                    String typed = s.toString().trim();
                    if (typed.isEmpty()) notes.remove(key); else notes.put(key, typed.length() > 300 ? typed.substring(0, 300) : typed);
                } catch (org.json.JSONException ignored) { }
                preferences.edit().putString("game_notes", notes.toString()).apply();
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        panel.addView(note);
        LinearLayout.LayoutParams p = params(-1, -2);
        p.topMargin = dp(14);
        panel.setLayoutParams(p);
        return panel;
    }

    // ---- Back up every game's saves ---------------------------------------------------------

    private void backupAllSaves() {
        new Thread(() -> {
            List<String> packages = new ArrayList<>();
            try {
                for (ApplicationInfo info : getPackageManager().getInstalledApplications(0))
                    if ((info.flags & ApplicationInfo.FLAG_SYSTEM) == 0 && !info.packageName.equals(getPackageName())
                            && info.packageName.matches("[A-Za-z0-9_.]+")) packages.add(info.packageName);
            } catch (RuntimeException ignored) { }
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                new Dlg().setTitle("Back up every game's saves?")
                        .setMessage("Each installed app is checked for save files and a copy is added to its automatic backups. This can take a few minutes.")
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("OK", (d, w) -> {
                            L.toast(this, "Working…", Toast.LENGTH_SHORT);
                            backupNext(packages, 0, 0);
                        }).show();
            });
        }, "AetherForgeBackupAll").start();
    }

    private void backupNext(List<String> packages, int index, int withBackups) {
        if (index >= packages.size()) {
            L.toast(this, "Done. Games with a backup: " + withBackups, Toast.LENGTH_LONG);
            return;
        }
        String pkg = packages.get(index);
        adb(autoPack(pkg) + autoPrune(pkg) + "ls " + SAVE_ROOT + "/" + pkg + "/auto 2>/dev/null | wc -l", 180, (output, error) -> {
            if (error != null) { L.toast(this, error, Toast.LENGTH_LONG); return; }
            boolean has = output != null && output.trim().matches("[1-9]\\d*");
            backupNext(packages, index + 1, withBackups + (has ? 1 : 0));
        });
    }

    // ---- File manager --------------------------------------------------------------------
    // Works with Android's "all files" permission and nothing else. Two folders (Android/data
    // and Android/obb) are closed to every app by the system; those are reached through
    // advanced mode when it is connected, and are simply unavailable otherwise.

    private static final class FileEntry {
        String name;
        boolean directory;
        long size;
        long time;
    }

    private static final String FILE_ROOT = "/storage/emulated/0";
    private String filePath = FILE_ROOT;
    private String fileSort = "Name";
    private String clipPath;
    private boolean clipCut;
    private AlertDialog fileDialog;
    private LinearLayout fileList;
    private TextView filePathView, fileInfoView;
    private EditText fileFilter;

    private static boolean systemClosed(String path) {
        return path.startsWith(FILE_ROOT + "/Android/data") || path.startsWith(FILE_ROOT + "/Android/obb");
    }

    private static boolean safeName(String path) {
        return path != null && !path.contains("'") && !path.contains("\n") && !path.contains("\"") && !path.contains("`") && !path.contains("$");
    }

    private void openFileManager() {
        if (!Environment.isExternalStorageManager()) {
            new Dlg().setTitle("Files").setMessage("To browse the headset's storage, allow this app to manage all files on the next screen, then open Files again.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("OK", (d, w) -> requestObbAccess()).show();
            return;
        }
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(4), dp(14), dp(4));

        android.widget.HorizontalScrollView placeScroll = new android.widget.HorizontalScrollView(this);
        placeScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout places = row(Gravity.CENTER_VERTICAL);
        String[][] shortcuts = new String[][]{{"Storage", FILE_ROOT}, {"Download", FILE_ROOT + "/Download"},
                {"Screenshots", FILE_ROOT + "/Oculus/Screenshots"}, {"Videos", FILE_ROOT + "/Oculus/VideoShots"},
                {"Documents", FILE_ROOT + "/Documents"}, {"Aether Forge", FILE_ROOT + "/AetherForge"},
                {"Game files (obb)", FILE_ROOT + "/Android/obb"}, {"App data", FILE_ROOT + "/Android/data"}};
        for (String[] shortcut : shortcuts) {
            Button chip = launcherChip(shortcut[0], false);
            chip.setOnClickListener(v -> { filePath = shortcut[1]; renderFiles(); });
            places.addView(chip);
        }
        placeScroll.addView(places);
        body.addView(placeScroll);

        filePathView = text("", 13, MUTED, true);
        filePathView.setTextDirection(View.TEXT_DIRECTION_LTR);
        LinearLayout.LayoutParams pathParams = params(-1, -2); pathParams.topMargin = dp(10);
        body.addView(filePathView, pathParams);
        fileInfoView = hint("");
        body.addView(fileInfoView);

        LinearLayout tools = row(Gravity.CENTER_VERTICAL);
        String[] toolNames = new String[]{"Up", "New folder", "Paste", "Sort"};
        for (String toolName : toolNames) {
            Button tool = button(toolName, SURFACE_ALT);
            tool.setTextSize(13);
            compactGlyph(tool);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(42), 1f);
            if (tools.getChildCount() > 0) p.setMarginStart(dp(6));
            tools.addView(tool, p);
            tool.setOnClickListener(v -> {
                switch (toolName) {
                    case "Up":
                        if (!filePath.equals(FILE_ROOT)) { filePath = new File(filePath).getParent(); renderFiles(); }
                        break;
                    case "New folder":
                        askText("New folder", "", name -> {
                            if (name.isEmpty() || name.contains("/") || !safeName(name)) return;
                            fileWork("mkdir -p '" + filePath + "/" + name + "'", () -> new File(filePath, name).mkdirs(), systemClosed(filePath));
                        });
                        break;
                    case "Paste":
                        pasteClip();
                        break;
                    default:
                        fileSort = fileSort.equals("Name") ? "Size" : fileSort.equals("Size") ? "Date" : "Name";
                        L.toast(this, "Sorted by " + fileSort.toLowerCase(Locale.ROOT), Toast.LENGTH_SHORT);
                        renderFiles();
                }
            });
        }
        LinearLayout.LayoutParams toolsParams = params(-1, -2); toolsParams.topMargin = dp(6);
        body.addView(tools, toolsParams);

        fileFilter = inputBox("Filter this folder", false);
        fileFilter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { renderFiles(); }
            @Override public void afterTextChanged(Editable s) { }
        });
        body.addView(fileFilter);

        fileList = new LinearLayout(this);
        fileList.setOrientation(LinearLayout.VERTICAL);
        body.addView(fileList);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        fileDialog = new Dlg().setTitle("Files").setView(scroll).setPositiveButton("Close", null).create();
        fileDialog.setOnDismissListener(d -> { fileList = null; fileDialog = null; });
        fileDialog.show();
        renderFiles();
    }

    /** Reads the current folder (directly, or through advanced mode for the two system-closed ones) and draws it. */
    private void renderFiles() {
        if (fileList == null) return;
        final String path = filePath;
        filePathView.setText(path.equals(FILE_ROOT) ? "/" : path.substring(FILE_ROOT.length()));
        fileList.removeAllViews();
        fileList.addView(text("Loading…", 14, MUTED, false));
        if (systemClosed(path)) {
            if (!safeName(path)) return;
            adb("cd '" + path + "' 2>/dev/null && for f in * .[!.]*; do [ -e \"$f\" ] && stat -c '%F|%s|%Y|%n' \"$f\"; done", 30, (output, error) -> {
                if (fileList == null || !path.equals(filePath)) return;
                if (error != null) {
                    fileList.removeAllViews();
                    fileList.addView(text("Android closes this folder to apps. Switch on advanced mode (the wrench) to open it.", 14, MUTED, false));
                    return;
                }
                List<FileEntry> entries = new ArrayList<>();
                for (String line : output.split("\n")) {
                    String[] parts = line.split("\\|", 4);
                    if (parts.length != 4) continue;
                    FileEntry entry = new FileEntry();
                    entry.directory = parts[0].contains("directory");
                    try { entry.size = Long.parseLong(parts[1].trim()); entry.time = Long.parseLong(parts[2].trim()) * 1000L; }
                    catch (NumberFormatException ignored) { }
                    entry.name = parts[3].trim();
                    if (!entry.name.isEmpty()) entries.add(entry);
                }
                showFiles(path, entries);
            });
            return;
        }
        new Thread(() -> {
            List<FileEntry> entries = new ArrayList<>();
            File[] children = new File(path).listFiles();
            if (children != null) for (File child : children) {
                FileEntry entry = new FileEntry();
                entry.name = child.getName();
                entry.directory = child.isDirectory();
                entry.size = entry.directory ? 0 : child.length();
                entry.time = child.lastModified();
                entries.add(entry);
            }
            final boolean readable = children != null;
            runOnUiThread(() -> {
                if (fileList == null || !path.equals(filePath)) return;
                if (!readable) {
                    fileList.removeAllViews();
                    fileList.addView(text("This folder cannot be opened.", 14, MUTED, false));
                    return;
                }
                showFiles(path, entries);
            });
        }, "AetherForgeFiles").start();
    }

    private static String fileGlyph(FileEntry entry) {
        if (entry.directory) return "📁";
        String name = entry.name.toLowerCase(Locale.ROOT);
        if (name.endsWith(".apk")) return "📦";
        if (name.matches(".*\\.(png|jpg|jpeg|webp|gif|bmp)")) return "🖼";
        if (name.matches(".*\\.(mp4|mkv|webm|mov|avi)")) return "🎬";
        if (name.matches(".*\\.(zip|7z|rar|tar|gz)")) return "🗜";
        if (name.matches(".*\\.(mp3|ogg|wav|flac|m4a)")) return "🎵";
        return "📄";
    }

    private void showFiles(String path, List<FileEntry> entries) {
        fileList.removeAllViews();
        String query = fileFilter == null ? "" : fileFilter.getText().toString().trim().toLowerCase(Locale.ROOT);
        entries.sort((a, b) -> {
            if (a.directory != b.directory) return a.directory ? -1 : 1;
            if (fileSort.equals("Size") && a.size != b.size) return Long.compare(b.size, a.size);
            if (fileSort.equals("Date") && a.time != b.time) return Long.compare(b.time, a.time);
            return a.name.compareToIgnoreCase(b.name);
        });
        long total = 0;
        int shown = 0;
        java.text.SimpleDateFormat date = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        for (FileEntry entry : entries) {
            total += entry.size;
            if (!query.isEmpty() && !entry.name.toLowerCase(Locale.ROOT).contains(query)) continue;
            if (++shown > 400) break;
            LinearLayout line = row(Gravity.CENTER_VERTICAL);
            line.setPadding(dp(10), dp(8), dp(12), dp(8));
            GradientDrawable background = outlined(SURFACE, STROKE, 12);
            line.setBackground(background);
            TextView glyph = new TextView(this);
            glyph.setText(fileGlyph(entry));
            glyph.setTextSize(22);
            line.addView(glyph, params(dp(40), -2));
            LinearLayout copy = new LinearLayout(this);
            copy.setOrientation(LinearLayout.VERTICAL);
            TextView name = text("", 15, TEXT, true);
            name.setText(entry.name);
            name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            name.setTextDirection(View.TEXT_DIRECTION_LTR);
            copy.addView(name);
            TextView meta = text("", 12, MUTED, false);
            meta.setText((entry.directory ? "" : formatBytes(entry.size) + "  ·  ") + (entry.time > 0 ? date.format(new java.util.Date(entry.time)) : ""));
            meta.setTextDirection(View.TEXT_DIRECTION_LTR);
            copy.addView(meta);
            line.addView(copy, new LinearLayout.LayoutParams(0, -2, 1f));
            Button more = button("⋮", SURFACE_ALT);
            more.setTextSize(18);
            compactGlyph(more);
            line.addView(more, params(dp(40), dp(40)));
            final String full = path + "/" + entry.name;
            line.setOnClickListener(v -> { if (entry.directory) { filePath = full; if (fileFilter != null) fileFilter.setText(""); renderFiles(); } else openFile(full, entry); });
            more.setOnClickListener(v -> showFileMenu(v, full, entry));
            line.setOnLongClickListener(v -> { showFileMenu(v, full, entry); return true; });
            attachSurfaceHighlight(line, background);
            LinearLayout.LayoutParams lineParams = params(-1, -2); lineParams.topMargin = dp(6);
            fileList.addView(line, lineParams);
        }
        if (shown == 0) fileList.addView(text(entries.isEmpty() ? "This folder is empty." : "Nothing here matches.", 14, MUTED, false));
        fileInfoView.setText(entries.size() + " " + L.t("items") + (total > 0 ? "  ·  " + formatBytes(total) : "")
                + "  ·  " + formatBytes(new File(FILE_ROOT).getUsableSpace()) + " " + L.t("free on the headset")
                + (clipPath != null ? "\n" + L.t(clipCut ? "Ready to move:" : "Ready to copy:") + " " + clipPath.substring(clipPath.lastIndexOf('/') + 1) : ""));
    }

    private void showFileMenu(View anchor, String full, FileEntry entry) {
        PopupMenu menu = new PopupMenu(this, anchor);
        if (!entry.directory) menu.getMenu().add(L.t("Open")).setOnMenuItemClickListener(m -> { openFile(full, entry); return true; });
        menu.getMenu().add(L.t("Copy")).setOnMenuItemClickListener(m -> { clipPath = full; clipCut = false; renderFiles(); return true; });
        menu.getMenu().add(L.t("Move")).setOnMenuItemClickListener(m -> { clipPath = full; clipCut = true; renderFiles(); return true; });
        menu.getMenu().add(L.t("Rename")).setOnMenuItemClickListener(m -> {
            askText("Rename", entry.name, name -> {
                if (name.isEmpty() || name.equals(entry.name) || name.contains("/") || !safeName(name) || !safeName(full)) return;
                String target = new File(full).getParent() + "/" + name;
                fileWork("mv '" + full + "' '" + target + "'", () -> new File(full).renameTo(new File(target)), systemClosed(full));
            });
            return true;
        });
        if (!entry.directory && entry.name.toLowerCase(Locale.ROOT).endsWith(".zip") && !systemClosed(full))
            menu.getMenu().add(L.t("Extract here")).setOnMenuItemClickListener(m -> { extractZip(full); return true; });
        if (!systemClosed(full) && !(!entry.directory && entry.name.toLowerCase(Locale.ROOT).endsWith(".zip")))
            menu.getMenu().add(L.t("Compress to .zip")).setOnMenuItemClickListener(m -> { compressToZip(full); return true; });
        if (!full.startsWith(FILE_ROOT + "/Download/AetherForge Drop/") && !systemClosed(full)) {
            boolean isShared = dropShared().contains(full);
            menu.getMenu().add(L.t(isShared ? "Stop sharing on Wi-Fi drop" : "Share on Wi-Fi drop")).setOnMenuItemClickListener(m -> {
                Set<String> now = new HashSet<>(dropShared());
                if (isShared) now.remove(full); else now.add(full);
                preferences.edit().putStringSet("drop_shared", now).apply();
                L.toast(this, isShared ? "No longer shared on Wi-Fi drop." : "Shared on Wi-Fi drop: it can be downloaded from there, nothing was copied.", Toast.LENGTH_LONG);
                return true;
            });
        }
        menu.getMenu().add(L.t("Delete")).setOnMenuItemClickListener(m -> { confirmFileDelete(full, entry); return true; });
        menu.show();
    }

    private void pasteClip() {
        if (clipPath == null) { L.toast(this, "Choose Copy or Move on a file first.", Toast.LENGTH_SHORT); return; }
        final String source = clipPath, target = filePath + "/" + source.substring(source.lastIndexOf('/') + 1);
        final boolean cut = clipCut;
        if (!safeName(source) || !safeName(target) || target.equals(source) || target.startsWith(source + "/")) {
            L.toast(this, "It cannot be pasted here.", Toast.LENGTH_SHORT);
            return;
        }
        clipPath = null;
        boolean viaShell = systemClosed(source) || systemClosed(target);
        fileWork((cut ? "mv '" : "cp -r '") + source + "' '" + target + "'", () -> {
            File from = new File(source), to = new File(target);
            if (to.exists()) return false;
            if (cut && from.renameTo(to)) return true;
            if (!copyTree(from, to)) return false;
            return !cut || deleteTree(from);
        }, viaShell);
    }

    /**
     * Copies a file or folder into the Wi-Fi drop folder, where a phone or PC can download it
     * (a folder as one .zip). The original stays where it is; a name already there gets " (2)".
     */
    /** What Files has shared on Wi-Fi drop (paths), offered there without copying. */
    private Set<String> dropShared() {
        return preferences.getStringSet("drop_shared", new HashSet<>());
    }

    /** The shared items that still exist, in a steady order. */
    private List<File> sharedDropFiles() {
        List<String> paths = new ArrayList<>(dropShared());
        java.util.Collections.sort(paths);
        List<File> files = new ArrayList<>();
        for (String path : paths) {
            File file = new File(path);
            if (file.exists() && safeName(path) && !systemClosed(path)) files.add(file);
        }
        return files;
    }

    private void sendToDrop(String source) {
        if (!Environment.isExternalStorageManager()) {
            L.toast(this, "Allow All files access first: Settings, Permissions.", Toast.LENGTH_LONG);
            return;
        }
        final String dropFolder = FILE_ROOT + "/Download/AetherForge Drop";
        String name = source.substring(source.lastIndexOf('/') + 1);
        String target = dropFolder + "/" + name;
        int dot = new File(source).isDirectory() ? -1 : name.lastIndexOf('.');
        for (int n = 2; new File(target).exists() && n < 1000; n++)
            target = dropFolder + "/" + (dot > 0 ? name.substring(0, dot) + " (" + n + ")" + name.substring(dot) : name + " (" + n + ")");
        final String to = target;
        if (!safeName(source) || !safeName(to) || to.startsWith(source + "/")) { L.toast(this, "It cannot be sent.", Toast.LENGTH_SHORT); return; }
        fileWork("mkdir -p '" + dropFolder + "' && cp -r '" + source + "' '" + to + "'", () -> {
            File folder = new File(dropFolder);
            if (!folder.isDirectory() && !folder.mkdirs()) return false;
            return copyTree(new File(source), new File(to));
        }, systemClosed(source));
    }

    private interface FileJob { boolean run() throws IOException; }

    /** Runs one file operation off the main thread (directly, or as a shell command through advanced mode), then refreshes. */
    private void fileWork(String shellCommand, FileJob direct, boolean viaShell) {
        L.toast(this, "Working…", Toast.LENGTH_SHORT);
        if (viaShell) {
            adb(shellCommand + " && echo __ok", 600, (output, error) -> {
                L.toast(this, error != null ? error : output != null && output.contains("__ok") ? "Done." : "That did not work.", Toast.LENGTH_LONG);
                renderFiles();
            });
            return;
        }
        new Thread(() -> {
            boolean ok;
            try { ok = direct.run(); } catch (IOException | RuntimeException ex) { ok = false; }
            final boolean done = ok;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                L.toast(this, done ? "Done." : "That did not work.", Toast.LENGTH_LONG);
                renderFiles();
            });
        }, "AetherForgeFileJob").start();
    }

    private static boolean deleteTree(File file) {
        File[] children = file.listFiles();
        if (children != null) for (File child : children) deleteTree(child);
        return file.delete() || !file.exists();
    }

    private static boolean copyTree(File from, File to) throws IOException {
        if (from.isDirectory()) {
            if (!to.mkdirs() && !to.isDirectory()) return false;
            File[] children = from.listFiles();
            if (children != null) for (File child : children) if (!copyTree(child, new File(to, child.getName()))) return false;
            return true;
        }
        try (FileInputStream input = new FileInputStream(from); java.io.FileOutputStream output = new java.io.FileOutputStream(to)) {
            byte[] buffer = new byte[256 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
        }
        return true;
    }

    /**
     * Packs a file or folder into "<name>.zip" next to it (folders keep their own name at the
     * top inside the zip). The original stays. A name already taken gets " (2)".
     */
    private void compressToZip(String sourcePath) {
        final File source = new File(sourcePath);
        File parent = source.getParentFile();
        if (parent == null) return;
        String base = source.getName();
        File zip = new File(parent, base + ".zip");
        for (int n = 2; zip.exists() && n < 1000; n++) zip = new File(parent, base + " (" + n + ").zip");
        if (source.length() > 0 && parent.getUsableSpace() < 200L * 1024L * 1024L) {
            L.toast(this, "There is not enough free space here.", Toast.LENGTH_LONG);
            return;
        }
        final File target = zip;
        fileWork("", () -> {
            File partial = new File(target.getPath() + ".part");
            boolean done = false;
            try (java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(
                    new java.io.BufferedOutputStream(new FileOutputStream(partial), 256 * 1024))) {
                out.setLevel(java.util.zip.Deflater.BEST_SPEED);
                File root = source.getCanonicalFile();
                zipInto(out, root, root.getParentFile().getPath().length() + 1, root.isDirectory() ? root.getPath() + File.separator : root.getPath(), 0);
                done = true;
            } finally {
                if (!done) partial.delete();
            }
            return partial.renameTo(target) || (partial.delete() && false);
        }, false);
    }

    private static void zipInto(java.util.zip.ZipOutputStream out, File file, int cut, String rootPrefix, int depth) throws IOException {
        if (depth > 30) return;
        File real = file.getCanonicalFile();
        if (!real.getPath().startsWith(rootPrefix) && !real.getPath().equals(rootPrefix.endsWith(File.separator)
                ? rootPrefix.substring(0, rootPrefix.length() - 1) : rootPrefix)) return; // a link pointing elsewhere
        String name = real.getPath().substring(cut).replace(File.separatorChar, '/');
        if (real.isDirectory()) {
            out.putNextEntry(new java.util.zip.ZipEntry(name + "/"));
            out.closeEntry();
            File[] children = real.listFiles();
            if (children == null) return;
            java.util.Arrays.sort(children);
            for (File child : children) zipInto(out, child, cut, rootPrefix, depth + 1);
        } else if (real.isFile()) {
            java.util.zip.ZipEntry entry = new java.util.zip.ZipEntry(name);
            entry.setTime(real.lastModified());
            out.putNextEntry(entry);
            try (FileInputStream input = new FileInputStream(real)) {
                byte[] buffer = new byte[256 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) out.write(buffer, 0, count);
            }
            out.closeEntry();
        }
    }

    private void extractZip(String zipPath) {
        final File zip = new File(zipPath);
        String base = zip.getName().replaceAll("(?i)\\.zip$", "");
        final File target = new File(zip.getParentFile(), base.isEmpty() ? "extracted" : base);
        fileWork("", () -> {
            if (!target.mkdirs() && !target.isDirectory()) return false;
            String root = target.getCanonicalPath() + File.separator;
            try (java.util.zip.ZipInputStream input = new java.util.zip.ZipInputStream(new java.io.BufferedInputStream(new FileInputStream(zip)))) {
                java.util.zip.ZipEntry entry;
                byte[] buffer = new byte[256 * 1024];
                while ((entry = input.getNextEntry()) != null) {
                    File out = new File(target, entry.getName());
                    // Never let an archive write outside its own folder.
                    if (!out.getCanonicalPath().startsWith(root)) continue;
                    if (entry.isDirectory()) { out.mkdirs(); continue; }
                    File parent = out.getParentFile();
                    if (parent != null) parent.mkdirs();
                    try (java.io.FileOutputStream output = new java.io.FileOutputStream(out)) {
                        int count;
                        while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                    }
                }
            }
            // A zip that holds one folder with the zip's own name would give "Name/Name/...":
            // lift that inner folder's contents up one level.
            File[] inside = target.listFiles();
            if (inside != null && inside.length == 1 && inside[0].isDirectory() && inside[0].getName().equals(target.getName())) {
                File inner = inside[0];
                File moved = new File(target, ".aetherforge-lift");
                if (inner.renameTo(moved)) {
                    File[] children = moved.listFiles();
                    if (children != null) for (File child : children) child.renameTo(new File(target, child.getName()));
                    moved.delete();
                }
            }
            return true;
        }, false);
    }

    /** Opens a file by what it is: installs an APK, shows a picture or a small text file, offers to unpack a zip. */
    private void openFile(String full, FileEntry entry) {
        String name = entry.name.toLowerCase(Locale.ROOT);
        if (systemClosed(full)) { L.toast(this, "Copy it out of this folder to open it.", Toast.LENGTH_LONG); return; }
        if (name.endsWith(".apk")) {
            new Dlg().setTitle("Install this app?").setMessage(entry.name)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Install", (d, w) -> {
                        if (fileDialog != null) fileDialog.dismiss();
                        importManualApk(Uri.fromFile(new File(full)));
                    }).show();
        } else if (name.matches(".*\\.(png|jpg|jpeg|webp|gif|bmp)")) {
            ImageView view = new ImageView(this);
            view.setAdjustViewBounds(true);
            view.setPadding(dp(10), dp(10), dp(10), dp(10));
            new Dlg().setTitle(entry.name).setView(view).setPositiveButton("Close", null).show();
            artwork.execute(() -> {
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(full, bounds);
                int sample = 1;
                while (bounds.outWidth / sample > 1600 || bounds.outHeight / sample > 1600) sample *= 2;
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = sample;
                Bitmap bitmap = null;
                try { bitmap = BitmapFactory.decodeFile(full, options); } catch (RuntimeException | OutOfMemoryError ignored) { }
                final Bitmap loaded = bitmap;
                view.post(() -> { if (loaded != null) view.setImageBitmap(loaded); });
            });
        } else if (name.matches(".*\\.(txt|json|xml|log|cfg|ini|md|csv|yml|yaml|properties|sh)") && entry.size <= 512 * 1024) {
            TextView view = new TextView(this);
            view.setTextSize(13);
            view.setTextColor(TEXT);
            view.setTypeface(android.graphics.Typeface.MONOSPACE);
            view.setTextIsSelectable(true);
            view.setTextDirection(View.TEXT_DIRECTION_LTR);
            view.setPadding(dp(18), dp(10), dp(18), dp(10));
            ScrollView scroll = new ScrollView(this);
            scroll.addView(view);
            new Dlg().setTitle(entry.name).setView(scroll).setPositiveButton("Close", null).show();
            new Thread(() -> {
                String content;
                try (FileInputStream input = new FileInputStream(full)) {
                    byte[] bytes = new byte[(int) Math.min(entry.size, 512 * 1024)];
                    int offset = 0, count;
                    while (offset < bytes.length && (count = input.read(bytes, offset, bytes.length - offset)) > 0) offset += count;
                    content = new String(bytes, 0, offset, StandardCharsets.UTF_8);
                } catch (IOException | RuntimeException ex) { content = ""; }
                final String shown = content;
                view.post(() -> view.setText(shown));
            }, "AetherForgeFileText").start();
        } else if (name.endsWith(".zip")) {
            new Dlg().setTitle("Extract this archive?").setMessage(entry.name)
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Extract here", (d, w) -> extractZip(full)).show();
        } else {
            L.toast(this, formatBytes(entry.size) + "  ·  " + L.t("This kind of file cannot be opened here."), Toast.LENGTH_LONG);
        }
    }

    // ---- Toolbox -------------------------------------------------------------------------

    private void openToolbox() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(4), dp(14), dp(4));
        AlertDialog[] holder = new AlertDialog[1];
        String[][] tools = new String[][]{
                {"Files", "Browse, copy, move, rename and delete anything on the headset."},
                {"Wi-Fi drop", "Send files and text from a phone or PC browser. No cable."},
                {"Back up an app", "Save an installed app's APK and game files to a folder."},
                {"Storage", "One bar for everything. Tick apps or files and remove them together."},
                {"Clean up leftovers", "Find folders left behind by apps you already removed."},

                {"Game saves", "Slots, automatic backups and bringing in a save."},
                {"Your play time", "Chart, milestones and most played."},
                {"Wireless ADB for a PC", "Let a PC use ADB on this headset over Wi-Fi, no cable."}};
        Runnable[] runs = new Runnable[]{this::openFileManager, this::openFileDrop,
                () -> pickApp("Choose an app", this::backupApp), this::openStorageMap, this::openCleaner,
                this::openSavePicker, this::openStats, this::openWirelessAdb};
        for (int i = 0; i < tools.length; i++) {
            final Runnable run = runs[i];
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(16), dp(12), dp(16), dp(12));
            GradientDrawable background = outlined(SURFACE, STROKE, 14);
            card.setBackground(background);
            card.addView(text(tools[i][0], 16, TEXT, true));
            card.addView(text(tools[i][1], 13, MUTED, false));
            card.setOnClickListener(v -> { if (holder[0] != null) holder[0].dismiss(); run.run(); });
            attachSurfaceHighlight(card, background);
            LinearLayout.LayoutParams p = params(-1, -2); p.topMargin = dp(8);
            body.addView(card, p);
            entrance(card);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        holder[0] = new Dlg().setTitle("Tools").setView(scroll).setPositiveButton("Close", null).create();
        holder[0].show();
    }

    // ---- Wireless ADB for a PC -------------------------------------------------------------

    /** Opens the headset's debugging port to the Wi-Fi so a PC can "adb connect" with no cable. Lasts until a restart. */
    private void openWirelessAdb() {
        final String address = wifiAddress();
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(8), dp(18), dp(6));
        body.addView(hint("Lets a PC on the same Wi-Fi use ADB on this headset with no cable. It needs advanced mode to be connected, and it stays on until the headset restarts."));
        TextView command = text("", 22, TEXT, true);
        command.setTextDirection(View.TEXT_DIRECTION_LTR);
        command.setTextIsSelectable(true);
        command.setText(address == null ? "" : "adb connect " + address + ":5555");
        body.addView(command);
        TextView status = hint(address == null ? "Connect the headset to Wi-Fi first." : "Press Switch on, then run the command above on the PC.");
        body.addView(status);
        body.addView(hint("Anyone on this Wi-Fi can then ask to connect. The headset still shows its allow window for a PC it does not know. Use it on networks you trust."));
        new Dlg().setTitle("Wireless ADB for a PC").setView(body)
                .setNegativeButton("Close", null)
                .setPositiveButton("Switch on", (d, w) -> {
                    if (address == null) return;
                    L.toast(this, "Working…", Toast.LENGTH_SHORT);
                    adbWork.execute(() -> {
                        String result;
                        try {
                            AdbClient.service(getApplicationContext(), "tcpip:5555", 15, 45);
                            AdbClient.disconnect(); // the debugging service restarts itself to open the port
                            result = "Switched on. On the PC run: adb connect " + address + ":5555";
                        } catch (AdbClient.SetupNeeded | AdbClient.ApprovalNeeded | java.net.ConnectException ex) {
                            result = "Advanced mode is not connected. Open the wrench and press Connect first.";
                        } catch (IOException | RuntimeException ex) {
                            // The service drops the connection as it restarts, which is the normal sign it worked.
                            AdbClient.disconnect();
                            result = "Switched on. On the PC run: adb connect " + address + ":5555";
                        }
                        final String message = result;
                        runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) new Dlg().setTitle("Wireless ADB for a PC").setMessage(message).setPositiveButton("Close", null).show(); });
                    });
                }).show();
    }

    // ---- Wi-Fi drop ------------------------------------------------------------------------

    private DropServer dropServer;

    private static String wifiAddress() {
        try {
            for (java.net.NetworkInterface network : Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
                if (!network.isUp() || network.isLoopback()) continue;
                for (java.net.InetAddress address : Collections.list(network.getInetAddresses()))
                    if (address instanceof java.net.Inet4Address && !address.isLoopbackAddress()) return address.getHostAddress();
            }
        } catch (java.net.SocketException | RuntimeException ignored) { }
        return null;
    }

    /** Opens the drop screen and runs the little web server for exactly as long as it is open. */
    private void openFileDrop() {
        final File folder = Environment.isExternalStorageManager()
                ? new File(FILE_ROOT + "/Download/AetherForge Drop") : new File(getExternalFilesDir(null), "Drop");
        if (!folder.mkdirs() && !folder.isDirectory()) { L.toast(this, "The drop folder could not be created.", Toast.LENGTH_LONG); return; }
        String address = wifiAddress();
        if (address == null) { L.toast(this, "Connect the headset to Wi-Fi first.", Toast.LENGTH_LONG); return; }
        final String pin = String.format(Locale.ROOT, "%04d", new java.security.SecureRandom().nextInt(10000));

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(6), dp(16), dp(6));
        body.addView(hint("On a phone or PC on the same Wi-Fi, open this address in a browser:"));
        TextView link = text("", 26, TEXT, true);
        link.setTextDirection(View.TEXT_DIRECTION_LTR);
        link.setTextIsSelectable(true);
        body.addView(link);
        body.addView(hint("Leave this screen open while you send. Closing it switches the link off. Files arrive in: " + folder.getPath().replace(FILE_ROOT, "")));
        TextView textLabel = text("Text received", 15, TEXT, true);
        LinearLayout.LayoutParams textLabelParams = params(-1, -2); textLabelParams.topMargin = dp(12);
        body.addView(textLabel, textLabelParams);
        TextView received = text("", 14, MUTED, false);
        received.setText(L.t("Nothing yet. Text you send is copied to the headset's clipboard, ready to paste."));
        received.setTextIsSelectable(true);
        body.addView(received);
        TextView filesLabel = text("Files received", 15, TEXT, true);
        LinearLayout.LayoutParams filesLabelParams = params(-1, -2); filesLabelParams.topMargin = dp(12);
        body.addView(filesLabel, filesLabelParams);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        body.addView(list);
        list.addView(text("Nothing yet.", 14, MUTED, false));
        final boolean[] first = {true};

        // Shared from Files: listed here, each with a button to stop sharing it.
        final List<File> sharedNow = sharedDropFiles();
        if (!sharedNow.isEmpty()) {
            TextView sharedLabel = text("Shared from Files", 15, TEXT, true);
            LinearLayout.LayoutParams sharedLabelParams = params(-1, -2); sharedLabelParams.topMargin = dp(12);
            body.addView(sharedLabel, sharedLabelParams);
            body.addView(hint("Downloaded straight from where they are on the headset: nothing is copied."));
            for (File item : sharedNow) {
                LinearLayout line = row(Gravity.CENTER_VERTICAL);
                TextView name = text("", 14, TEXT, false);
                name.setText((item.isDirectory() ? "\uD83D\uDCC1 " : "\uD83D\uDD17 ") + item.getName());
                name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                line.addView(name, new LinearLayout.LayoutParams(0, -2, 1f));
                Button stop = button("Stop sharing", SURFACE_ALT);
                stop.setTextSize(13); compactGlyph(stop);
                stop.setOnClickListener(v -> {
                    Set<String> now = new HashSet<>(dropShared());
                    now.remove(item.getPath());
                    preferences.edit().putStringSet("drop_shared", now).apply();
                    line.setVisibility(View.GONE);
                });
                line.addView(stop, params(-2, dp(38)));
                body.addView(line, params(-1, -2));
            }
        }
        DropServer server = new DropServer(folder, pin, new DropServer.Listener() {
            @Override public void onFile(File file) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (first[0]) { list.removeAllViews(); first[0] = false; }
                    FileEntry entry = new FileEntry();
                    entry.name = file.getName();
                    entry.size = file.length();
                    Button row = settingsButton("", v -> openFile(file.getPath(), entry));
                    row.setText(fileGlyph(entry) + "  " + file.getName() + "   ·   " + formatBytes(file.length()));
                    row.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                    row.setPadding(dp(14), 0, dp(14), 0);
                    list.addView(row, 0);
                    L.toast(MainActivity.this, "Received: " + file.getName(), Toast.LENGTH_SHORT);
                });
            }
            @Override public void onText(String value) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    try {
                        android.content.ClipboardManager clipboard = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                        if (clipboard != null) clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Aether Forge drop", value));
                    } catch (RuntimeException ignored) { }
                    received.setTextColor(TEXT);
                    received.setText(value);
                    L.toast(MainActivity.this, "Text received and copied.", Toast.LENGTH_SHORT);
                });
            }
        }, this::sharedDropFiles);
        int port;
        try { port = server.start(); }
        catch (IOException ex) { L.toast(this, "The link could not be started.", Toast.LENGTH_LONG); return; }
        dropServer = server;
        link.setText("http://" + address + ":" + port + "/?k=" + pin);
        // The same address as a QR code; press it for a large one that is easy to scan.
        try {
            body.addView(qrView(link.getText().toString()), body.indexOfChild(link) + 1);
            body.addView(hint("Or scan this with your phone's camera. Press the code to make it bigger."), body.indexOfChild(link) + 2);
        } catch (RuntimeException ignored) { }
        // Taking the headset off to walk to the PC must not put it to sleep mid-transfer.
        final boolean keptAwake = QuestKeepAwake.enabled(this) && QuestKeepAwake.begin(this);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        AlertDialog dialog = new Dlg().setTitle("Wi-Fi drop").setView(scroll)
                .setNeutralButton("Open the folder", (d, w) -> { filePath = folder.getPath(); openFileManager(); })
                .setPositiveButton("Close", null).create();
        dialog.setOnDismissListener(d -> {
            server.stop();
            if (dropServer == server) dropServer = null;
            if (keptAwake && !TransferKeepAliveService.hasSavedWork(this)) QuestKeepAwake.end(this);
        });
        dialog.show();
    }

    // ---- Back up an app --------------------------------------------------------------------

    /** Copies an app's APK (and split APKs) with no special access; its game files (obb) too when advanced mode is on. */
    private void backupApp(AppItem app) {
        final String pkg = app.packageName;
        if (!Environment.isExternalStorageManager()) {
            new Dlg().setTitle("Back up an app").setMessage("To save the backup where you can reach it, allow this app to manage all files on the next screen, then try again.")
                    .setNegativeButton("Cancel", null).setPositiveButton("OK", (d, w) -> requestObbAccess()).show();
            return;
        }
        L.toast(this, "Working…", Toast.LENGTH_SHORT);
        new Thread(() -> {
            String safeLabel = app.label.replaceAll("[^A-Za-z0-9 ._-]", "").trim();
            final File target = new File(FILE_ROOT + "/AetherForge/App backups/" + (safeLabel.isEmpty() ? pkg : safeLabel + " (" + pkg + ")"));
            boolean ok = false;
            long bytes = 0;
            try {
                ApplicationInfo info = getPackageManager().getApplicationInfo(pkg, 0);
                if (target.mkdirs() || target.isDirectory()) {
                    List<String> sources = new ArrayList<>();
                    sources.add(info.sourceDir);
                    if (info.splitSourceDirs != null) Collections.addAll(sources, info.splitSourceDirs);
                    ok = true;
                    for (String source : sources) {
                        File from = new File(source);
                        ok &= copyTree(from, new File(target, sources.size() == 1 ? pkg + ".apk" : from.getName()));
                        bytes += from.length();
                    }
                }
            } catch (PackageManager.NameNotFoundException | IOException | RuntimeException ex) { ok = false; }
            final boolean apkDone = ok;
            final long apkBytes = bytes;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!apkDone) { L.toast(this, "The app could not be backed up.", Toast.LENGTH_LONG); return; }
                String where = target.getPath().replace(FILE_ROOT, "");
                // Game files live in a folder Android closes to apps; copy them too if advanced mode can.
                if (preferences.getBoolean("advanced_connected_once", false) && pkg.matches("[A-Za-z0-9_.]+") && safeName(target.getPath())) {
                    adbWork.execute(() -> {
                        String note = "";
                        try {
                            if (AdbClient.available(getApplicationContext())) {
                                String out = AdbClient.shell(getApplicationContext(), "[ -d /sdcard/Android/obb/" + pkg + " ] && cp -r /sdcard/Android/obb/" + pkg
                                        + " '" + target.getPath() + "/obb' && echo __obb", 1800, 5);
                                if (out.contains("__obb")) note = " + obb";
                            }
                        } catch (IOException | RuntimeException ignored) { }
                        final String suffix = note;
                        runOnUiThread(() -> L.toast(this, L.t("Backed up to") + " " + where + " (APK " + formatBytes(apkBytes) + suffix + ")", Toast.LENGTH_LONG));
                    });
                } else {
                    L.toast(this, L.t("Backed up to") + " " + where + " (APK " + formatBytes(apkBytes) + ")", Toast.LENGTH_LONG);
                }
            });
        }, "AetherForgeAppBackup").start();
    }

    // ---- Uninstall several apps ------------------------------------------------------------

    private final List<String> uninstallQueue = new ArrayList<>();
    private long uninstallFreeBefore = -1;

    private void openBulkUninstall() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(4), dp(14), dp(4));
        TextView summary = text("Loading your apps…", 15, TEXT, true);
        body.addView(summary);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        body.addView(list);
        final Set<String> chosen = new HashSet<>();
        final Map<String, String> labels = new HashMap<>();
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        AlertDialog dialog = new Dlg().setTitle("Uninstall several apps").setView(scroll)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Uninstall selected", (d, w) -> {
                    if (chosen.isEmpty()) return;
                    StringBuilder names = new StringBuilder();
                    for (String pkg : chosen) names.append("• ").append(labels.get(pkg)).append('\n');
                    new Dlg().setTitle("Uninstall these apps?")
                            .setMessage(names + "\n" + L.t("Their data on this headset is removed with them. Saves are backed up first when advanced mode is on."))
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Uninstall", (d2, w2) -> runBulkUninstall(new ArrayList<>(chosen))).show();
                }).create();
        dialog.show();
        new Thread(() -> {
            List<AppItem> apps = new ArrayList<>();
            try {
                PackageManager manager = getPackageManager();
                for (ApplicationInfo info : manager.getInstalledApplications(0)) {
                    if ((info.flags & ApplicationInfo.FLAG_SYSTEM) != 0 || info.packageName.equals(getPackageName())) continue;
                    AppItem item = new AppItem();
                    item.packageName = info.packageName;
                    item.label = String.valueOf(info.loadLabel(manager));
                    apps.add(item);
                }
            } catch (RuntimeException ignored) { }
            apps.sort((a, b) -> a.label.compareToIgnoreCase(b.label));
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                summary.setText(L.t("Tick the apps to remove."));
                for (AppItem item : apps) {
                    labels.put(item.packageName, item.label);
                    LinearLayout line = row(Gravity.CENTER_VERTICAL);
                    final TextView tick = new TextView(this);
                    tick.setTextSize(22);
                    tick.setText("☐");
                    tick.setTextColor(MUTED);
                    LinearLayout.LayoutParams tickParams = params(dp(40), -2); tickParams.topMargin = dp(8);
                    line.addView(tick, tickParams);
                    line.addView(appRow(item, v -> {
                        boolean now = !chosen.remove(item.packageName);
                        if (now) chosen.add(item.packageName);
                        tick.setText(now ? "☑" : "☐");
                        tick.setTextColor(now ? ORANGE : MUTED);
                        summary.setText(chosen.isEmpty() ? L.t("Tick the apps to remove.") : chosen.size() + " " + L.t("selected"));
                    }), new LinearLayout.LayoutParams(0, -2, 1f));
                    list.addView(line);
                }
            });
        }, "AetherForgeBulkList").start();
    }

    /** Silent through advanced mode when it is on; otherwise Android asks about each app in turn. */
    private void runBulkUninstall(List<String> packages) {
        uninstallFreeBefore = getFilesDir().getUsableSpace();
        L.toast(this, "Working…", Toast.LENGTH_SHORT);
        adbWork.execute(() -> {
            boolean silent = false;
            try { silent = preferences.getBoolean("advanced_connected_once", false) && AdbClient.available(getApplicationContext()); }
            catch (RuntimeException ignored) { }
            if (silent) {
                int removed = 0;
                for (String pkg : packages) {
                    if (!pkg.matches("[A-Za-z0-9_.]+")) continue;
                    autoBackupBlocking(pkg);
                    try { if (AdbClient.shell(getApplicationContext(), "pm uninstall " + pkg + " 2>&1", 120, 5).contains("Success")) removed++; }
                    catch (IOException | RuntimeException ignored) { }
                }
                final int count = removed;
                runOnUiThread(() -> finishBulkUninstall(count));
            } else {
                runOnUiThread(() -> { uninstallQueue.clear(); uninstallQueue.addAll(packages); uninstallPrompting = true; nextQueuedUninstall(); });
            }
        });
    }

    private boolean uninstallPrompting;

    /** Called when this app comes back to the front: carries on with the next app Android should ask about. */
    private void nextQueuedUninstall() {
        if (uninstallQueue.isEmpty()) {
            uninstallPrompting = false;
            if (uninstallFreeBefore >= 0) finishBulkUninstall(-1);
            return;
        }
        String pkg = uninstallQueue.remove(0);
        try { startActivity(new Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.parse("package:" + pkg))); }
        catch (ActivityNotFoundException | SecurityException ex) { nextQueuedUninstall(); }
    }

    private void finishBulkUninstall(int removed) {
        long before = uninstallFreeBefore;
        uninstallFreeBefore = -1;
        launcherApps = null;
        installedVersions.clear();
        renderEntries();
        long freed = Math.max(0, getFilesDir().getUsableSpace() - before);
        new Dlg().setTitle("Done").setMessage((removed >= 0 ? L.t("Apps removed:") + " " + removed + "\n" : "")
                        + L.t("Space freed:") + " " + formatBytes(freed))
                .setPositiveButton("Close", null).show();
    }

    // ---- Clean up leftovers ----------------------------------------------------------------

    /** Folders in Android/data and Android/obb whose app is no longer installed. Each is shown, sized and confirmed. */
    private void openCleaner() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(4), dp(14), dp(4));
        TextView summary = text("Looking for leftovers…", 15, TEXT, true);
        body.addView(summary);
        body.addView(hint("These folders belong to apps that are not installed any more. Nothing is deleted until you confirm it."));
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        body.addView(list);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        AlertDialog dialog = new Dlg().setTitle("Clean up leftovers").setView(scroll).setPositiveButton("Close", null).create();
        dialog.show();
        final Runnable[] scan = new Runnable[1];
        scan[0] = () -> {
            summary.setText(L.t("Looking for leftovers…"));
            list.removeAllViews();
            adb("for d in /sdcard/Android/obb/* /sdcard/Android/data/*; do [ -d \"$d\" ] && echo \"$(du -sk \"$d\" 2>/dev/null | cut -f1)|$d\"; done", 180, (output, error) -> {
                if (error != null) { summary.setText(L.t("This needs advanced mode: Android closes these folders to apps.") + "\n" + L.t(error)); return; }
                PackageManager manager = getPackageManager();
                final List<String[]> found = new ArrayList<>();
                long total = 0;
                for (String line : output.split("\n")) {
                    String[] parts = line.trim().split("\\|", 2);
                    if (parts.length != 2) continue;
                    String path = parts[1].trim(), name = path.substring(path.lastIndexOf('/') + 1);
                    if (!name.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+") || !safeName(path)) continue;
                    try { manager.getPackageInfo(name, 0); continue; } // still installed: not a leftover
                    catch (PackageManager.NameNotFoundException ex) { /* a leftover */ }
                    long size = 0;
                    try { size = Long.parseLong(parts[0].trim()) * 1024L; } catch (NumberFormatException ignored) { }
                    total += size;
                    found.add(new String[]{path, name, Long.toString(size)});
                }
                found.sort((a, b) -> Long.compare(Long.parseLong(b[2]), Long.parseLong(a[2])));
                summary.setText(found.isEmpty() ? L.t("No leftovers found.")
                        : found.size() + " " + L.t("leftover folders") + "  ·  " + formatBytes(total));
                for (String[] item : found) {
                    LinearLayout line = row(Gravity.CENTER_VERTICAL);
                    line.setPadding(dp(12), dp(10), dp(10), dp(10));
                    line.setBackground(outlined(SURFACE, STROKE, 12));
                    LinearLayout copy = new LinearLayout(this);
                    copy.setOrientation(LinearLayout.VERTICAL);
                    TextView name = text("", 14, TEXT, true);
                    name.setText(item[1]);
                    name.setTextDirection(View.TEXT_DIRECTION_LTR);
                    name.setSingleLine(true); name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
                    copy.addView(name);
                    TextView meta = text("", 12, MUTED, false);
                    meta.setText(formatBytes(Long.parseLong(item[2])) + "  ·  " + L.t(item[0].contains("/Android/obb/") ? "Game files of a removed app" : "Data of a removed app"));
                    copy.addView(meta);
                    line.addView(copy, new LinearLayout.LayoutParams(0, -2, 1f));
                    Button delete = button("Delete", Color.rgb(157, 61, 68));
                    delete.setTextSize(13);
                    compactGlyph(delete);
                    delete.setOnClickListener(v -> new Dlg().setTitle("Delete this leftover?")
                            .setMessage(item[0].replace("/sdcard", "") + "\n" + formatBytes(Long.parseLong(item[2])) + "\n\n" + L.t("This cannot be undone."))
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Delete", (d, w) -> adb("rm -rf '" + item[0] + "' && echo __ok", 300, (o, e) -> {
                                L.toast(this, e != null ? e : "Deleted.", Toast.LENGTH_SHORT);
                                scan[0].run();
                            })).show());
                    line.addView(delete, params(dp(96), dp(40)));
                    LinearLayout.LayoutParams lineParams = params(-1, -2); lineParams.topMargin = dp(8);
                    list.addView(line, lineParams);
                }
                if (found.size() > 1) {
                    final long sum = total;
                    list.addView(settingsButton("Delete all of them", v -> new Dlg().setTitle("Delete all leftovers?")
                            .setMessage(found.size() + " " + L.t("leftover folders") + "  ·  " + formatBytes(sum) + "\n\n" + L.t("This cannot be undone."))
                            .setNegativeButton("Cancel", null)
                            .setPositiveButton("Delete all", (d, w) -> {
                                StringBuilder command = new StringBuilder();
                                for (String[] item : found) command.append("rm -rf '").append(item[0]).append("'; ");
                                adb(command + "echo __ok", 900, (o, e) -> {
                                    L.toast(this, e != null ? e : "Deleted.", Toast.LENGTH_SHORT);
                                    scan[0].run();
                                });
                            }).show()));
                }
            });
        };
        scan[0].run();
    }

    // ---- Deleting something that holds save data -------------------------------------------

    /** The app whose data folder this path is in, or null. */
    private static String dataPackageOf(String path) {
        String prefix = FILE_ROOT + "/Android/data/";
        if (!path.startsWith(prefix)) return null;
        String rest = path.substring(prefix.length());
        String pkg = rest.contains("/") ? rest.substring(0, rest.indexOf('/')) : rest;
        return pkg.matches("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+)+") ? pkg : null;
    }

    /**
     * Delete from the file manager. If what is being deleted holds a game's save files (and
     * the app can tell), it says so and offers to back them up first.
     */
    private void confirmFileDelete(String full, FileEntry entry) {
        if (!safeName(full) || full.equals(FILE_ROOT)) return;
        final Runnable plain = () -> new Dlg().setTitle("Delete?").setMessage(entry.name + "\n\n" + L.t(entry.directory
                        ? "The folder and everything in it will be deleted. This cannot be undone."
                        : "This file will be deleted. This cannot be undone."))
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete", (d, w) -> fileWork("rm -rf '" + full + "'", () -> deleteTree(new File(full)), systemClosed(full))).show();
        final String pkg = dataPackageOf(full);
        if (pkg == null || !preferences.getBoolean("warn_save_delete", true)) { plain.run(); return; }
        adb("find '" + full + "' -type f \\( " + SAVE_PATTERNS + " \\) 2>/dev/null | head -1", 30, (output, error) -> {
            if (error != null || output == null || output.trim().isEmpty()) { plain.run(); return; }
            String label = pkg;
            try { label = String.valueOf(getPackageManager().getApplicationInfo(pkg, 0).loadLabel(getPackageManager())); }
            catch (PackageManager.NameNotFoundException | RuntimeException ignored) { }
            LinearLayout body = new LinearLayout(this);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(dp(20), dp(8), dp(20), dp(4));
            body.addView(text("This contains save data for:", 15, TEXT, false));
            TextView game = text("", 17, TEXT, true);
            game.setText(label);
            body.addView(game);
            body.addView(hint("Deleting it removes that progress. You can back the saves up first; the copy goes to the game's automatic backups."));
            final boolean[] never = {false};
            body.addView(toggle("Don't show this again", false, checked -> never[0] = checked));
            new Dlg().setTitle("Delete save data?").setView(body)
                    .setNegativeButton("Cancel", null)
                    .setNeutralButton("Delete only", (d, w) -> {
                        if (never[0]) preferences.edit().putBoolean("warn_save_delete", false).apply();
                        fileWork("rm -rf '" + full + "'", () -> deleteTree(new File(full)), true);
                    })
                    .setPositiveButton("Back up, then delete", (d, w) -> {
                        if (never[0]) preferences.edit().putBoolean("warn_save_delete", false).apply();
                        fileWork(autoPack(pkg) + autoPrune(pkg) + "rm -rf '" + full + "'", () -> false, true);
                    }).show();
        });
    }

    // ---- QR code ---------------------------------------------------------------------------

    /** A QR picture of the text: dark modules on white with the quiet border scanners need. */
    private Bitmap qrBitmap(String text, int modulePixels) {
        boolean[][] modules = QrCode.encode(text);
        if (modules == null) return null;
        int border = 4, count = modules.length + border * 2, size = count * modulePixels;
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565);
        android.graphics.Canvas canvas = new android.graphics.Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        android.graphics.Paint paint = new android.graphics.Paint();
        paint.setColor(Color.BLACK);
        for (int y = 0; y < modules.length; y++)
            for (int x = 0; x < modules.length; x++)
                if (modules[y][x]) canvas.drawRect((x + border) * modulePixels, (y + border) * modulePixels,
                        (x + border + 1) * modulePixels, (y + border + 1) * modulePixels, paint);
        return bitmap;
    }

    /** A small QR that opens a large one when pressed, so it is easy to scan through the lenses. */
    private View qrView(String text) {
        ImageView small = new ImageView(this);
        Bitmap bitmap = qrBitmap(text, 6);
        if (bitmap == null) { small.setVisibility(View.GONE); return small; }
        small.setImageBitmap(bitmap);
        small.setAdjustViewBounds(true);
        small.setClickable(true);
        small.setOnClickListener(v -> {
            ImageView large = new ImageView(this);
            large.setImageBitmap(qrBitmap(text, 16));
            large.setAdjustViewBounds(true);
            large.setPadding(dp(16), dp(16), dp(16), dp(16));
            new Dlg().setTitle("Scan this").setView(large).setPositiveButton("Close", null).show();
        });
        LinearLayout.LayoutParams p = params(dp(190), dp(190));
        p.topMargin = dp(8); p.bottomMargin = dp(4);
        small.setLayoutParams(p);
        return small;
    }

    // ---- The Shelf: uninstall now, bring back later with your save -----------------------

    private org.json.JSONObject shelf() { return launcherJson("shelf"); }

    /** Backs up the game's saves to the shelf, uninstalls it, and leaves a greyed tile behind in the same place. */
    private void shelveApp(AppItem item) {
        final String pkg = item.packageName;
        if (!pkg.matches("[A-Za-z0-9_.]+")) return;
        if (!preferences.getBoolean("advanced_connected_once", false)) {
            L.toast(this, "The Shelf needs advanced mode: open the wrench and connect first.", Toast.LENGTH_LONG);
            return;
        }
        boolean inLibrary = false;
        for (CatalogEntry entry : entries) if (pkg.equalsIgnoreCase(entry.packageName)) { inLibrary = true; break; }
        final boolean canReturn = inLibrary;
        new Dlg().setTitle("Shelve this game?")
                .setMessage(canReturn ? "It is uninstalled to free space. Its save is kept, and tapping its tile later downloads it again and puts the save back."
                        : "It is uninstalled to free space and its save is kept. This game is not in the library right now, so the app cannot download it again by itself.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Shelve", (d, w) -> {
                    L.toast(this, "Working…", Toast.LENGTH_SHORT);
                    adb("am force-stop " + pkg + "; " + packSaves(pkg, SAVE_ROOT + "/" + pkg + "/shelf") + "pm uninstall " + pkg + " 2>&1", 300, (output, error) -> {
                        if (error != null || output == null || !output.contains("Success")) {
                            L.toast(this, error != null ? error : "The game could not be shelved.", Toast.LENGTH_LONG);
                            return;
                        }
                        org.json.JSONObject shelved = shelf();
                        try { shelved.put(pkg, new org.json.JSONObject().put("label", item.label).put("time", System.currentTimeMillis())); }
                        catch (org.json.JSONException ignored) { }
                        preferences.edit().putString("shelf", shelved.toString()).apply();
                        launcherApps = null;
                        installedVersions.clear();
                        renderEntries();
                        L.toast(this, "Shelved. Its tile stays in the launcher.", Toast.LENGTH_LONG);
                    });
                }).show();
    }

    /** Tapping a shelved tile: queue the download; the save goes back once it is installed. */
    private void unshelveApp(AppItem item) {
        final String pkg = item.packageName;
        CatalogEntry best = null;
        for (CatalogEntry entry : entries)
            if (pkg.equalsIgnoreCase(entry.packageName) && (best == null || entry.versionNumber() > best.versionNumber())) best = entry;
        final CatalogEntry entry = best;
        new Dlg().setTitle(item.label)
                .setMessage(entry != null ? "Bring this game back? It downloads again and your save is restored."
                        : "This game is not in the library right now. You can take it off the shelf; its saved copy is kept under Game saves.")
                .setNegativeButton("Cancel", null)
                .setNeutralButton("Remove from the shelf", (d, w) -> {
                    org.json.JSONObject shelved = shelf();
                    shelved.remove(pkg);
                    preferences.edit().putString("shelf", shelved.toString()).apply();
                    renderEntries();
                })
                .setPositiveButton(entry != null ? "Bring it back" : "Close", (d, w) -> {
                    if (entry == null) return;
                    preferences.edit().putBoolean("shelf_restore:" + pkg, true).apply();
                    onReleaseAction(entry);
                    L.toast(this, "Downloading. Your save is restored when it finishes installing.", Toast.LENGTH_LONG);
                }).show();
    }

    private boolean shelfRestoreRunning;

    /** Once a shelved game is installed again, its save is put back and it leaves the shelf. */
    private void finishShelfRestores() {
        if (shelfRestoreRunning) return;
        org.json.JSONObject shelved = shelf();
        java.util.Iterator<String> keys = shelved.keys();
        while (keys.hasNext()) {
            final String pkg = keys.next();
            if (!pkg.matches("[A-Za-z0-9_.]+")) continue;
            boolean installed;
            try { getPackageManager().getPackageInfo(pkg, 0); installed = true; }
            catch (PackageManager.NameNotFoundException ex) { installed = false; }
            if (!installed) continue;
            // Installed again (by the app, or by the owner some other way): take it off the shelf.
            final boolean restore = preferences.getBoolean("shelf_restore:" + pkg, false);
            shelfRestoreRunning = true;
            String folder = SAVE_ROOT + "/" + pkg + "/shelf";
            adb(restore ? "am force-stop " + pkg + "; [ -s " + folder + "/private.tar ] && cat " + folder + "/private.tar | run-as " + pkg + " tar -xf -; "
                    + "[ -s " + folder + "/shared.tar ] && tar -xf " + folder + "/shared.tar -C /sdcard/Android/data/" + pkg + "; echo done" : "echo done", 180, (output, error) -> {
                shelfRestoreRunning = false;
                if (error != null && restore) return; // advanced mode is off for now: try again next time
                org.json.JSONObject now = shelf();
                now.remove(pkg);
                preferences.edit().putString("shelf", now.toString()).remove("shelf_restore:" + pkg).apply();
                launcherApps = null;
                if (restore) L.toast(this, "Back from the shelf, with your save restored.", Toast.LENGTH_LONG);
                renderEntries();
            });
            return; // one at a time
        }
    }

    // ---- Battery estimate, learned from your own sessions ----------------------------------

    private int batteryLevel() {
        try {
            android.os.BatteryManager battery = (android.os.BatteryManager) getSystemService(BATTERY_SERVICE);
            return battery == null ? -1 : battery.getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY);
        } catch (RuntimeException ex) { return -1; }
    }

    /** Folds one finished session into what the app knows about how fast this game drains the battery. */
    private void learnDrain(String packageName, int levelBefore, int levelAfter, long millis) {
        if (levelBefore < 0 || levelAfter < 0 || levelAfter >= levelBefore || millis < 5L * 60L * 1000L) return; // charging, or too short to judge
        double perHour = (levelBefore - levelAfter) / (millis / 3_600_000.0);
        if (perHour < 3 || perHour > 150) return;
        org.json.JSONObject drain = launcherJson("launcher_drain");
        double known = drain.optDouble(packageName, 0);
        try { drain.put(packageName, known <= 0 ? perHour : known * 0.7 + perHour * 0.3); } catch (org.json.JSONException ignored) { }
        preferences.edit().putString("launcher_drain", drain.toString()).apply();
    }

    /** "about 1h 50m of play left", or "" when nothing has been learned about this game yet. */
    private String playLeft(String packageName) {
        double perHour = launcherJson("launcher_drain").optDouble(packageName, 0);
        int level = batteryLevel();
        if (perHour <= 0 || level <= 0) return "";
        return L.t("About") + " " + duration((long) (level / perHour * 3_600_000.0)) + " " + L.t("of play at this charge");
    }

    // ---- Quick toggles in the launcher -----------------------------------------------------

    /** One-tap switches under the launcher's tabs, shown once advanced mode has been set up. */
    private void addQuickToggles() {
        if (!preferences.getBoolean("advanced_connected_once", false)) return;
        android.widget.HorizontalScrollView scroller = new android.widget.HorizontalScrollView(this);
        scroller.setHorizontalScrollBarEnabled(false);
        LinearLayout strip = row(Gravity.CENTER_VERTICAL);
        strip.setPaddingRelative(dp(4), dp(8), 0, dp(2));
        final String[] levels = {"Default", "Balanced", "High", "Max"};
        String level = preferences.getString("quick_level", "Default");
        Button power = launcherChip("", !level.equals("Default"));
        power.setText(L.t("Performance") + ": " + L.t(level));
        power.setOnClickListener(v -> {
            int index = 0;
            for (int i = 0; i < levels.length; i++) if (levels[i].equals(preferences.getString("quick_level", "Default"))) index = i;
            String next = levels[(index + 1) % levels.length];
            String[] values = profileValues(next);
            preferences.edit().putString("quick_level", next)
                    .putString("perf_cpu", values == null ? "" : values[0]).putString("perf_gpu", values == null ? "" : values[1])
                    .putString("perf_texture", values == null || values[2].isEmpty() ? "" : values[2] + "x" + values[3])
                    .putString("perf_ffr", values == null ? "" : values[4]).apply();
            applyPerformance(true);
            renderEntries();
        });
        strip.addView(power);
        boolean paused = "1".equals(preferences.getString("perf_guardian", ""));
        Button boundary = launcherChip("", paused);
        boundary.setText(L.t("Boundary") + ": " + L.t(paused ? "Paused" : "Normal"));
        boundary.setOnClickListener(v -> {
            preferences.edit().putString("perf_guardian", paused ? "" : "1").apply();
            applyPerformance(true);
            renderEntries();
        });
        strip.addView(boundary);
        // Stay awake = the wear sensor is switched off, so the headset acts as worn and never
        // sleeps when taken off ("svc power stayon" only worked while plugged in). Same setting
        // as Settings, Advanced, Wear sensor.
        boolean awake = preferences.getBoolean("adv_sensor_off", false);
        Button stay = launcherChip("", awake);
        stay.setText(L.t("Stay awake") + ": " + L.t(awake ? "On" : "Off"));
        stay.setOnClickListener(v -> {
            adb("am broadcast -a com.oculus.vrpowermanager." + (!awake ? "prox_close" : "automation_disable"), 10, (output, error) -> {
                if (error == null) preferences.edit().putBoolean("adv_sensor_off", !awake).apply();
                L.toast(this, error != null ? error : (!awake ? "Stay awake is on: the headset will not sleep when you take it off." : "Stay awake is off: the headset sleeps normally."), Toast.LENGTH_SHORT);
                renderEntries();
            });
        });
        strip.addView(stay);
        scroller.addView(strip);
        cards.addView(scroller, params(-1, -2));
    }

    // ---- Everything in one backup file -----------------------------------------------------

    private static final String SETTINGS_BACKUP = FILE_ROOT + "/AetherForge/Backups/aether-forge-settings.json";

    /** Settings that describe this headset's current state or the server, which must not travel in a backup. */
    private static boolean leftOutOfBackup(String key) {
        return key.startsWith("kind:") || key.startsWith("catalog_") || key.startsWith("server_") || key.startsWith("remote_")
                || key.contains("queue") || key.equals("play_pending") || key.equals("failsafe_original")
                || key.equals("keep_awake_signal_active") || Extras.privateSetting(key)
                || key.equals("whats_new_seen") || key.equals("settings_restore_offered") || key.equals("update_skip_version")
                // This install's own state, not the person's settings: a reinstall must start fresh
                // (a new install has a new ADB key, so advanced mode has to be allowed again).
                || key.equals("advanced_connected_once") || key.equals("wireless_trusted")
                || key.equals("relaunch_after_update_at") || key.equals("last_run_version") || key.equals("headset_code");
    }

    /** Writes settings, favourites, tabs, folders, layout, ratings, notes and play time to one file outside the app. */
    private boolean writeSettingsBackup() {
        if (!Environment.isExternalStorageManager()) return false;
        if (restoreDecisionPending()) return false;
        try {
            org.json.JSONObject root = new org.json.JSONObject();
            for (Map.Entry<String, ?> entry : preferences.getAll().entrySet()) {
                if (leftOutOfBackup(entry.getKey())) continue;
                Object value = entry.getValue();
                org.json.JSONObject item = new org.json.JSONObject();
                if (value instanceof Boolean) item.put("t", "b").put("v", value);
                else if (value instanceof Integer) item.put("t", "i").put("v", value);
                else if (value instanceof Long) item.put("t", "l").put("v", value);
                else if (value instanceof Float) item.put("t", "f").put("v", ((Float) value).doubleValue());
                else if (value instanceof String) item.put("t", "s").put("v", value);
                else if (value instanceof Set) item.put("t", "set").put("v", new org.json.JSONArray((Set<?>) value));
                else continue;
                root.put(entry.getKey(), item);
            }
            File file = new File(SETTINGS_BACKUP);
            File parent = file.getParentFile();
            if (parent == null || (!parent.mkdirs() && !parent.isDirectory())) return false;
            byte[] fresh = root.toString(1).getBytes(StandardCharsets.UTF_8);
            if (file.isFile()) {
                byte[] old = java.nio.file.Files.readAllBytes(file.toPath());
                if (java.util.Arrays.equals(old, fresh)) return true; // nothing changed
                keepOlderBackup(file, fresh.length < old.length / 2 ? "before a big change" : null);
            }
            File partial = new File(file.getPath() + ".part");
            try (java.io.FileOutputStream output = new java.io.FileOutputStream(partial)) {
                output.write(fresh);
                output.getFD().sync();
            }
            return partial.renameTo(file) || (file.delete() && partial.renameTo(file));
        } catch (IOException | org.json.JSONException | RuntimeException ex) { return false; }
    }

    private static final String SETTINGS_OLDER = FILE_ROOT + "/AetherForge/Backups/Older";

    /**
     * Keeps a copy of the backup before it is replaced: the first one of each day, plus one
     * whenever a lot is about to disappear. The 30 newest copies are kept.
     */
    private static void keepOlderBackup(File current, String why) {
        try {
            File older = new File(SETTINGS_OLDER);
            if (!older.isDirectory() && !older.mkdirs()) return;
            java.util.Date when = new java.util.Date(current.lastModified());
            String day = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(when);
            File daily = new File(older, "settings " + day + ".json");
            if (!daily.exists()) java.nio.file.Files.copy(current.toPath(), daily.toPath());
            if (why != null) {
                String stamp = new java.text.SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.ROOT).format(when);
                File marked = new File(older, "settings " + stamp + " (" + why + ").json");
                java.nio.file.Files.copy(current.toPath(), marked.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            File[] all = older.listFiles((dir, name) -> name.startsWith("settings ") && name.endsWith(".json"));
            if (all != null && all.length > 30) {
                java.util.Arrays.sort(all, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
                for (int i = 30; i < all.length; i++) all[i].delete();
            }
        } catch (IOException | RuntimeException ignored) { }
    }

    /** The backup and its older copies, newest first. */
    private static List<File> settingsBackups() {
        List<File> list = new ArrayList<>();
        File main = new File(SETTINGS_BACKUP);
        if (main.isFile()) list.add(main);
        File[] older = new File(SETTINGS_OLDER).listFiles((dir, name) -> name.startsWith("settings ") && name.endsWith(".json"));
        if (older != null) {
            java.util.Arrays.sort(older, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            list.addAll(java.util.Arrays.asList(older));
        }
        return list;
    }

    /** Settings: pick which backup to bring back. The settings in use now are kept as a copy first. */
    private void chooseSettingsBackup() {
        if (!Environment.isExternalStorageManager()) { requestObbAccess(); return; }
        List<File> backups = settingsBackups();
        if (backups.isEmpty()) { L.toast(this, "No backup was found.", Toast.LENGTH_LONG); return; }
        java.text.SimpleDateFormat date = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT);
        String[] labels = new String[backups.size()];
        for (int i = 0; i < backups.size(); i++) {
            File f = backups.get(i);
            labels[i] = date.format(new java.util.Date(f.lastModified())) + "  \u00b7  " + formatBytes(f.length())
                    + (i == 0 && f.getPath().equals(SETTINGS_BACKUP) ? "  \u00b7  " + L.t("newest") : "");
        }
        new Dlg().setTitle("Choose a backup").setItems(labels, (d, which) -> {
            File chosen = backups.get(which);
            new Dlg().setTitle("Restore this backup?")
                    .setMessage(L.t("Everything goes back to how it was then: players, favourites, layout, tabs, folders, tile settings, ratings, play time and settings. What you have now is kept as a backup too, so you can go back.")
                            + "\n\n" + labels[which])
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Restore", (d2, w2) -> {
                        File keep = new File(SETTINGS_BACKUP);
                        if (keep.isFile()) keepOlderBackup(keep, "before restoring");
                        preferences.edit().putBoolean("settings_restore_offered", true).apply();
                        boolean ok = readSettingsBackup(chosen);
                        L.toast(this, ok ? "Restored." : "The backup could not be read.", Toast.LENGTH_LONG);
                        if (ok) recreate();
                    }).show();
        }).setNegativeButton("Cancel", null).show();
    }

    private boolean readSettingsBackup(File file) {
        try {
            if (!file.isFile() || file.length() > 4L * 1024L * 1024L) return false;
            byte[] bytes = new byte[(int) file.length()];
            try (FileInputStream input = new FileInputStream(file)) {
                int offset = 0, count;
                while (offset < bytes.length && (count = input.read(bytes, offset, bytes.length - offset)) > 0) offset += count;
            }
            org.json.JSONObject root = new org.json.JSONObject(new String(bytes, StandardCharsets.UTF_8));
            if (root.length() == 0) return false;
            SharedPreferences.Editor editor = preferences.edit();
            for (String key : new ArrayList<>(preferences.getAll().keySet())) if (!leftOutOfBackup(key)) editor.remove(key);
            java.util.Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (leftOutOfBackup(key)) continue;
                org.json.JSONObject item = root.getJSONObject(key);
                switch (item.optString("t")) {
                    case "b": editor.putBoolean(key, item.getBoolean("v")); break;
                    case "i": editor.putInt(key, item.getInt("v")); break;
                    case "l": editor.putLong(key, item.getLong("v")); break;
                    case "f": editor.putFloat(key, (float) item.getDouble("v")); break;
                    case "s": editor.putString(key, item.getString("v")); break;
                    case "set":
                        Set<String> values = new HashSet<>();
                        org.json.JSONArray array = item.getJSONArray("v");
                        for (int i = 0; i < array.length(); i++) values.add(array.getString(i));
                        editor.putStringSet(key, values);
                        break;
                    default:
                }
            }
            editor.apply();
            return true;
        } catch (IOException | org.json.JSONException | RuntimeException ex) { return false; }
    }

    /** After a reinstall the app's settings are empty but the backup file is still there: offer it once. */
    private void offerSettingsRestore() {
        if (!restoreDecisionPending()) return;
        startupPopupShown = true;
        File backup = new File(SETTINGS_BACKUP);
        Sheet offer = new Sheet("Restore your settings?",
                new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.ROOT).format(new java.util.Date(backup.lastModified())));
        TextView words = text("A backup from before was found: your players, favourites, launcher layout, tabs, folders, tile settings, ratings and play time. Everything comes back as it was.\n\nYou can also restore it later in Settings, Backup of your settings.", 15, TEXT, false);
        offer.body.addView(words);
        offer.action("Not now", false, v -> {
            preferences.edit().putBoolean("settings_restore_offered", true).apply();
            offer.dialog.dismiss();
            offerAdvancedMode();
        });
        offer.action("Restore", true, v -> {
            preferences.edit().putBoolean("settings_restore_offered", true).apply();
            offer.dialog.dismiss();
            boolean ok = readSettingsBackup(backup);
            L.toast(this, ok ? "Restored." : "The backup could not be read.", Toast.LENGTH_LONG);
            if (ok) { startupPopupsAfterRecreate = true; recreate(); }
            else offerAdvancedMode();
        });
        offer.dialog.setCancelable(false); // closing it by accident must not lose the offer
        offer.show();
    }

    /**
     * After the setup helper (or ADB by hand) prepared advanced mode, the app still has to
     * connect once, which makes the headset ask to allow it. Without this the person would
     * only find that by pressing the wrench. Offered on start until it is done or declined.
     */
    private void offerAdvancedMode() {
        if (preferences.getBoolean("advanced_connected_once", false) || preferences.getBoolean("advanced_offer_declined", false)) return;
        new Thread(() -> {
            boolean ready = AdbClient.canEnableWireless(getApplicationContext());
            if (!ready) { try { ready = AdbClient.reachableWithoutPrompt(getApplicationContext()); } catch (RuntimeException ignored) { } }
            if (!ready) return;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                Sheet sheet = new Sheet("Advanced mode is ready", "Aether Forge");
                sheet.body.addView(text("Advanced mode has been set up on this headset. It lets Aether Forge install games without asking, manage game saves, and change performance settings.\n\nOne last step:\n1. Press Switch on.\n2. The headset asks to allow debugging. Tick \"Always allow\", then press Allow.\n\nAfter a headset restart, it may ask to allow wireless debugging. Choose \"Always allow on this network\", then press Allow. Advanced mode then comes back by itself.\n\nYou can find advanced mode any time under the wrench button (🔧) at the top.", 15, TEXT, false));
                sheet.quietAction("Don't ask again", v -> {
                    preferences.edit().putBoolean("advanced_offer_declined", true).apply();
                    sheet.dialog.dismiss();
                });
                sheet.action("Not now", false, v -> sheet.dialog.dismiss());
                sheet.action("Switch on", true, v -> {
                    sheet.dialog.dismiss();
                    L.toast(this, "Connecting… Allow it in the window that opens.", Toast.LENGTH_LONG);
                    adb("echo ok", 60, (output, error) -> {
                        if (error != null) { L.toast(this, error, Toast.LENGTH_LONG); return; }
                        L.toast(this, "Advanced mode is on.", Toast.LENGTH_LONG);
                        renderEntries();
                    });
                });
                sheet.show();
            });
        }, "AetherForgeAdvancedOffer").start();
    }

    /** Asked once, before anything else, on a fresh install: the rest of the app then speaks that language. */
    private void chooseLanguageFirst() {
        startupPopupShown = true;
        Sheet pick = new Sheet("", "");
        pick.title.setText("Language  \u00b7  \u0627\u0644\u0644\u063a\u0629");
        pick.subtitle.setText("Aether Forge");
        TextView en = text("", 15, TEXT, false);
        en.setText("Choose the app's language. You can change it later in Settings.");
        en.setTextDirection(View.TEXT_DIRECTION_LTR);
        en.setGravity(Gravity.START);
        pick.body.addView(en);
        TextView ar = text("", 15, TEXT, false);
        ar.setText("\u0627\u062e\u062a\u0631 \u0644\u063a\u0629 \u0627\u0644\u062a\u0637\u0628\u064a\u0642. \u064a\u0645\u0643\u0646\u0643 \u062a\u063a\u064a\u064a\u0631\u0647\u0627 \u0644\u0627\u062d\u0642\u064b\u0627 \u0645\u0646 \u0627\u0644\u0625\u0639\u062f\u0627\u062f\u0627\u062a.");
        ar.setTextDirection(View.TEXT_DIRECTION_RTL);
        ar.setGravity(Gravity.END);
        LinearLayout.LayoutParams arParams = params(-1, -2); arParams.topMargin = dp(10);
        pick.body.addView(ar, arParams);
        Button english = pick.action("English", true, v -> { pick.dialog.dismiss(); pickLanguage("en"); });
        english.setText("English");
        Button arabic = pick.action("\u0627\u0644\u0639\u0631\u0628\u064a\u0629", true, v -> { pick.dialog.dismiss(); pickLanguage("ar"); });
        arabic.setText("\u0627\u0644\u0639\u0631\u0628\u064a\u0629");
        pick.dialog.setCancelable(false);
        pick.show();
    }

    private void pickLanguage(String language) {
        L.set(this, language);
        startupPopupsAfterRecreate = true; // the restore offer and What's new follow, in that language
        recreate();
    }

    private static boolean startupPopupsAfterRecreate;

    /**
     * True on a fresh install while a backup is waiting and the person has not answered the
     * restore offer yet. Meanwhile nothing may overwrite the backup (the empty new settings
     * would replace the real ones, for example when the headset is taken off).
     */
    private boolean restoreDecisionPending() {
        if (preferences.getBoolean("settings_restore_offered", false)) return false;
        if (preferences.contains("launcher_tabs") || preferences.contains("favorites")
                || preferences.contains("launcher_playtime") || preferences.contains("players")) return false;
        return Environment.isExternalStorageManager() && new File(SETTINGS_BACKUP).isFile();
    }

    // ---- Players ---------------------------------------------------------------------------
    // The main player IS the headset as it stands: its saves are simply the live ones. Any
    // other player is an addition. Switching packs the current player's saves for every
    // game into that player's own store, then puts the next player's saves in (or leaves
    // the game fresh if they have none yet), and swaps the launcher layout the same way.
    //   players           [{"id","name","icon"}]   (the main player has id "main")
    //   player_active     id
    //   player_layout:ID  that player's launcher settings while they are not the active one

    private static final String[] PLAYER_SYMBOLS = {"★", "☾", "⚡", "♞", "✦", "☀", "♛", "♠", "❖", "⚔"};
    private static final int[] PLAYER_COLORS = {0xFFF5690A, 0xFF8C54FF, 0xFF2FC6FF, 0xFF18B282, 0xFFE23A88, 0xFFFFB020, 0xFF4078FF, 0xFFD646DC, 0xFF00C896, 0xFFAA3440};
    private static final String[] LAYOUT_KEYS = {"launcher_tabs", "launcher_order", "launcher_folders", "launcher_names", "launcher_category",
            "launcher_recent", "launcher_playtime", "launcher_sessions", "launcher_days", "launcher_drain", "launcher_profiles",
            "launcher_tab", "launcher_sort", "game_ratings", "game_notes"};
    private static final String[] LAYOUT_SETS = {"launcher_hidden", "favorites"};

    private org.json.JSONArray players() {
        try {
            org.json.JSONArray list = new org.json.JSONArray(preferences.getString("players", "[]"));
            if (list.length() > 0) return list;
        } catch (org.json.JSONException ignored) { }
        org.json.JSONArray list = new org.json.JSONArray();
        try { list.put(new org.json.JSONObject().put("id", "main").put("name", "").put("icon", 0)); } catch (org.json.JSONException ignored) { }
        return list;
    }

    private void savePlayers(org.json.JSONArray list) { preferences.edit().putString("players", list.toString()).apply(); }

    private String activePlayer() { return preferences.getString("player_active", "main"); }

    private org.json.JSONObject player(String id) {
        org.json.JSONArray list = players();
        for (int i = 0; i < list.length(); i++) { org.json.JSONObject one = list.optJSONObject(i); if (one != null && id.equals(one.optString("id"))) return one; }
        return null;
    }

    private String playerName(org.json.JSONObject player) {
        String name = player == null ? "" : player.optString("name", "");
        return !name.isEmpty() ? name : player != null && "main".equals(player.optString("id")) ? L.t("Main player").toString() : L.t("Player").toString();
    }

    /** A round avatar: one of the built-in symbols on its colour. */
    private TextView playerAvatar(org.json.JSONObject player, int sizeDp) {
        int icon = player == null ? 0 : Math.max(0, player.optInt("icon", 0)) % PLAYER_SYMBOLS.length;
        TextView avatar = new TextView(this);
        avatar.setText(PLAYER_SYMBOLS[icon]);
        avatar.setTextColor(Color.WHITE);
        avatar.setTextSize(sizeDp * 0.42f);
        avatar.setGravity(Gravity.CENTER);
        avatar.setIncludeFontPadding(false);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(PLAYER_COLORS[icon]);
        avatar.setBackground(circle);
        avatar.setLayoutParams(params(dp(sizeDp), dp(sizeDp)));
        return avatar;
    }

    /**
     * A made-up name in the style of desert cat-folk: sometimes a short prefix and an
     * apostrophe, sometimes two parts. Every piece is invented here, none is a name from
     * any game.
     */
    private static String randomPlayerName() {
        String[] prefixes = {"Zha", "Vo", "Ke", "Ru", "Sha", "Ti", "Qa", "Nu", "Dha", "Io", "Ysa", "Ba"};
        String[] stems = {"zarrin", "vashir", "kessan", "mirrak", "dhavi", "rushan", "tazir", "ombra", "sefarro", "jindar",
                "qorvi", "hassik", "lurran", "ymari", "tovash", "nerrit", "kazzu", "sulmir", "arvesh", "dorrin"};
        java.util.Random random = new java.util.Random();
        java.util.function.Supplier<String> stem = () -> {
            String chosen = stems[random.nextInt(stems.length)];
            return Character.toUpperCase(chosen.charAt(0)) + chosen.substring(1);
        };
        java.util.function.Supplier<String> prefixed = () -> prefixes[random.nextInt(prefixes.length)] + "'" + stem.get().toLowerCase(Locale.ROOT);
        switch (random.nextInt(5)) {
            case 0: return stem.get();
            case 1: return prefixed.get();
            case 2: return prefixed.get() + " " + stem.get();
            case 3: return stem.get() + " " + prefixed.get();
            default: return prefixed.get() + " " + prefixed.get();
        }
    }

    /** Settings: name the main player, pick icons, add or remove other players. */
    private void openPlayers() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(6), dp(16), dp(6));
        body.addView(hint("Each player has their own game saves and their own launcher. The main player is the headset as it is now. Switching needs advanced mode, and the switch button appears in the launcher once there are two players."));
        final AlertDialog[] holder = new AlertDialog[1];
        final Runnable reopen = () -> { if (holder[0] != null) holder[0].dismiss(); renderEntries(); openPlayers(); };
        org.json.JSONArray list = players();
        for (int i = 0; i < list.length(); i++) {
            final int index = i;
            final org.json.JSONObject one = list.optJSONObject(i);
            if (one == null) continue;
            final String id = one.optString("id");
            LinearLayout line = row(Gravity.CENTER_VERTICAL);
            line.setPadding(dp(10), dp(8), dp(10), dp(8));
            line.setBackground(outlined(SURFACE, id.equals(activePlayer()) ? ORANGE : STROKE, 14));
            TextView avatar = playerAvatar(one, 46);
            avatar.setClickable(true);
            avatar.setOnClickListener(v -> {
                // Tapping the avatar steps through the built-in icons.
                org.json.JSONArray now = players();
                try { now.getJSONObject(index).put("icon", (one.optInt("icon", 0) + 1) % PLAYER_SYMBOLS.length); } catch (org.json.JSONException ignored) { }
                savePlayers(now);
                reopen.run();
            });
            line.addView(avatar);
            TextView name = text("", 16, TEXT, true);
            name.setText(playerName(one) + (id.equals(activePlayer()) ? "  ●" : ""));
            LinearLayout.LayoutParams nameParams = new LinearLayout.LayoutParams(0, -2, 1f);
            nameParams.setMarginStart(dp(12));
            line.addView(name, nameParams);
            Button rename = button("Rename", SURFACE_ALT);
            rename.setTextSize(12); compactGlyph(rename);
            rename.setOnClickListener(v -> askText("Rename", one.optString("name", ""), typed -> {
                org.json.JSONArray now = players();
                try { now.getJSONObject(index).put("name", typed); } catch (org.json.JSONException ignored) { }
                savePlayers(now);
                reopen.run();
            }));
            line.addView(rename, params(dp(92), dp(40)));
            if (!id.equals("main") && !id.equals(activePlayer())) {
                Button remove = button("Remove", Color.rgb(157, 61, 68));
                remove.setTextSize(12); compactGlyph(remove);
                remove.setOnClickListener(v -> new Dlg().setTitle("Remove this player?")
                        .setMessage(playerName(one) + "\n\n" + L.t("Their saved games and launcher layout are deleted."))
                        .setNegativeButton("Cancel", null)
                        .setPositiveButton("Remove", (d, w) -> {
                            org.json.JSONArray now = players(), kept = new org.json.JSONArray();
                            for (int k = 0; k < now.length(); k++) if (!id.equals(now.optJSONObject(k).optString("id"))) kept.put(now.optJSONObject(k));
                            savePlayers(kept);
                            preferences.edit().remove("player_layout:" + id).apply();
                            if (id.matches("[a-z0-9]+")) adb("rm -rf " + SAVE_ROOT + "/*/players/" + id, 60, (o, e) -> { });
                            reopen.run();
                        }).show());
                LinearLayout.LayoutParams removeParams = params(dp(92), dp(40));
                removeParams.setMarginStart(dp(6));
                line.addView(remove, removeParams);
            }
            LinearLayout.LayoutParams lineParams = params(-1, -2); lineParams.topMargin = dp(8);
            body.addView(line, lineParams);
        }
        body.addView(hint("Tap an icon to change it."));
        body.addView(settingsButton("Add a player", v -> askText("New player", "", typed -> {
            org.json.JSONArray now = players();
            try {
                now.put(new org.json.JSONObject().put("id", "p" + System.currentTimeMillis())
                        .put("name", typed.isEmpty() ? randomPlayerName() : typed).put("icon", 1 + new java.util.Random().nextInt(PLAYER_SYMBOLS.length - 1)));
            } catch (org.json.JSONException ignored) { }
            savePlayers(now);
            reopen.run();
        })));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        holder[0] = new Dlg().setTitle("Players").setView(scroll).setPositiveButton("Close", null).create();
        holder[0].show();
    }

    /** The launcher's player button: who is playing, and a list to switch. Only shown once a second player exists. */
    private void addPlayerSwitch(LinearLayout tabRow) {
        final org.json.JSONArray list = players();
        if (list.length() < 2) return;
        org.json.JSONObject current = player(activePlayer());
        LinearLayout chip = row(Gravity.CENTER_VERTICAL);
        chip.setPadding(dp(5), dp(4), dp(14), dp(4));
        chip.setBackground(outlined(SURFACE_ALT, ORANGE, 22));
        chip.addView(playerAvatar(current, 32));
        TextView name = text("", 13, TEXT, true);
        name.setText(playerName(current));
        LinearLayout.LayoutParams nameParams = params(-2, -2);
        nameParams.setMarginStart(dp(8));
        chip.addView(name, nameParams);
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setOnClickListener(v -> {
            PopupMenu menu = new PopupMenu(this, v);
            for (int i = 0; i < list.length(); i++) {
                final org.json.JSONObject one = list.optJSONObject(i);
                if (one == null) continue;
                final String id = one.optString("id");
                menu.getMenu().add((id.equals(activePlayer()) ? "● " : "") + playerName(one)).setOnMenuItemClickListener(m -> {
                    if (!id.equals(activePlayer())) confirmPlayerSwitch(one);
                    return true;
                });
            }
            menu.show();
        });
        LinearLayout.LayoutParams chipParams = params(-2, dp(40));
        chipParams.setMarginEnd(dp(10));
        tabRow.addView(chip, 0, chipParams);
    }

    private void confirmPlayerSwitch(org.json.JSONObject next) {
        if (!preferences.getBoolean("advanced_connected_once", false)) {
            L.toast(this, "Switching players needs advanced mode: open the wrench and connect first.", Toast.LENGTH_LONG);
            return;
        }
        new Dlg().setTitle(L.t("Switch to") + " " + playerName(next) + "?")
                .setMessage("Every game is closed, the current player's saves are stored, and this player's saves are put in. It takes about a minute.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Switch", (d, w) -> switchPlayer(next.optString("id"))).show();
    }

    private void switchPlayer(String nextId) {
        final String oldId = activePlayer();
        if (nextId.equals(oldId) || !nextId.matches("[a-z0-9]+") || !oldId.matches("[a-z0-9]+")) return;
        TextView progress = text("", 16, TEXT, true);
        progress.setPadding(dp(22), dp(18), dp(22), dp(18));
        progress.setText(L.t("Working…"));
        final AlertDialog dialog = new Dlg().setTitle("Switching players").setView(progress).create();
        dialog.setCancelable(false);
        dialog.show();
        new Thread(() -> {
            List<String> packages = new ArrayList<>();
            try {
                for (ApplicationInfo info : getPackageManager().getInstalledApplications(0))
                    if ((info.flags & ApplicationInfo.FLAG_SYSTEM) == 0 && !info.packageName.equals(getPackageName())
                            && info.packageName.matches("[A-Za-z0-9_.]+") && looksLikeGame(info)) packages.add(info.packageName);
            } catch (RuntimeException ignored) { }
            boolean ok = true;
            try {
                if (!AdbClient.available(getApplicationContext())) ok = false;
                for (int i = 0; ok && i < packages.size(); i++) {
                    final String pkg = packages.get(i);
                    final int done = i + 1;
                    runOnUiThread(() -> progress.setText(done + " / " + packages.size()));
                    String base = SAVE_ROOT + "/" + pkg + "/players";
                    String wipe = "run-as " + pkg + " sh -c \"find . -type f \\( " + SAVE_PATTERNS + " \\) -delete\" 2>/dev/null; "
                            + "(cd /sdcard/Android/data/" + pkg + " 2>/dev/null && find . -type f \\( " + SAVE_PATTERNS + " \\) -delete 2>/dev/null); ";
                    String command = "am force-stop " + pkg + "; " + packSaves(pkg, base + "/" + oldId)
                            // Nothing was stored (this game has no saves the app can reach): leave the game alone.
                            + "if [ -s " + base + "/" + oldId + "/private.tar ] || [ -s " + base + "/" + oldId + "/shared.tar ] || [ -d " + base + "/" + nextId + " ]; then "
                            + wipe + "N=" + base + "/" + nextId + "; "
                            + "[ -s $N/private.tar ] && cat $N/private.tar | run-as " + pkg + " tar -xf -; "
                            + "[ -s $N/shared.tar ] && tar -xf $N/shared.tar -C /sdcard/Android/data/" + pkg + "; fi; echo done";
                    AdbClient.shell(getApplicationContext(), command, 240, 5);
                }
            } catch (IOException | RuntimeException ex) {
                ok = false;
                Diag.log(this, "Player switch stopped (" + ex.getClass().getSimpleName() + ").");
            }
            final boolean finished = ok;
            runOnUiThread(() -> {
                try { dialog.dismiss(); } catch (RuntimeException ignored) { }
                if (!finished) {
                    L.toast(this, "The switch could not be completed. Connect advanced mode and try again; nothing was lost.", Toast.LENGTH_LONG);
                    return;
                }
                swapPlayerLayout(oldId, nextId);
                preferences.edit().putString("player_active", nextId).apply();
                launcherApps = null;
                renderEntries();
                L.toast(this, L.t("Now playing:") + " " + playerName(player(nextId)), Toast.LENGTH_LONG);
            });
        }, "AetherForgePlayerSwitch").start();
    }

    /** Stores the leaving player's launcher settings and loads the arriving player's (or a clean start). */
    private void swapPlayerLayout(String oldId, String nextId) {
        try {
            org.json.JSONObject mine = new org.json.JSONObject();
            for (String key : LAYOUT_KEYS) if (preferences.contains(key)) mine.put(key, preferences.getString(key, ""));
            for (String key : LAYOUT_SETS) mine.put("set:" + key, new org.json.JSONArray(preferences.getStringSet(key, Collections.emptySet())));
            org.json.JSONObject theirs;
            try { theirs = new org.json.JSONObject(preferences.getString("player_layout:" + nextId, "{}")); }
            catch (org.json.JSONException ex) { theirs = new org.json.JSONObject(); }
            SharedPreferences.Editor editor = preferences.edit().putString("player_layout:" + oldId, mine.toString());
            for (String key : LAYOUT_KEYS) { if (theirs.has(key)) editor.putString(key, theirs.optString(key)); else editor.remove(key); }
            for (String key : LAYOUT_SETS) {
                Set<String> values = new HashSet<>();
                org.json.JSONArray array = theirs.optJSONArray("set:" + key);
                for (int i = 0; array != null && i < array.length(); i++) values.add(array.optString(i));
                editor.putStringSet(key, values);
            }
            editor.remove("player_layout:" + nextId).apply();
        } catch (org.json.JSONException | RuntimeException ignored) { }
    }

    // ---- News ------------------------------------------------------------------------------

    private List<NewsFeed.Item> newsItems = new ArrayList<>();
    private TextView dashNews;
    /** Set when any start-up window (app update, settings restore, What's new) has been shown this launch. */
    private boolean startupPopupShown;
    private boolean newsPopupDone;
    private boolean searchKeptThisLaunch;

    // ---- Installing what is ready ---------------------------------------------------------

    /** The Aether Forge update, downloaded and waiting for its turn to install. */
    private Job waitingUpdate;

    private boolean silentPossible() {
        return preferences.getBoolean("silent_install", true) && preferences.getBoolean("advanced_connected_once", false);
    }

    /**
     * Called whenever the queue changes. With "Install without asking" on, anything that has
     * finished downloading is installed as soon as nothing else is running, with no button
     * to press. An Aether Forge update the owner chose to install goes first.
     */
    private void autoInstallReady() {
        if (installWaitingUpdate()) return;
        if (!silentPossible() || readyJobs.isEmpty()) return;
        if (activeJob != null && !activeJob.finished) return;
        if (!pendingJobs.isEmpty()) return;
        boolean anyReady = false;
        for (Job job : readyJobs) if (!job.finished && !job.cancelRequested && !job.awaitingInstallPermission) anyReady = true;
        if (!anyReady) return;
        batchInstallSequence = true;
        startNextReadyInstall();
    }

    /** Installs the waiting Aether Forge update now, if nothing is running. Returns true when it started. */
    private boolean installWaitingUpdate() {
        Job update = waitingUpdate;
        if (update == null || update.finished || update.cancelRequested) { waitingUpdate = null; return false; }
        if (activeJob != null && !activeJob.finished) return false;
        waitingUpdate = null;
        readyJobs.remove(update);
        activeJob = update;
        update.downloadReady = false;
        submitInstall(update.entry, update.releaseFiles, update);
        return true;
    }

    private boolean isSelfUpdate(Job job) {
        return job != null && job.manualApk && job.entry != null && getPackageName().equals(job.entry.packageName);
    }

    /**
     * This headset's short code for targeted news, e.g. AF-7K3Q. Worked out from the headset's
     * own Android ID, so it stays the same through reinstalls and updates (it only changes if
     * the headset is reset to factory settings). A random code is the fallback.
     */
    private String headsetCode() { return headsetCode(this); }

    static String headsetCode(Context context) {
        String letters = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        SharedPreferences preferences = context.getSharedPreferences("aetherforge_settings", Context.MODE_PRIVATE);
        try {
            String id = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
            if (id != null && !id.isEmpty() && !"9774d56d682e549c".equals(id)) {
                byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                        .digest(("aetherforge-headset:" + id).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                StringBuilder made = new StringBuilder("AF-");
                for (int i = 0; i < 4; i++) made.append(letters.charAt((hash[i] & 0xFF) % letters.length()));
                return made.toString();
            }
        } catch (Exception ignored) { }
        String code = preferences.getString("headset_code", "");
        if (code.matches("AF-[A-Z0-9]{4}")) return code;
        java.security.SecureRandom random = new java.security.SecureRandom();
        StringBuilder made = new StringBuilder("AF-");
        for (int i = 0; i < 4; i++) made.append(letters.charAt(random.nextInt(letters.length())));
        preferences.edit().putString("headset_code", made.toString()).apply();
        return made.toString();
    }

    private Set<String> newsSet(String key) { return new HashSet<>(preferences.getStringSet(key, Collections.emptySet())); }

    private boolean newsUnread(NewsFeed.Item item) {
        return item.important ? !newsSet("news_ack").contains(item.key()) : !newsSet("news_seen").contains(item.key());
    }

    private void markNewsSeen(NewsFeed.Item item, boolean acknowledged) {
        Set<String> seen = newsSet("news_seen");
        seen.add(item.key());
        SharedPreferences.Editor editor = preferences.edit().putStringSet("news_seen", seen);
        if (acknowledged) { Set<String> ack = newsSet("news_ack"); ack.add(item.key()); editor.putStringSet("news_ack", ack); }
        editor.apply();
        refreshNewsChip();
    }

    /** Fetches the news in the background, then updates the chip and offers the start-up window. */
    private void loadNews() {
        new Thread(() -> {
            List<NewsFeed.Item> all = Extras.news(getApplicationContext());
            String today = new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).format(new java.util.Date());
            final List<NewsFeed.Item> mine = NewsFeed.forHeadset(all, headsetCode(), today, ownVersion());
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                newsItems = mine;
                refreshNewsChip();
                scheduleNewsPopup(0);
            });
        }, "AetherForgeNews").start();
    }

    private void refreshNewsChip() {
        if (dashNews == null) return;
        int unread = 0;
        for (NewsFeed.Item item : newsItems) if (newsUnread(item)) unread++;
        setStat(dashNews, unread > 0 ? ORANGE : MUTED, unread > 0 ? "News · " + unread : "News");
    }

    /**
     * Start-up windows take turns: at most one ordinary window per launch, and news waits for
     * a quiet screen (no other window, no install confirmation in front). An important
     * announcement is never skipped: it simply comes after whatever else was shown.
     */
    private void scheduleNewsPopup(int attempt) {
        if (newsPopupDone || attempt > 90) return;
        loadingHandler.postDelayed(() -> {
            if (isFinishing() || isDestroyed() || newsPopupDone) return;
            if (!hasWindowFocus()) { scheduleNewsPopup(attempt + 1); return; }
            NewsFeed.Item pick = null;
            for (NewsFeed.Item item : newsItems) if (item.important && newsUnread(item)) { pick = item; break; }
            if (pick == null && !startupPopupShown)
                for (NewsFeed.Item item : newsItems) if (newsUnread(item)) { pick = item; break; }
            newsPopupDone = true;
            if (pick != null) showNewsWindow(pick);
        }, attempt == 0 ? 4000 : 1000);
    }

    /** One announcement on its own, with its buttons. */
    private void showNewsWindow(NewsFeed.Item item) {
        boolean arabic = L.isArabic();
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(22), dp(16), dp(22), dp(6));
        TextView badge = text("", 12, item.important ? UPDATE_COLOR : MUTED, true);
        badge.setText((item.pin ? "📌 " : "") + L.t(item.important ? "Important" : "News"));
        body.addView(badge);
        TextView title = text("", 20, TEXT, true);
        title.setText(item.title(arabic));
        body.addView(title);
        String words = item.text(arabic);
        if (!words.isEmpty()) {
            TextView text = text("", 15, TEXT, false);
            text.setText(words);
            text.setTextIsSelectable(true);
            LinearLayout.LayoutParams p = params(-1, -2); p.topMargin = dp(8);
            body.addView(text, p);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        AlertDialog.Builder builder = new Dlg().setView(scroll)
                .setPositiveButton("Got it", (d, w) -> markNewsSeen(item, true));
        if (!item.apk.isEmpty() || item.hasData())
            builder.setNeutralButton(item.apk.isEmpty() ? "Download game data" : "Install", (d, w) -> { markNewsSeen(item, true); installFromNews(item); });
        if (!item.link.isEmpty()) builder.setNegativeButton("Open link", (d, w) -> { markNewsSeen(item, true); openNewsLink(item); });
        else builder.setNegativeButton("All news", (d, w) -> { if (!item.important) markNewsSeen(item, false); openNews(); });
        AlertDialog dialog = builder.create();
        // An important one only counts as read through a button, never by closing it.
        dialog.setCancelable(!item.important);
        if (!item.important) dialog.setOnCancelListener(d -> markNewsSeen(item, false));
        dialog.show();
    }

    /** The news list: pinned first, each with its buttons. Opening it marks ordinary news as read. */
    private void openNews() {
        boolean arabic = L.isArabic();
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(14), dp(4), dp(14), dp(4));
        if (newsItems.isEmpty()) body.addView(text("No news.", 15, MUTED, false));
        final AlertDialog[] holder = new AlertDialog[1];
        for (NewsFeed.Item item : newsItems) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(16), dp(12), dp(16), dp(12));
            boolean unread = newsUnread(item);
            card.setBackground(outlined(SURFACE, item.important && unread ? UPDATE_COLOR : unread ? ORANGE : STROKE, 14));
            if (item.pin || item.important || unread) {
                TextView badge = text("", 12, item.important ? UPDATE_COLOR : ORANGE, true);
                StringBuilder label = new StringBuilder();
                if (item.pin) label.append("📌 ").append(L.t("Pinned")).append("   ");
                if (item.important) label.append(L.t("Important")).append("   ");
                if (unread) label.append(L.t("New"));
                badge.setText(label.toString().trim());
                card.addView(badge);
            }
            TextView title = text("", 17, TEXT, true);
            title.setText(item.title(arabic));
            card.addView(title);
            String words = item.text(arabic);
            if (!words.isEmpty()) {
                TextView text = text("", 14, TEXT, false);
                text.setText(words);
                text.setTextIsSelectable(true);
                LinearLayout.LayoutParams p = params(-1, -2); p.topMargin = dp(4);
                card.addView(text, p);
            }
            LinearLayout actions = row(Gravity.CENTER_VERTICAL);
            if (!item.apk.isEmpty() || item.hasData()) {
                Button install = button(item.apk.isEmpty() ? "Game data" : "Install", ORANGE);
                install.setTextSize(13); compactGlyph(install);
                install.setOnClickListener(v -> { markNewsSeen(item, true); if (holder[0] != null) holder[0].dismiss(); installFromNews(item); });
                actions.addView(install, params(dp(120), dp(40)));
            }
            if (!item.link.isEmpty()) {
                Button open = button("Open link", SURFACE_ALT);
                open.setTextSize(13); compactGlyph(open);
                open.setOnClickListener(v -> { markNewsSeen(item, true); openNewsLink(item); });
                LinearLayout.LayoutParams p = params(dp(120), dp(40)); p.setMarginStart(dp(8));
                actions.addView(open, p);
            }
            if (item.important && unread) {
                Button ok = button("Got it", SURFACE_ALT);
                ok.setTextSize(13); compactGlyph(ok);
                ok.setOnClickListener(v -> { markNewsSeen(item, true); if (holder[0] != null) holder[0].dismiss(); openNews(); });
                LinearLayout.LayoutParams p = params(dp(120), dp(40)); p.setMarginStart(dp(8));
                actions.addView(ok, p);
            }
            if (actions.getChildCount() > 0) {
                LinearLayout.LayoutParams p = params(-1, -2); p.topMargin = dp(10);
                card.addView(actions, p);
            }
            LinearLayout.LayoutParams cardParams = params(-1, -2); cardParams.topMargin = dp(8);
            body.addView(card, cardParams);
            if (!item.important) markNewsSeen(item, false);
        }
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        holder[0] = new Dlg().setTitle("News").setView(scroll).setPositiveButton("Close", null).create();
        holder[0].show();
    }

    private void openNewsLink(NewsFeed.Item item) {
        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(item.link))); }
        catch (ActivityNotFoundException | SecurityException ex) { L.toast(this, "Android could not open this screen.", Toast.LENGTH_LONG); }
    }

    /** Downloads the announced APK and hands it to the same installer as "Install APK". */
    private void installFromNews(NewsFeed.Item item) {
        if (item.hasData()) { downloadNewsData(item, item.apk.isEmpty() ? null : () -> installApkFromNews(item)); return; }
        installApkFromNews(item);
    }

    /**
     * Downloads a News post's game data straight into Android/obb/<package>: a .zip is
     * unpacked there (a top folder named after the game is not doubled), any other file is
     * saved under its own name. Shows progress; Hide keeps it going. Then runs afterwards.
     */
    private void downloadNewsData(NewsFeed.Item item, Runnable afterwards) {
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            new Dlg().setTitle("Allow All files access?")
                    .setMessage("To put game data in the Android/obb folder, Aether Forge needs All files access. Allow it, come back, and press the button again.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Allow", (d, w) -> openPermissionScreen(this::requestObbAccess)).show();
            return;
        }
        final File folder = new File(Environment.getExternalStorageDirectory(), "Android/obb/" + item.pkg);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(18), dp(8), dp(18), dp(8));
        TextView status = text("Downloading…", 14, TEXT, false);
        body.addView(status);
        android.widget.ProgressBar bar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        LinearLayout.LayoutParams barParams = params(-1, dp(14)); barParams.topMargin = dp(10);
        body.addView(bar, barParams);
        body.addView(hint("You can hide this window: the download carries on."));
        final AlertDialog window = new Dlg().setTitle("Game data").setView(body).setPositiveButton("Hide", null).create();
        window.show();
        final boolean keptAwake = QuestKeepAwake.enabled(this) && QuestKeepAwake.begin(this);
        new Thread(() -> {
            PowerManager power = (PowerManager) getSystemService(POWER_SERVICE);
            PowerManager.WakeLock lock = power == null ? null : power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AetherForge:news-data");
            if (lock != null) lock.acquire(6L * 60L * 60L * 1000L);
            String error = null;
            File part = new File(folder, ".aetherforge-download.part");
            try {
                if (!folder.isDirectory() && !folder.mkdirs()) throw new IOException("folder");
                java.net.HttpURLConnection connection = (java.net.HttpURLConnection) new java.net.URL(item.obb).openConnection();
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(60000);
                connection.setRequestProperty("User-Agent", "AetherForge");
                String name;
                long size;
                try {
                    if (connection.getResponseCode() != 200) throw new IOException("HTTP " + connection.getResponseCode());
                    size = connection.getContentLengthLong();
                    name = newsFileName(connection.getHeaderField("Content-Disposition"), connection.getURL().getPath());
                    if (name == null) throw new IOException("name");
                    boolean zipped = name.toLowerCase(Locale.ROOT).endsWith(".zip");
                    if (size > 0 && folder.getUsableSpace() < (zipped ? size * 2 : size) + 200L * 1024L * 1024L) {
                        throw new IOException("space");
                    }
                    try (java.io.InputStream input = connection.getInputStream();
                         FileOutputStream output = new FileOutputStream(part)) {
                        byte[] buffer = new byte[256 * 1024];
                        long done = 0, last = 0;
                        int count;
                        while ((count = input.read(buffer)) != -1) {
                            output.write(buffer, 0, count);
                            done += count;
                            long now = System.currentTimeMillis();
                            if (now - last > 400) {
                                last = now;
                                final long d = done;
                                runOnUiThread(() -> {
                                    status.setText(formatBytes(d) + (size > 0 ? " / " + formatBytes(size) : ""));
                                    bar.setProgress(size > 0 ? (int) (d * 1000 / size) : 0);
                                });
                            }
                        }
                        output.getFD().sync();
                    }
                } finally {
                    connection.disconnect();
                }
                if (name.toLowerCase(Locale.ROOT).endsWith(".zip")) {
                    runOnUiThread(() -> { status.setText(L.t("Unpacking…")); bar.setIndeterminate(true); });
                    unpackNewsZip(part, folder, item.pkg);
                    part.delete();
                } else {
                    File target = new File(folder, name);
                    java.nio.file.Files.move(part.toPath(), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (IOException | RuntimeException ex) {
                part.delete();
                error = "space".equals(ex.getMessage())
                        ? "There is not enough free space on the headset for this game data."
                        : "The game data could not be downloaded. Check the Wi-Fi and try again.";
                Diag.log(this, "News game data failed (" + ex.getClass().getSimpleName() + ").");
            } finally {
                if (lock != null && lock.isHeld()) lock.release();
            }
            final String failed = error;
            runOnUiThread(() -> {
                if (keptAwake && !TransferKeepAliveService.hasSavedWork(this)) QuestKeepAwake.end(this);
                try { window.dismiss(); } catch (RuntimeException ignored) { }
                if (isFinishing() || isDestroyed()) return;
                if (failed != null) {
                    new Dlg().setTitle("Game data").setMessage(failed).setPositiveButton("OK", null).show();
                    return;
                }
                if (afterwards != null) afterwards.run();
                else new Dlg().setTitle("Game data").setMessage("The game data is in place. You can start the game.").setPositiveButton("OK", null).show();
            });
        }, "AetherForgeNewsData").start();
    }

    /** A safe file name for downloaded game data: from the server's answer, else the link. */
    private static String newsFileName(String disposition, String path) {
        String name = null;
        if (disposition != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)filename\\*?=(?:UTF-8'')?\"?([^\";]+)").matcher(disposition);
            if (m.find()) name = m.group(1);
        }
        if (name == null && path != null) name = path.substring(path.lastIndexOf('/') + 1);
        if (name == null) return null;
        try { name = java.net.URLDecoder.decode(name, "UTF-8"); } catch (Exception ignored) { }
        name = name.substring(name.lastIndexOf('/') + 1).trim();
        return name.matches("[A-Za-z0-9._ ()+-]{1,200}") && !name.startsWith(".") ? name : null;
    }

    /** Unpacks game data into the game's obb folder, never outside it. */
    private static void unpackNewsZip(File zip, File folder, String pkg) throws IOException {
        String root = folder.getCanonicalPath() + File.separator;
        try (java.util.zip.ZipInputStream input = new java.util.zip.ZipInputStream(new java.io.BufferedInputStream(new FileInputStream(zip), 256 * 1024))) {
            java.util.zip.ZipEntry entry;
            byte[] buffer = new byte[256 * 1024];
            while ((entry = input.getNextEntry()) != null) {
                String name = entry.getName().replace('\\', '/');
                if (name.startsWith(pkg + "/")) name = name.substring(pkg.length() + 1); // a top folder named after the game
                if (name.isEmpty()) continue;
                File out = new File(folder, name).getCanonicalFile();
                if (!out.getPath().startsWith(root)) continue;
                if (entry.isDirectory()) { out.mkdirs(); continue; }
                File parent = out.getParentFile();
                if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("folder");
                try (FileOutputStream output = new FileOutputStream(out)) {
                    int count;
                    while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                }
            }
        }
    }

    private void installApkFromNews(NewsFeed.Item item) {
        L.toast(this, "Downloading…", Toast.LENGTH_LONG);
        new Thread(() -> {
            File apk = new File(getCacheDir(), "news/" + Integer.toHexString(item.key().hashCode()) + ".apk");
            boolean ok = false;
            try {
                Updater.Release release = new Updater.Release();
                release.apkUrl = item.apk;
                Updater.download(release, apk, null);
                PackageInfo info = getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), 0);
                ok = info != null && info.packageName != null;
            } catch (IOException | RuntimeException ex) {
                Diag.log(this, "News download failed (" + ex.getClass().getSimpleName() + ").");
            }
            final boolean ready = ok;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (!ready) { apk.delete(); L.toast(this, "The app in this announcement could not be downloaded.", Toast.LENGTH_LONG); return; }
                importManualApk(Uri.fromFile(apk));
            });
        }, "AetherForgeNewsInstall").start();
    }

    // ---- App updates -------------------------------------------------------------------

    private String ownVersion() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (PackageManager.NameNotFoundException ex) { return ""; }
    }

    /**
     * Asks GitHub for the latest release. At start-up ({@code manual} false) it stays silent
     * unless there is something newer; from Settings it always reports the result.
     */
    private void checkForUpdate(boolean manual) { checkForUpdate(manual, manual); }

    private void checkForUpdate(boolean manual, boolean sayChecking) {
        if (sayChecking) L.toast(this, "Checking for a new version of Aether Forge…", Toast.LENGTH_SHORT);
        new Thread(() -> {
            Updater.Release release = null;
            boolean failed = false;
            try { release = Updater.latest(getApplicationContext()); }
            catch (IOException | RuntimeException ex) {
                failed = true;
                Diag.log(this, "Update check failed (" + ex.getClass().getSimpleName() + ").");
            }
            final Updater.Release found = release;
            final boolean checkFailed = failed;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                lastUpdateCheck = System.currentTimeMillis();
                if (checkFailed) { refreshUpdateChip(); if (manual) L.toast(this, "Could not check for Aether Forge updates.", Toast.LENGTH_LONG); return; }
                if (!BuildConfig.OFFICIAL && officialInstalled()) {
                    // The official app is on the headset and updates itself: nothing to offer here.
                    availableUpdate = null;
                    refreshUpdateChip();
                    if (manual) L.toast(this, "The official Aether Forge is installed and updates itself.", Toast.LENGTH_LONG);
                    return;
                }
                if (found == null || !Updater.isNewer(found.version, ownVersion())) {
                    availableUpdate = null;
                    refreshUpdateChip();
                    if (manual) L.toast(this, "Aether Forge is up to date.", Toast.LENGTH_LONG);
                    return;
                }
                availableUpdate = found;
                refreshUpdateChip();
                // "Don't show again" silences one version only: anything newer asks again.
                String skipped = preferences.getString("update_skip_version", "");
                if (!manual && !skipped.isEmpty() && !Updater.isNewer(found.version, skipped)) return;
                showUpdatePrompt(found, manual);
            });
        }, "AetherForgeUpdateCheck").start();
    }

    // ---- Update window and What's new -------------------------------------------------

    /** A window with a coloured header (app icon, title, subtitle), a body and a row of buttons. */
    private final class Sheet {
        final android.app.Dialog dialog;
        final LinearLayout body;
        final LinearLayout actions;
        final TextView title;
        final TextView subtitle;

        Sheet(String titleText, String subtitleText) {
            dialog = new android.app.Dialog(MainActivity.this);
            dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
            LinearLayout root = new LinearLayout(MainActivity.this);
            root.setOrientation(LinearLayout.VERTICAL);
            GradientDrawable card = rounded(SURFACE, 24);
            card.setStroke(dp(1), STROKE);
            root.setBackground(card);
            root.setClipToOutline(true);
            root.setLayoutDirection(L.isArabic() ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);

            LinearLayout header = new LinearLayout(MainActivity.this);
            header.setOrientation(LinearLayout.HORIZONTAL);
            header.setGravity(Gravity.CENTER_VERTICAL);
            header.setPadding(dp(24), dp(22), dp(24), dp(22));
            GradientDrawable band = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{ORANGE, PINK, PURPLE});
            float r = dp(24);
            band.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
            header.setBackground(band);
            ImageView icon = new ImageView(MainActivity.this);
            icon.setImageResource(R.mipmap.ic_forge);
            icon.setBackground(rounded(Color.argb(55, 255, 255, 255), 18));
            icon.setPadding(dp(6), dp(6), dp(6), dp(6));
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(dp(60), dp(60));
            iconParams.setMarginEnd(dp(16));
            header.addView(icon, iconParams);
            LinearLayout titles = new LinearLayout(MainActivity.this);
            titles.setOrientation(LinearLayout.VERTICAL);
            title = new TextView(MainActivity.this);
            title.setText(L.t(titleText));
            title.setTextSize(22);
            title.setTextColor(Color.WHITE);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            titles.addView(title);
            subtitle = new TextView(MainActivity.this);
            subtitle.setText(subtitleText);
            subtitle.setTextSize(14);
            subtitle.setTextColor(Color.argb(225, 255, 255, 255));
            titles.addView(subtitle);
            header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
            root.addView(header, new LinearLayout.LayoutParams(-1, -2));

            body = new LinearLayout(MainActivity.this);
            body.setOrientation(LinearLayout.VERTICAL);
            body.setPadding(dp(24), dp(20), dp(24), dp(6));
            root.addView(body, new LinearLayout.LayoutParams(-1, -2));

            actions = new LinearLayout(MainActivity.this);
            actions.setOrientation(LinearLayout.HORIZONTAL);
            actions.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);
            actions.setPadding(dp(24), dp(14), dp(24), dp(22));
            root.addView(actions, new LinearLayout.LayoutParams(-1, -2));

            dialog.setContentView(root);
            android.view.Window window = dialog.getWindow();
            if (window != null) window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        }

        Button action(String label, boolean primary, View.OnClickListener listener) {
            Button b = button(label, primary ? ORANGE : SURFACE_ALT);
            b.setPadding(dp(24), 0, dp(24), 0);
            b.setMinWidth(dp(130));
            b.setOnClickListener(listener);
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, dp(46));
            p.setMarginStart(dp(10));
            actions.addView(b, p);
            return b;
        }

        /** A plain text link on the far side of the buttons. */
        TextView quietAction(String label, View.OnClickListener listener) {
            TextView link = new TextView(MainActivity.this);
            link.setText(L.t(label));
            link.setTextSize(14);
            link.setTextColor(MUTED);
            link.setPadding(dp(4), dp(10), dp(4), dp(10));
            link.setOnClickListener(listener);
            actions.addView(link, 0, new LinearLayout.LayoutParams(-2, -2));
            actions.addView(new View(MainActivity.this), 1, new LinearLayout.LayoutParams(0, 1, 1f));
            return link;
        }

        void show() {
            dialog.show();
            android.view.Window window = dialog.getWindow();
            if (window != null) window.setLayout(dp(620), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
    }

    /** Release notes as a neat list: bullets with a coloured dot, short lines as small headings. */
    private void addNotesBox(LinearLayout target, String readable, int maxHeightDp) {
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(18), dp(8), dp(18), dp(16));
        int direction = L.isArabic() ? View.TEXT_DIRECTION_RTL : View.TEXT_DIRECTION_LTR;
        for (String raw : readable.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("• ")) {
                LinearLayout item = row(Gravity.TOP);
                View dot = new View(this);
                dot.setBackground(gradient(4, ORANGE, PINK));
                LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dp(8), dp(8));
                dotParams.setMarginEnd(dp(12));
                dotParams.topMargin = dp(8);
                item.addView(dot, dotParams);
                TextView words = new TextView(this);
                words.setText(line.substring(2).trim());
                words.setTextSize(15);
                words.setTextColor(TEXT);
                words.setLineSpacing(0, 1.15f);
                words.setTextDirection(direction);
                item.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
                LinearLayout.LayoutParams itemParams = params(-1, -2);
                itemParams.topMargin = dp(10);
                list.addView(item, itemParams);
            } else {
                boolean heading = line.length() <= 60 && !line.endsWith(".");
                TextView words = new TextView(this);
                words.setText(line);
                words.setTextSize(14);
                words.setTextColor(heading ? CYAN : MUTED);
                if (heading) words.setTypeface(Typeface.DEFAULT_BOLD);
                words.setLineSpacing(0, 1.15f);
                words.setTextDirection(direction);
                LinearLayout.LayoutParams p = params(-1, -2);
                p.topMargin = dp(heading ? 14 : 8);
                list.addView(words, p);
            }
        }
        ScrollView scroller = new ScrollView(this);
        scroller.setVerticalScrollBarEnabled(true);
        scroller.setScrollbarFadingEnabled(false);
        scroller.setBackground(outlined(BACKGROUND, STROKE, 16));
        scroller.addView(list);
        LinearLayout.LayoutParams boxParams = new LinearLayout.LayoutParams(-1, -2);
        target.addView(scroller, boxParams);
        // Long notes scroll inside the box instead of pushing the buttons off the panel.
        scroller.post(() -> {
            if (scroller.getHeight() > dp(maxHeightDp)) { boxParams.height = dp(maxHeightDp); scroller.setLayoutParams(boxParams); }
        });
    }

    private TextView versionChip(String version, boolean isNew) {
        TextView chip = new TextView(this);
        chip.setText("v" + version);
        chip.setTextSize(15);
        chip.setTypeface(Typeface.DEFAULT_BOLD);
        chip.setTextColor(isNew ? Color.WHITE : MUTED);
        chip.setPadding(dp(14), dp(6), dp(14), dp(6));
        chip.setBackground(isNew ? gradient(14, ORANGE, PINK) : outlined(SURFACE_ALT, STROKE, 14));
        return chip;
    }

    private static Updater.Release availableUpdate;
    private Button headerUpdate;
    private View headerTitle;
    private TextView headerTitleText;
    private Button headerMode;
    private LinearLayout.LayoutParams headerModeParams;
    private Button headerNewsButton;
    private LinearLayout headerBar;
    private boolean headerCompact;

    /**
     * Makes room for the Update button: the mode and News buttons shrink to their words, the
     * gap after the title narrows and the title gets a little smaller. Everything grows back
     * when the button goes. The change is animated.
     */
    private void setHeaderCompact(boolean compact) {
        if (headerBar == null || headerMode == null || headerTitleText == null) return;
        if (compact == headerCompact) return;
        headerCompact = compact;
        // Animate only once the bar is on screen; while it is being built, just set the sizes.
        if (headerBar.isAttachedToWindow() && headerBar.isLaidOut()) {
            android.transition.AutoTransition slide = new android.transition.AutoTransition();
            slide.setDuration(260);
            android.transition.TransitionManager.beginDelayedTransition(headerBar, slide);
        }
        for (Button b : new Button[]{headerMode, headerNewsButton}) {
            if (b == null) continue; // no News button in a custom build
            int min = compact ? 0 : dp(b == headerMode ? 128 : 110);
            b.setMinWidth(min);
            b.setMinimumWidth(min);
            b.setTextSize(compact ? 13 : 14);
            b.setPadding(compact ? dp(12) : dp(16), b.getPaddingTop(), compact ? dp(12) : dp(16), b.getPaddingBottom());
        }
        if (headerModeParams != null) { headerModeParams.setMarginStart(dp(compact ? 10 : 18)); headerMode.setLayoutParams(headerModeParams); }
        headerTitleText.setTextSize(compact ? 25 : 31);
        float width = headerTitleText.getPaint().measureText(headerTitleText.getText().toString());
        headerTitleText.getPaint().setShader(new android.graphics.LinearGradient(0, 0, Math.max(1f, width), 0,
                new int[]{ORANGE, PINK, PURPLE, CYAN}, null, android.graphics.Shader.TileMode.CLAMP));
        headerTitleText.invalidate();
    }
    private android.animation.ObjectAnimator updatePulse;
    private TextView settingsUpdateStatus;
    /** Rechecks the Settings Permissions card; set only while Settings is open. */
    private Runnable permissionsRefresh;

    /**
     * One line of the Permissions card: what it is, what it is for, whether it is allowed, and
     * a button (hidden once allowed) that opens the place to allow it. Returns the recheck.
     */
    private Runnable permissionRow(LinearLayout card, String name, String why,
                                   java.util.function.BooleanSupplier allowed, String action, Runnable ask) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout words = new LinearLayout(this);
        words.setOrientation(LinearLayout.VERTICAL);
        words.addView(text(name, 15, TEXT, true));
        TextView state = text("", 13, MUTED, true);
        words.addView(state);
        words.addView(hint(why));
        row.addView(words, new LinearLayout.LayoutParams(0, -2, 1f));
        Button button = button(action, ORANGE);
        button.setOnClickListener(v -> ask.run());
        LinearLayout.LayoutParams buttonParams = params(-2, dp(42));
        buttonParams.setMarginStart(dp(12));
        row.addView(button, buttonParams);
        LinearLayout.LayoutParams rowParams = params(-1, -2);
        rowParams.topMargin = dp(10);
        card.addView(row, rowParams);
        Runnable check = () -> {
            boolean ok;
            try { ok = allowed.getAsBoolean(); } catch (RuntimeException ex) { ok = false; }
            state.setText(L.t(ok ? "\u2713 Allowed" : "\u2717 Not allowed"));
            state.setTextColor(ok ? GREEN : ORANGE);
            button.setVisibility(ok ? View.GONE : View.VISIBLE);
        };
        check.run();
        return check;
    }

    /** Opens one of the headset's permission screens; says so if this headset has none. */
    private void openPermissionScreen(Runnable open) {
        try { open.run(); }
        catch (ActivityNotFoundException | SecurityException ex) {
            L.toast(this, "This headset does not provide that settings screen.", Toast.LENGTH_LONG);
        }
    }
    private long lastUpdateCheck;

    /** Shows or hides the header's Update button and keeps the Settings line in step. */
    private void refreshUpdateChip() {
        if (headerUpdate != null) {
            boolean show = availableUpdate != null && Updater.isNewer(availableUpdate.version, ownVersion());
            if (headerBar != null && headerBar.isAttachedToWindow() && headerBar.isLaidOut()
                    && (headerUpdate.getVisibility() == View.VISIBLE) != show) {
                android.transition.AutoTransition fade = new android.transition.AutoTransition();
                fade.setDuration(260);
                android.transition.TransitionManager.beginDelayedTransition(headerBar, fade);
            }
            headerUpdate.setVisibility(show ? View.VISIBLE : View.GONE);
            // The bar has almost no spare room on a Quest panel: while the Update button is
            // shown, the mode and News buttons and the title shrink a little to make room.
            setHeaderCompact(show);
            if (show) {
                headerUpdate.setText("\u2B06 " + L.t("Update") + " " + availableUpdate.version);
                if (updatePulse == null) {
                    updatePulse = android.animation.ObjectAnimator.ofPropertyValuesHolder(headerUpdate,
                            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_X, 1f, 1.06f),
                            android.animation.PropertyValuesHolder.ofFloat(View.SCALE_Y, 1f, 1.06f));
                    updatePulse.setDuration(900);
                    updatePulse.setRepeatCount(android.animation.ValueAnimator.INFINITE);
                    updatePulse.setRepeatMode(android.animation.ValueAnimator.REVERSE);
                    updatePulse.start();
                }
            } else if (updatePulse != null) {
                updatePulse.cancel();
                updatePulse = null;
                headerUpdate.setScaleX(1f);
                headerUpdate.setScaleY(1f);
            }
        }
        if (settingsUpdateStatus != null) {
            settingsUpdateStatus.setText(availableUpdate != null
                    ? L.t("Version") + " " + availableUpdate.version + " " + L.t("is available.")
                    : lastUpdateCheck > 0 ? L.t("You have the latest version.") : "");
            settingsUpdateStatus.setTextColor(availableUpdate != null ? ORANGE : GREEN);
        }
    }

    private void showUpdatePrompt(Updater.Release release, boolean manual) {
        startupPopupShown = true;
        new UpdateWindow(release, manual, null).sheet.show();
    }

    /** The update window: offer, download with progress, then install. */
    private final class UpdateWindow {
        final Updater.Release release;
        final boolean manual;
        final Sheet sheet;
        final LinearLayout progressBox;
        final ProgressBar bar;
        final TextView status;
        final TextView detail;
        final Button secondary;
        final Button primary;
        TextView skip;

        UpdateWindow(Updater.Release release, boolean manual, File readyApk) {
            this.release = release;
            this.manual = manual;
            sheet = new Sheet(readyApk == null ? "Update available" : "Update ready", L.t("Aether Forge") + " " + release.version);

            LinearLayout versions = row(Gravity.CENTER_VERTICAL);
            versions.addView(versionChip(ownVersion(), false));
            TextView arrow = new TextView(MainActivity.this);
            arrow.setText(L.isArabic() ? "←" : "→");
            arrow.setTextSize(20);
            arrow.setTextColor(MUTED);
            arrow.setPadding(dp(12), 0, dp(12), 0);
            versions.addView(arrow);
            versions.addView(versionChip(release.version, true));
            sheet.body.addView(versions);

            String notes = Updater.readableNotes(release.notes, L.isArabic());
            if (notes.length() > 4000) notes = notes.substring(0, 4000) + "…";
            if (!notes.isEmpty()) {
                TextView label = new TextView(MainActivity.this);
                label.setText(L.t("What's new"));
                label.setTextSize(13);
                label.setTypeface(Typeface.DEFAULT_BOLD);
                label.setTextColor(MUTED);
                LinearLayout.LayoutParams labelParams = params(-1, -2);
                labelParams.topMargin = dp(18);
                labelParams.bottomMargin = dp(8);
                sheet.body.addView(label, labelParams);
                addNotesBox(sheet.body, notes, 280);
            }

            progressBox = new LinearLayout(MainActivity.this);
            progressBox.setOrientation(LinearLayout.VERTICAL);
            progressBox.setVisibility(View.GONE);
            status = new TextView(MainActivity.this);
            status.setTextSize(16);
            status.setTypeface(Typeface.DEFAULT_BOLD);
            status.setTextColor(TEXT);
            progressBox.addView(status);
            bar = new ProgressBar(MainActivity.this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000);
            bar.setProgressTintList(android.content.res.ColorStateList.valueOf(ORANGE));
            bar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ORANGE));
            bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(SURFACE_ALT));
            LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(-1, dp(10));
            barParams.topMargin = dp(10);
            progressBox.addView(bar, barParams);
            detail = new TextView(MainActivity.this);
            detail.setTextSize(13);
            detail.setTextColor(MUTED);
            LinearLayout.LayoutParams detailParams = params(-1, -2);
            detailParams.topMargin = dp(8);
            progressBox.addView(detail, detailParams);
            LinearLayout.LayoutParams boxParams = params(-1, -2);
            boxParams.topMargin = dp(18);
            sheet.body.addView(progressBox, boxParams);

            secondary = sheet.action("Not now", false, v -> sheet.dialog.dismiss());
            primary = sheet.action("Update now", true, v -> startDownload());
            if (!manual && readyApk == null) skip = sheet.quietAction("Don't show again", v -> {
                preferences.edit().putString("update_skip_version", release.version).apply();
                sheet.dialog.dismiss();
            });
            if (readyApk != null) readyToInstall(readyApk);
        }

        void startDownload() {
            primary.setVisibility(View.GONE);
            if (skip != null) skip.setVisibility(View.GONE);
            secondary.setText(L.t("Hide"));
            progressBox.setVisibility(View.VISIBLE);
            status.setTextColor(TEXT);
            status.setText(L.t("Downloading the update…"));
            detail.setText("");
            bar.setIndeterminate(true);
            File apk = new File(getCacheDir(), "update/aetherforge-update.apk");
            new Thread(() -> {
                boolean ok = false;
                try {
                    Updater.Progress progress = (done, total) -> runOnUiThread(() -> showProgress(done, total));
                    try {
                        Updater.download(release, apk, progress);
                    } catch (IOException first) {
                        // The link may have died since it was found: ask the sources for a new one, once.
                        Diag.log(MainActivity.this, "Update download failed (" + first.getClass().getSimpleName() + "); looking for a new link.");
                        runOnUiThread(() -> { status.setText(L.t("The download link did not work. Looking for a new one…")); bar.setIndeterminate(true); });
                        Updater.Release fresh = null;
                        try { fresh = Updater.latest(getApplicationContext()); } catch (IOException | RuntimeException ignored) { }
                        if (fresh == null || (fresh.apkUrl.equals(release.apkUrl) && fresh.backupUrl.equals(release.backupUrl))) throw first;
                        apk.delete();
                        runOnUiThread(() -> status.setText(L.t("Downloading the update…")));
                        Updater.download(fresh, apk, progress);
                    }
                    // Never hand Android anything that is not a build of this same app.
                    PackageInfo info = getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), 0);
                    ok = info != null && (getPackageName().equals(info.packageName)
                            || (!BuildConfig.OFFICIAL && OFFICIAL_PACKAGE.equals(info.packageName)));
                } catch (IOException | RuntimeException ex) {
                    Diag.log(MainActivity.this, "Update download failed (" + ex.getClass().getSimpleName() + ").");
                }
                final boolean ready = ok;
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (!ready) { apk.delete(); failed(); return; }
                    if (sheet.dialog.isShowing()) readyToInstall(apk);
                    else new UpdateWindow(release, manual, apk).sheet.show(); // it was hidden: bring it back
                });
            }, "AetherForgeUpdateDownload").start();
        }

        void showProgress(long done, long total) {
            if (total > 0) {
                bar.setIndeterminate(false);
                bar.setProgress((int) Math.min(1000, done * 1000 / total));
                detail.setText(formatProgressBytes(done) + " / " + formatProgressBytes(total) + "  ·  " + Math.min(100, done * 100 / total) + "%");
            } else detail.setText(formatProgressBytes(done));
        }

        void failed() {
            if (!sheet.dialog.isShowing()) {
                L.toast(MainActivity.this, "Could not download the update.", Toast.LENGTH_LONG);
                return;
            }
            progressBox.setVisibility(View.VISIBLE);
            bar.setIndeterminate(false);
            bar.setProgress(0);
            status.setTextColor(PINK);
            status.setText(L.t("Could not download the update."));
            detail.setText(L.t("Check the internet connection and try again."));
            secondary.setText(L.t("Close"));
            primary.setText(L.t("Try again"));
            primary.setVisibility(View.VISIBLE);
            primary.setOnClickListener(v -> startDownload());
        }

        void readyToInstall(File apk) {
            if (skip != null) skip.setVisibility(View.GONE);
            progressBox.setVisibility(View.VISIBLE);
            bar.setIndeterminate(false);
            bar.setProgress(1000);
            status.setTextColor(TEXT);
            if (silentPossible()) {
                status.setText(L.t("Installing…"));
                detail.setText(L.t(BuildConfig.OFFICIAL ? "Aether Forge closes for a moment and opens again by itself."
                        : "This takes a moment."));
                secondary.setVisibility(View.GONE);
                primary.setVisibility(View.GONE);
                install(apk);
                return;
            }
            sheet.title.setText(L.t("Update ready"));
            status.setText(L.t("Ready to install"));
            detail.setText(L.t(BuildConfig.OFFICIAL ? "Android asks you to confirm. Aether Forge then opens again by itself."
                    : "Android asks you to confirm."));
            secondary.setText(L.t("Later"));
            secondary.setOnClickListener(v -> sheet.dialog.dismiss());
            primary.setText(L.t("Install now"));
            primary.setVisibility(View.VISIBLE);
            primary.setOnClickListener(v -> { sheet.dialog.dismiss(); install(apk); });
        }

        void install(File apk) {
            // A custom build installs the official app next to itself: explain once it is in.
            if (!BuildConfig.OFFICIAL) preferences.edit().putBoolean("official_install_started", true)
                    .putBoolean("official_notice_done", false).apply();
            // The receiver reopens the app once the new copy is in, and the new copy shows What's new.
            preferences.edit()
                    .putLong(BootLaunchReceiver.PREF_RELAUNCH_AT, System.currentTimeMillis())
                    .putString("whats_new_notes_" + release.version, release.notes == null ? "" : release.notes)
                    .commit();
            importManualApk(Uri.fromFile(apk));
            // If the quiet install falls back to Android's own window, do not leave this one in the way.
            loadingHandler.postDelayed(() -> { if (sheet.dialog.isShowing()) sheet.dialog.dismiss(); }, 20000);
        }
    }

    private void chooseManualApk() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/vnd.android.package-archive");
        try { startActivityForResult(intent, PICK_APK_FILE); }
        catch (ActivityNotFoundException ex) { L.toast(this, "No file picker is available.", Toast.LENGTH_LONG); }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleApkIntent(intent);
    }

    private void handleApkIntent(Intent intent) {
        if (intent == null || intent.getData() == null) return;
        String action = intent.getAction();
        if (Intent.ACTION_VIEW.equals(action) || "android.intent.action.INSTALL_PACKAGE".equals(action)) {
            importManualApk(intent.getData());
        }
    }

    private boolean isApkIntent(Intent intent) {
        if (intent == null || intent.getData() == null) return false;
        return Intent.ACTION_VIEW.equals(intent.getAction())
                || "android.intent.action.INSTALL_PACKAGE".equals(intent.getAction());
    }

    private void importManualApk(Uri uri) {
        L.toast(this, "Copying the selected APK into private app storage…", Toast.LENGTH_SHORT);
        apkImports.execute(() -> {
            File staging = new File(getFilesDir(), "manual-installs/" + UUID.randomUUID());
            File apk = new File(staging, "selected.apk");
            try {
                if (!staging.mkdirs() && !staging.isDirectory()) throw new IOException("Could not create private install staging.");
                try (InputStream input = getContentResolver().openInputStream(uri);
                     java.io.FileOutputStream output = new java.io.FileOutputStream(apk)) {
                    if (input == null) throw new IOException("Could not open the selected APK.");
                    byte[] buffer = new byte[64 * 1024]; long total = 0; int count;
                    while ((count = input.read(buffer)) != -1) {
                        total += count;
                        if (total > MAX_MANUAL_APK_BYTES || total + 32L * 1024L * 1024L > apk.getParentFile().getUsableSpace())
                            throw new IOException("The APK is too large for available headset storage.");
                        output.write(buffer, 0, count);
                    }
                    output.getFD().sync();
                }
                if (apk.length() < 4) throw new IOException("The selected file is not a valid APK.");
                PackageInfo info = getPackageManager().getPackageArchiveInfo(apk.getAbsolutePath(), 0);
                if (info == null || info.packageName == null || info.packageName.isEmpty()) throw new IOException("Android could not read this APK.");
                ApplicationInfo appInfo = info.applicationInfo;
                appInfo.sourceDir = apk.getAbsolutePath(); appInfo.publicSourceDir = apk.getAbsolutePath();
                String label = String.valueOf(appInfo.loadLabel(getPackageManager()));
                long version = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
                CatalogEntry entry = new CatalogEntry(new String[]{label, "Manual APK", info.packageName,
                        Long.toString(version), "", "", ""});
                Job job = new Job(entry);
                job.manualApk = true;
                job.releaseFiles = new ForgeServerClient.ReleaseFiles(Collections.singletonList(apk),
                        Collections.emptyList(), staging);
                runOnUiThread(() -> queueManualInstall(job));
            } catch (Exception ex) {
                ForgeServerClient.cleanupRelease(new File(getFilesDir(), "manual-installs"), staging);
                runOnUiThread(() -> L.toast(this, "Could not prepare this APK for installation.", Toast.LENGTH_LONG));
            }
        });
    }

    private void queueManualInstall(Job job) {
        jobs.add(0, job);
        boolean otherWork = activeJob != null || !pendingJobs.isEmpty() || !readyJobs.isEmpty();
        if (!canInstallPackages()) {
            job.downloadReady = true; job.awaitingInstallPermission = true; job.stage = "Waiting for Android install permission…";
            if (otherWork) { batchMode = true; readyJobs.add(job); }
            else { activeJob = job; manualPermissionJob = job; requestInstallPermission(); }
            renderQueue();
            return;
        }
        if (otherWork && isSelfUpdate(job)) {
            // The update goes first: it installs the moment the current item finishes.
            job.downloadReady = true; job.stage = "Ready to install"; readyJobs.add(0, job);
            waitingUpdate = job;
            L.toast(this, "The Aether Forge update installs as soon as the current item finishes.", Toast.LENGTH_LONG);
            renderQueue();
        } else if (otherWork) {
            batchMode = true; job.downloadReady = true; job.stage = "Ready to install"; readyJobs.add(job);
            renderQueue();
        } else {
            activeJob = job;
            submitInstall(job.entry, job.releaseFiles, job);
        }
    }

    private boolean canInstallPackages() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O || getPackageManager().canRequestPackageInstalls();
    }

    private void requestInstallPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !canInstallPackages()) {
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())));
        }
    }

    private void pickConfigFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"application/json", "text/plain", "application/octet-stream"});
        try { startActivityForResult(intent, PICK_CONFIG_FILE); }
        catch (ActivityNotFoundException ex) { L.toast(this, "No file picker is available.", Toast.LENGTH_LONG); }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (requestCode == PICK_APK_FILE) { importManualApk(data.getData()); return; }
        if (requestCode != PICK_CONFIG_FILE) return;
        Uri uri = data.getData();
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("Could not open the selected file.");
            byte[] bytes = readLimited(input, MAX_CONFIG_BYTES);
            String content = new String(bytes, StandardCharsets.UTF_8).replace("\uFEFF", "").trim();
            ImportedConfig imported = parseImportedConfig(content);
            String base = imported.baseUri;
            URI parsed = URI.create(base);
            if (!"https".equalsIgnoreCase(parsed.getScheme()) || parsed.getHost() == null || parsed.getUserInfo() != null)
                throw new IOException("The config must contain a valid HTTPS baseUri.");
            if (!base.endsWith("/")) base += "/";
            // An imported server gets only its own key and password, never the built-in ones.
            String ownKey = imported.apiKey == null ? "" : imported.apiKey;
            SharedPreferences.Editor save = preferences.edit().putString("server_base_uri", base)
                    .putBoolean(RemoteConfig.PREF_BUILT_IN_KEY, false)
                    .putString(RemoteConfig.PREF_OWN_KEY, ownKey);
            if (imported.archivePassword != null) save.putString("server_archive_password", imported.archivePassword);
            else save.remove("server_archive_password");
            save.apply();
            RemoteConfig.rememberConfig(this, base, configuredArchivePassword(), "file", ownKey);
            L.toast(this, "Config imported privately. Refreshing library…", Toast.LENGTH_LONG);
            connectToCatalog();
        } catch (Exception ex) {
            L.toast(this, "Config file could not be imported. Check the file format and try again.", Toast.LENGTH_LONG);
        }
    }

    private ImportedConfig parseImportedConfig(String content) throws Exception {
        ImportedConfig result = new ImportedConfig();
        if (content.startsWith("{")) {
            JSONObject json = new JSONObject(content);
            result.baseUri = findJsonValue(json, "baseuri", "baseurl", "base_uri", "base_url", "publicbaseuri", "url", "endpoint", "mirror");
            String encoded = findJsonValue(json, "passwordbase64", "archivepasswordbase64", "password_base64");
            if (encoded != null) result.archivePassword = decodeConfigPassword(encoded, true);
            else {
                String password = findJsonValue(json, "archivepassword", "archive_password");
                if (password != null) result.archivePassword = decodeConfigPassword(password, false);
                else {
                    password = findJsonValue(json, "password");
                    if (password != null) result.archivePassword = decodeConfigPassword(password, true);
                }
            }
        } else {
            Map<String, String> values = new HashMap<>();
            for (String line : content.split("\\r?\\n")) {
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith(";") || trimmed.startsWith("//")) continue;
                int split = delimiterIndex(trimmed);
                if (split <= 0) {
                    if (trimmed.startsWith("https://") && result.baseUri == null) result.baseUri = unquote(trimmed);
                    continue;
                }
                String key = normalizeKey(unquote(trimmed.substring(0, split)));
                String value = unquote(trimmed.substring(split + 1).trim());
                values.put(key, value);
            }
            result.baseUri = firstValue(values, "baseuri", "baseurl", "base_uri", "base_url", "publicbaseuri", "url", "endpoint", "mirror");
            if (result.baseUri == null) result.baseUri = findTextUrl(content);
            String encoded = firstValue(values, "passwordbase64", "archivepasswordbase64", "password_base64");
            if (encoded != null) result.archivePassword = decodeConfigPassword(encoded, true);
            else {
                String password = firstValue(values, "archivepassword", "archive_password");
                if (password != null) result.archivePassword = decodeConfigPassword(password, false);
                else {
                    password = firstValue(values, "password");
                    if (password != null) result.archivePassword = decodeConfigPassword(password, true);
                }
            }
        }
        if (content.startsWith("{")) result.apiKey = findJsonValue(new JSONObject(content), "apikey", "api_key", "x-api-key");
        else {
            for (String line : content.split("\\r?\\n")) {
                String trimmed = line.trim();
                int split = delimiterIndex(trimmed);
                if (split <= 0) continue;
                String key = normalizeKey(unquote(trimmed.substring(0, split)));
                if (key.equals(normalizeKey("apikey")) || key.equals(normalizeKey("api_key")) || key.equals(normalizeKey("x-api-key")))
                    result.apiKey = unquote(trimmed.substring(split + 1).trim());
            }
        }
        if (result.apiKey != null && result.apiKey.trim().isEmpty()) result.apiKey = null;
        if (result.baseUri == null || result.baseUri.trim().isEmpty()) throw new IOException("No baseUri or server URL was found in the config.");
        result.baseUri = result.baseUri.trim();
        return result;
    }

    private String findJsonValue(JSONObject object, String... wanted) {
        for (String key : wanted) {
            String value = findJsonKeyValue(object, key);
            if (value != null) return value;
        }
        return null;
    }

    private String findJsonKeyValue(JSONObject object, String wanted) {
        java.util.Iterator<String> keys = object.keys();
        while (keys.hasNext()) {
            String key = keys.next(); Object value = object.opt(key);
            if (normalizeKey(key).equals(normalizeKey(wanted)) && value instanceof String) return ((String) value).trim();
        }
        keys = object.keys();
        while (keys.hasNext()) {
            Object value = object.opt(keys.next());
            if (value instanceof JSONObject) {
                String nested = findJsonKeyValue((JSONObject) value, wanted);
                if (nested != null) return nested;
            }
        }
        return null;
    }

    private String decodeConfigPassword(String value, boolean preferBase64) throws IOException {
        if (!preferBase64) return value;
        try {
            byte[] decoded = android.util.Base64.decode(value, android.util.Base64.DEFAULT);
            String candidate = new String(decoded, StandardCharsets.UTF_8);
            for (int i = 0; i < candidate.length(); i++) if (Character.isISOControl(candidate.charAt(i))) return value;
            return candidate;
        } catch (IllegalArgumentException ex) { return value; }
    }

    private int delimiterIndex(String line) {
        int equal = line.indexOf('='); int colon = line.indexOf(':');
        if (equal < 0) return colon;
        if (colon < 0) return equal;
        return Math.min(equal, colon);
    }

    private String unquote(String value) {
        String text = value.trim();
        if (text.length() >= 2 && ((text.startsWith("\"") && text.endsWith("\"")) || (text.startsWith("'") && text.endsWith("'"))))
            return text.substring(1, text.length() - 1).trim();
        return text;
    }

    private String normalizeKey(String key) { return key == null ? "" : key.replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT); }

    private String firstValue(Map<String, String> values, String... keys) {
        for (String key : keys) { String value = values.get(normalizeKey(key)); if (value != null && !value.isEmpty()) return value; }
        return null;
    }

    private String findTextUrl(String content) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("https://[^\\s\\\"'<>]+", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(content);
        return matcher.find() ? unquote(matcher.group()) : null;
    }

    private byte[] readLimited(InputStream input, int limit) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[4096]; int n;
        while ((n = input.read(buffer)) >= 0) { if (out.size() + n > limit) throw new IOException("Config is too large."); out.write(buffer, 0, n); }
        return out.toByteArray();
    }

    private String configuredBaseUri() { return RemoteConfig.baseUri(preferences); }
    private String configuredArchivePassword() { return RemoteConfig.archivePassword(preferences); }

    private String savedChoice(String key, String fallback, String... allowed) {
        String choice = preferences.getString(key, fallback);
        for (String item : allowed) if (item.equals(choice)) return choice;
        return fallback;
    }

    private void applyTheme() {
        if (!simpleUi) {
            // The Aether Forge look: near-black with ember orange, violet and cyan.
            BACKGROUND = Color.rgb(8, 7, 13); SURFACE = Color.rgb(20, 18, 29); SURFACE_ALT = Color.rgb(30, 27, 43);
            TEXT = Color.rgb(245, 242, 251); MUTED = Color.rgb(166, 159, 188); ACCENT = Color.rgb(64, 140, 255);
            GREEN = Color.rgb(24, 178, 130); PURPLE = Color.rgb(140, 84, 255);
            applyAccent();
            return;
        }
        if ("Light".equals(activeTheme)) {
            BACKGROUND = Color.rgb(235, 239, 244); SURFACE = Color.rgb(255, 255, 255); SURFACE_ALT = Color.rgb(220, 227, 235);
            TEXT = Color.rgb(27, 34, 46); MUTED = Color.rgb(82, 94, 110); ACCENT = Color.rgb(55, 112, 220); GREEN = Color.rgb(28, 145, 82); PURPLE = Color.rgb(125, 79, 190);
        } else if ("Ocean".equals(activeTheme)) {
            BACKGROUND = Color.rgb(7, 25, 35); SURFACE = Color.rgb(11, 45, 58); SURFACE_ALT = Color.rgb(16, 62, 77);
            TEXT = Color.rgb(229, 247, 250); MUTED = Color.rgb(144, 190, 200); ACCENT = Color.rgb(37, 160, 190); GREEN = Color.rgb(48, 198, 139); PURPLE = Color.rgb(179, 129, 225);
        } else {
            BACKGROUND = Color.rgb(15, 19, 27); SURFACE = Color.rgb(27, 34, 46); SURFACE_ALT = Color.rgb(36, 44, 58);
            TEXT = Color.rgb(241, 244, 249); MUTED = Color.rgb(164, 176, 194); ACCENT = Color.rgb(82, 142, 248); GREEN = Color.rgb(43, 190, 112); PURPLE = Color.rgb(180, 132, 240);
        }
    }

    private void toggleFavorite(String name) {
        Set<String> favorites = new HashSet<>(preferences.getStringSet("favorites", Collections.emptySet()));
        String key = name.toLowerCase(Locale.ROOT);
        if (!favorites.remove(key)) favorites.add(key);
        preferences.edit().putStringSet("favorites", favorites).apply();
        renderEntries();
    }

    private boolean isFavorite(String name) {
        return preferences.getStringSet("favorites", Collections.emptySet()).contains(name.toLowerCase(Locale.ROOT));
    }

    private String releaseState(CatalogEntry entry) {
        long installed = installedVersion(entry.packageName);
        if (installed < 0) return "Not installed";
        long remote = entry.versionNumber();
        String key = installedReleasePreferenceKey(entry.packageName);
        String rememberedRelease = preferences.getString(key, "");
        long rememberedCode = preferences.getLong(key + ":code", -1L);
        if (!rememberedRelease.isEmpty() && rememberedRelease.equals(entry.releaseName)
                && rememberedCode == installed) return "Installed";
        if (remote <= 0) return "Version unknown";
        if (installed == remote) {
            CatalogEntry bestMatch = bestCatalogMatchForInstalledVersion(entry.packageName, installed);
            return bestMatch != null && bestMatch.releaseName.equals(entry.releaseName)
                    ? "Installed" : "Not installed";
        }
        return installed < remote ? "Update available" : "Older release";
    }

    private CatalogEntry bestCatalogMatchForInstalledVersion(String packageName, long version) {
        CatalogEntry best = null;
        for (CatalogEntry candidate : entries) {
            if (!candidate.packageName.equalsIgnoreCase(packageName) || candidate.versionNumber() != version) continue;
            if (best == null || candidate.updatedAt.compareToIgnoreCase(best.updatedAt) > 0
                    || (candidate.updatedAt.equalsIgnoreCase(best.updatedAt)
                    && candidate.releaseName.compareToIgnoreCase(best.releaseName) < 0)) best = candidate;
        }
        return best;
    }

    private String installedReleasePreferenceKey(String packageName) {
        return "installed_release:" + (packageName == null ? "" : packageName.toLowerCase(Locale.ROOT));
    }

    private void rememberInstalledRelease(CatalogEntry entry) {
        if (entry == null || entry.packageName.isEmpty() || entry.releaseName.isEmpty()) return;
        String key = installedReleasePreferenceKey(entry.packageName);
        preferences.edit().putString(key, entry.releaseName)
                .putLong(key + ":code", entry.versionNumber()).apply();
    }

    private String groupState(GameGroup group) {
        boolean installed = false, update = false, installedNewer = false;
        Map<String, Long> latestByPackage = new HashMap<>();
        Map<String, String> packageNames = new HashMap<>();
        for (CatalogEntry entry : group.releases) {
            String key = entry.packageName.toLowerCase(Locale.ROOT);
            latestByPackage.put(key, Math.max(latestByPackage.getOrDefault(key, 0L), entry.versionNumber()));
            packageNames.put(key, entry.packageName);
        }
        for (Map.Entry<String, Long> item : latestByPackage.entrySet()) {
            long local = installedVersion(packageNames.get(item.getKey()));
            long remote = item.getValue();
            if (local < 0) continue;
            installed = true;
            if (remote > 0 && local < remote) update = true;
            else if (remote > 0 && local > remote) installedNewer = true;
        }
        if (update) return "Update available";
        if (installedNewer) return "Installed newer";
        if (installed) return "Installed";
        return "Not installed";
    }

    private boolean isInstalledState(String state) {
        return state.equals("Installed") || state.equals("Update available") || state.equals("Installed newer");
    }

    private long installedVersion(String packageName) {
        if (packageName == null || packageName.isEmpty()) return -1;
        String key = packageName.toLowerCase(Locale.ROOT);
        if (installedVersions.containsKey(key)) return installedVersions.get(key);
        long version = -1;
        try {
            PackageInfo info = getPackageManager().getPackageInfo(packageName, 0);
            version = Build.VERSION.SDK_INT >= 28 ? info.getLongVersionCode() : info.versionCode;
        } catch (PackageManager.NameNotFoundException | SecurityException ignored) { }
        installedVersions.put(key, version);
        return version;
    }

    private String actionLabel(CatalogEntry entry) {
        if (pendingRelease != null && pendingEntry == entry) return "Continue installation";
        String state = releaseState(entry);
        if (state.equals("Installed") || state.equals("Installed newer")) return "Launch";
        if (state.equals("Update available")) return "Update";
        if (state.equals("Older release")) return "Install older";
        return "Install";
    }

    /**
     * The one colour code for a game's state. The tile dot, the tile's round button, the
     * compact-row button, the version list and the game page all use it, so a colour
     * always means the same thing:
     * blue = not installed, green = installed, orange = update available,
     * cyan = installed copy is newer, grey = older release or unknown.
     */
    private int stateColor(String state) {
        if ("Installed".equals(state)) return GREEN;
        if ("Update available".equals(state)) return UPDATE_COLOR;
        if ("Installed newer".equals(state)) return CYAN;
        if ("Not installed".equals(state)) return ACCENT;
        return Color.rgb(96, 100, 112);
    }

    /** State colours are always flat, never a gradient, so they cannot be mistaken for each other. */
    private void paintState(View view, String state, int radiusDp) {
        view.setBackground(rounded(stateColor(state), radiusDp));
    }

    private String groupStateSafe(GameGroup group) { return groupState(group); }

    private CatalogEntry latestRelease(GameGroup group) {
        return Collections.max(group.releases, Comparator.comparingLong(CatalogEntry::versionNumber)
                .thenComparing(entry -> entry.updatedAt, String.CASE_INSENSITIVE_ORDER));
    }

    private String summaryLine(CatalogEntry entry) {
        StringBuilder line = new StringBuilder();
        if (!entry.versionCode.isEmpty()) line.append('v').append(entry.versionCode.replaceFirst("^[vV]", ""));
        if (!entry.updatedAt.isEmpty()) { if (line.length() > 0) line.append(" · "); line.append(entry.updatedAt); }
        if (entry.sizeInMb() >= 0) { if (line.length() > 0) line.append(" · "); line.append(formatSize(entry.sizeInMb())); }
        return line.length() == 0 ? entry.packageName : line.toString();
    }

    private String latestDate(GameGroup group) { return latestRelease(group).updatedAt; }
    private double groupSize(GameGroup group) { double max = -1; for (CatalogEntry e : group.releases) max = Math.max(max, e.sizeInMb()); return max; }
    private double groupPopularity(GameGroup group) { double max = 0; for (CatalogEntry e : group.releases) max = Math.max(max, e.popularityScore()); return max; }
    private int groupRank(GameGroup group) {
        int best = Integer.MAX_VALUE;
        for (CatalogEntry entry : group.releases) {
            int rank = popularityRanks.getOrDefault(entry.packageName.toLowerCase(Locale.ROOT), Integer.MAX_VALUE);
            best = Math.min(best, rank);
        }
        return best == Integer.MAX_VALUE ? 0 : best;
    }

    private String formatSize(double mb) {
        if (mb >= 1024) return String.format(Locale.ROOT, "%.2f GB", mb / 1024d);
        if (mb >= 1) return String.format(Locale.ROOT, "%.0f MB", mb);
        return String.format(Locale.ROOT, "%.0f KB", mb * 1024d);
    }

    private synchronized boolean acquireDownloadWakeLock() {
        if (!preferences.getBoolean("keep_downloads_awake", true)) return false;
        try {
            PowerManager manager = (PowerManager) getSystemService(POWER_SERVICE);
            if (manager == null) return false;
            if (downloadWakeLock == null || !downloadWakeLock.isHeld()) {
                downloadWakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AetherForge:download");
                downloadWakeLock.setReferenceCounted(false);
                downloadWakeLock.acquire(6L * 60L * 60L * 1000L);
            }
            downloadWakeLockLeases++;
            return true;
        } catch (RuntimeException ignored) { downloadWakeLock = null; return false; }
    }

    private synchronized void releaseDownloadWakeLockLease() {
        if (downloadWakeLockLeases > 0) downloadWakeLockLeases--;
        if (downloadWakeLockLeases == 0) releaseDownloadWakeLockNow();
    }

    private void releaseJobWakeLock(Job job) {
        if (job != null && job.installWakeLockLease) {
            job.installWakeLockLease = false;
            releaseDownloadWakeLockLease();
        }
    }

    private synchronized void forceReleaseDownloadWakeLock() {
        downloadWakeLockLeases = 0;
        releaseDownloadWakeLockNow();
    }

    private void releaseDownloadWakeLockNow() {
        try { if (downloadWakeLock != null && downloadWakeLock.isHeld()) downloadWakeLock.release(); }
        catch (RuntimeException ignored) { }
        downloadWakeLock = null;
    }

    /**
     * Every dialog in the app is built through this, so its title, message and buttons are
     * translated and it gets the current look and reading direction.
     */
    private final class Dlg extends AlertDialog.Builder {
        Dlg() { super(MainActivity.this); }
        @Override public AlertDialog.Builder setTitle(CharSequence title) { return super.setTitle(L.t(title)); }
        @Override public AlertDialog.Builder setMessage(CharSequence message) { return super.setMessage(L.t(message)); }
        @Override public AlertDialog.Builder setPositiveButton(CharSequence label, android.content.DialogInterface.OnClickListener listener) {
            return super.setPositiveButton(L.t(label), listener);
        }
        @Override public AlertDialog.Builder setNegativeButton(CharSequence label, android.content.DialogInterface.OnClickListener listener) {
            return super.setNegativeButton(L.t(label), listener);
        }
        @Override public AlertDialog.Builder setNeutralButton(CharSequence label, android.content.DialogInterface.OnClickListener listener) {
            return super.setNeutralButton(L.t(label), listener);
        }
        @Override public AlertDialog create() {
            AlertDialog dialog = super.create();
            dialog.setOnShowListener(shown -> styleDialog(dialog));
            return dialog;
        }
    }

    private void styleDialog(AlertDialog dialog) {
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.getDecorView().setLayoutDirection(L.isArabic()
                    ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
            if (!simpleUi) {
                GradientDrawable card = rounded(SURFACE, 24);
                card.setStroke(dp(1), STROKE);
                window.setBackgroundDrawable(new android.graphics.drawable.InsetDrawable(card, dp(16)));
            }
        }
        if (simpleUi) return;
        int[] buttons = {AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL};
        for (int which : buttons) {
            Button button = dialog.getButton(which);
            if (button == null) continue;
            button.setAllCaps(false);
            button.setTextSize(15);
            button.setTextColor(which == AlertDialog.BUTTON_POSITIVE ? ORANGE : CYAN);
        }
    }

    private GradientDrawable outlined(int color, int strokeColor, int radiusDp) {
        GradientDrawable shape = rounded(color, radiusDp);
        shape.setStroke(dp(1), strokeColor);
        return shape;
    }

    private GradientDrawable gradient(int radiusDp, int... colors) {
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, colors);
        shape.setCornerRadius(dp(radiusDp));
        return shape;
    }

    /** Button and chip fill. In the classic look it is a flat colour; in the new look the key colours become gradients. */
    private GradientDrawable fill(int color, int radiusDp) {
        if (simpleUi) return rounded(color, radiusDp);
        if (color == ORANGE) return gradient(radiusDp, ORANGE, PINK, PURPLE);
        if (color == ACCENT) return gradient(radiusDp, ACCENT, PURPLE);
        if (color == GREEN) return gradient(radiusDp, GREEN, Color.rgb(18, 150, 200));
        if (color == PURPLE) return gradient(radiusDp, Color.rgb(20, 160, 230), ACCENT);
        if (color == SURFACE || color == SURFACE_ALT) return outlined(color, STROKE, radiusDp);
        return rounded(color, radiusDp);
    }

    /** The resting outline of cards and tiles. */
    private void restStroke(GradientDrawable background) {
        if (simpleUi) background.setStroke(0, Color.TRANSPARENT);
        else background.setStroke(dp(1), STROKE);
    }

    private GradientDrawable glow(int color, float centerX, float centerY, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        shape.setColors(new int[]{color, Color.TRANSPARENT});
        shape.setGradientCenter(centerX, centerY);
        shape.setGradientRadius(dp(radiusDp));
        return shape;
    }

    /** Near-black backdrop with an ember glow low on one side and a blue-violet one high on the other. */
    private android.graphics.drawable.Drawable mainBackground() {
        GradientDrawable base = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.rgb(14, 11, 24), BACKGROUND});
        return new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                base,
                glow(Color.argb(70, 110, 80, 255), 0.92f, 0.0f, 640),
                glow(Color.argb(46, 47, 198, 255), 0.55f, 0.0f, 420),
                glow(Color.argb(60, 255, 122, 24), 0.05f, 1.0f, 560)});
    }

    private Bitmap logoBitmap() {
        if (logoBitmap == null) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 4;
            try { logoBitmap = BitmapFactory.decodeResource(getResources(), R.mipmap.ic_forge, options); }
            catch (RuntimeException ignored) { }
        }
        return logoBitmap;
    }

    private void tintProgress(ProgressBar bar) {
        if (simpleUi) return;
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(ORANGE));
        bar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(ORANGE));
    }

    private LinearLayout row(int gravity) {
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(gravity);
        line.setClipChildren(false);
        line.setClipToPadding(false);
        return line;
    }

    private Button button(String label, int color) {
        Button button = new Button(this);
        button.setText(L.t(label));
        button.setTextSize(14);
        button.setTextColor(simpleUi ? TEXT : Color.WHITE);
        button.setAllCaps(false);
        button.setMinHeight(dp(42));
        button.setBackground(fill(color, simpleUi ? 12 : 15));
        attachHoverScale(button);
        return button;
    }

    /**
     * Small buttons in compact rows are shorter than a stock Button's built-in padding and
     * minimum height allow, which pushed the star and the menu dots below the visible area.
     */
    private void compactGlyph(Button button) {
        button.setPadding(dp(4), 0, dp(4), 0);
        button.setMinHeight(0);
        button.setMinimumHeight(0);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setIncludeFontPadding(false);
        button.setGravity(Gravity.CENTER);
        button.setSingleLine(true);
    }

    private void attachHoverScale(View view) {
        view.setFocusable(true);
        view.setOnHoverListener((v, event) -> {
            if (event.getAction() == android.view.MotionEvent.ACTION_HOVER_ENTER) setHoverScale(v, true);
            else if (event.getAction() == android.view.MotionEvent.ACTION_HOVER_EXIT) setHoverScale(v, false);
            return false;
        });
        view.setOnFocusChangeListener((v, focused) -> setHoverScale(v, focused));
    }

    /**
     * The outline shown on whatever the pointer is over. It is drawn as the view's foreground,
     * above its picture, so it is visible on every tile whatever artwork fills it.
     */
    private android.graphics.drawable.Drawable hoverOutline() {
        GradientDrawable outline = new GradientDrawable();
        outline.setColor(Color.TRANSPARENT);
        outline.setCornerRadius(dp(16));
        outline.setStroke(dp(3), ORANGE);
        return outline;
    }

    private void attachSurfaceHighlight(View view, GradientDrawable background) {
        Runnable active = () -> {
            view.setForeground(hoverOutline());
            view.setElevation(dp(5));
        };
        Runnable inactive = () -> {
            view.setForeground(null);
            view.setElevation(0);
        };
        view.setFocusable(true);
        view.setOnHoverListener((v, event) -> {
            if (event.getAction() == android.view.MotionEvent.ACTION_HOVER_ENTER) active.run();
            else if (event.getAction() == android.view.MotionEvent.ACTION_HOVER_EXIT) inactive.run();
            return false;
        });
        view.setOnFocusChangeListener((v, focused) -> { if (focused) active.run(); else inactive.run(); });
    }

    private void attachTileHighlight(View tile, GradientDrawable background, TextView status,
                                     String icon, String expandedText) {
        Runnable active = () -> {
            tile.setForeground(hoverOutline());
            tile.setElevation(dp(5));
            status.setText(L.t(expandedText));
            setHoverScale(tile, true);
        };
        Runnable inactive = () -> {
            tile.setForeground(null);
            tile.setElevation(0);
            status.setText(icon);
            setHoverScale(tile, false);
        };
        tile.setFocusable(true);
        tile.setOnHoverListener((v, event) -> {
            if (event.getAction() == android.view.MotionEvent.ACTION_HOVER_ENTER) active.run();
            else if (event.getAction() == android.view.MotionEvent.ACTION_HOVER_EXIT) inactive.run();
            return false;
        });
        tile.setOnFocusChangeListener((v, focused) -> { if (focused) active.run(); else inactive.run(); });
        status.setFocusable(false);
        status.setClickable(false);
    }

    private void setHoverScale(View view, boolean enlarged) {
        Runnable animate = () -> view.animate().scaleX(enlarged ? 1.025f : 1f).scaleY(enlarged ? 1.025f : 1f)
                .translationZ(enlarged ? dp(8) : 0).setDuration(130).start();
        if (Looper.myLooper() == Looper.getMainLooper()) animate.run();
        else view.post(animate);
    }

    private LinearLayout.LayoutParams weightedButtonParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(48), 1f);
        p.leftMargin = dp(7);
        return p;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(L.t(value));
        view.setTextSize(size);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radiusDp));
        return shape;
    }

    private LinearLayout.LayoutParams params(int width, int height) { return new LinearLayout.LayoutParams(width, height); }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }

    private static final class GameGroup {
        final String name;
        final List<CatalogEntry> releases = new ArrayList<>();
        GameGroup(String name) { this.name = name; }
    }

    private static final class ImportedConfig {
        String baseUri;
        String archivePassword;
        String apiKey;
    }

    private static final class Job {
        // For the time-left estimate: which step the item is on, when it began, and how long the download took.
        String etaPhase = "";
        long etaPhaseStart;
        int etaPhaseStartProgress;
        long etaDownloadMillis;
        String id = UUID.randomUUID().toString();
        final CatalogEntry entry;
        String stage = "Queued";
        int progress;
        boolean indeterminate = true;
        boolean finished;
        boolean failed;
        boolean cancelRequested;
        boolean pauseRequested;
        boolean paused;
        /** True from handing the job to the transfer service until the service reports an outcome. */
        boolean transferring;
        /** Counts hand-overs to the transfer service; saved with the row so stale saves can be told apart. */
        int epoch;
        boolean downloadReady;
        boolean individuallyInstallRequested;
        boolean awaitingConfirmation;
        boolean awaitingObbPermission;
        boolean awaitingInstallPermission;
        boolean manualApk;
        boolean installWakeLockLease;
        volatile long lastProgressUiAt;
        int sessionId = -1;
        volatile ForgeServerClient.CancellationToken cancellation = new ForgeServerClient.CancellationToken();
        ForgeServerClient.ReleaseFiles releaseFiles;
        Job(CatalogEntry entry) { this.entry = entry; }
    }
}
