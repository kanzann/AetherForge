package com.aetherforge.app;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;
import android.os.Environment;
import android.widget.Toast;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.regex.Pattern;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

public final class PackageInstallReceiver extends BroadcastReceiver {
    private static final String RECOVERABLE_QUEUE_PREF = "recoverable_install_queue";
    private static final ConcurrentHashMap<String, AtomicBoolean> CANCELLED_OBB_COPIES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, Boolean> KEEP_STAGING_ON_CANCEL = new ConcurrentHashMap<>();

    static void cancelObbCopy(String jobId, boolean keepStaging) {
        KEEP_STAGING_ON_CANCEL.put(jobId, keepStaging);
        AtomicBoolean cancelled = CANCELLED_OBB_COPIES.get(jobId);
        if (cancelled != null) cancelled.set(true);
    }
    static final String EXTRA_PACKAGE_NAME = "package_name";
    static final String EXTRA_RELEASE_DIRECTORY = "release_directory";
    static final String EXTRA_OBB_PATHS = "obb_paths";
    static final String EXTRA_DATA_DIRS = "data_dirs";
    static final String EXTRA_JOB_ID = "job_id";
    static final String ACTION_PROGRESS = ".INSTALL_PROGRESS";
    static final String EXTRA_STAGE = "stage";
    private static final Pattern PACKAGE_NAME = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");

    @Override
    public void onReceive(Context context, Intent intent) {
        if (!context.getPackageName().concat(".INSTALL_STATUS").equals(intent.getAction())) return;
        L.init(context);
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        String jobId = intent.getStringExtra(EXTRA_JOB_ID);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            updatePersistedQueue(context, jobId, true);
            sendProgress(context, jobId, AdbClient.broken(context)
                    ? "Waiting for you to confirm the install (advanced mode needs fixing)."
                    : "Waiting for Android install confirmation…");
            Intent confirmation;
            if (Build.VERSION.SDK_INT >= 33) {
                confirmation = intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
            } else {
                confirmation = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            }
            if (confirmation != null) {
                confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(confirmation);
            }
            return;
        }
        Extras.event(context, status == PackageInstaller.STATUS_SUCCESS ? "installs_ok" : "installs_failed");

        ArrayList<String> obbPaths = intent.getStringArrayListExtra(EXTRA_OBB_PATHS);
        if (obbPaths == null) obbPaths = new ArrayList<>();
        ArrayList<String> dataDirs = intent.getStringArrayListExtra(EXTRA_DATA_DIRS);
        if (dataDirs == null) dataDirs = new ArrayList<>();
        final ArrayList<String> obbList = obbPaths, dataList = dataDirs;
        String releaseDirectory = intent.getStringExtra(EXTRA_RELEASE_DIRECTORY);
        if (status == PackageInstaller.STATUS_SUCCESS && (!obbList.isEmpty() || !dataList.isEmpty())) {
            sendProgress(context, jobId, "Copying expansion files…");
            if (!Environment.isExternalStorageManager()) {
                cleanup(context, releaseDirectory);
                updatePersistedQueue(context, jobId, false);
                sendProgress(context, jobId, "Install finished; OBB access needs attention.");
                warn(context, "Game data was not copied",
                        "The game was installed, but its data could not be put in place because Aether Forge is not allowed All files access. The game will not work without it. Allow it in Settings, Permissions, then download the game again.");
                return;
            }
            PendingResult pending = goAsync();
            AtomicBoolean cancelled = new AtomicBoolean(false);
            if (jobId != null) CANCELLED_OBB_COPIES.put(jobId, cancelled);
            new Thread(() -> {
                String message = "Install completed.";
                android.os.PowerManager.WakeLock wakeLock = null;
                try {
                    android.os.PowerManager power = (android.os.PowerManager) context.getSystemService(Context.POWER_SERVICE);
                    if (power != null) {
                        wakeLock = power.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "AetherForge:obb-copy");
                        wakeLock.acquire(15L * 60L * 1000L);
                    }
                    WorkKeepAliveService.begin(context);
                    try {
                        copyObbs(context, intent.getStringExtra(EXTRA_PACKAGE_NAME), releaseDirectory, obbList, cancelled);
                        copyDataDirs(releaseDirectory, dataList, cancelled);
                    } finally {
                        WorkKeepAliveService.end(context);
                    }
                    message = cancelled.get() ? "APK installed; expansion copy cancelled." : "Install and expansion files completed.";
                } catch (Exception ex) {
                    message = cancelled.get() ? "APK installed; expansion copy cancelled." : "APK installed, but expansion data could not be copied. Try the release again.";
                    if (!cancelled.get()) {
                        Diag.log(context, "Game data copy failed (" + Diag.describe(ex) + ").");
                        boolean noRoom = ex.getMessage() != null && ex.getMessage().startsWith("Not enough free space");
                        new android.os.Handler(context.getMainLooper()).post(() -> warn(context, "Game data was not copied", noRoom
                                ? "The game was installed, but the headset ran out of space for its data, so it will not work yet. Free up space, then download the game again."
                                : "The game was installed, but its data could not be copied, so it will not work yet. Check there is enough free space, then download the game again."));
                    }
                } finally {
                    if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
                    if (jobId != null) CANCELLED_OBB_COPIES.remove(jobId);
                    boolean cancelledByUser = cancelled.get();
                    boolean keep = jobId != null && Boolean.TRUE.equals(KEEP_STAGING_ON_CANCEL.remove(jobId));
                    if (!cancelledByUser || !keep) cleanup(context, releaseDirectory);
                    updatePersistedQueue(context, jobId, false);
                }
                final String resultMessage = message;
                sendProgress(context, jobId, resultMessage.startsWith("Install and")
                        ? "Installation complete."
                        : resultMessage.contains("cancelled") ? "Installation cancelled or failed."
                        : "Installation finished with an expansion-file issue.");
                if (!resultMessage.startsWith("Install and") || showCompletionMessages(context)) {
                    new android.os.Handler(context.getMainLooper()).post(() ->
                            L.toast(context, resultMessage, Toast.LENGTH_LONG));
                }
                pending.finish();
            }, "AetherForgeObbCopy").start();
            return;
        }
        String message = status == PackageInstaller.STATUS_SUCCESS
                ? "Install completed."
                : "Install did not complete. Check the headset prompt and try again.";
        sendProgress(context, jobId, status == PackageInstaller.STATUS_SUCCESS
                ? "Installation complete."
                : "Installation cancelled or failed.");
        cleanup(context, releaseDirectory);
        updatePersistedQueue(context, jobId, false);
        if (status != PackageInstaller.STATUS_SUCCESS || showCompletionMessages(context))
            L.toast(context, message, Toast.LENGTH_LONG);
        if (context instanceof Activity) ((Activity) context).setResult(Activity.RESULT_OK);
    }

    /**
     * Copies a release's game data (loose .obb files and whole data folders) into Android/obb.
     * Used before the install, so the data is in place before the game can be started. It
     * needs All files access (and the install permission), not advanced mode.
     */
    static void copyGameData(Context context, String packageName, ForgeServerClient.ReleaseFiles release, String jobId) throws IOException {
        ArrayList<String> obbs = new ArrayList<>(), dirs = new ArrayList<>();
        for (File f : release.obbs) obbs.add(f.getCanonicalPath());
        for (File d : release.dataDirs) dirs.add(d.getCanonicalPath());
        String releaseDirectory = release.stagingDirectory.getCanonicalPath();
        AtomicBoolean cancelled = new AtomicBoolean(false);
        if (jobId != null) CANCELLED_OBB_COPIES.put(jobId, cancelled);
        WorkKeepAliveService.begin(context);
        try {
            copyObbs(context, packageName, releaseDirectory, obbs, cancelled);
            copyDataDirs(releaseDirectory, dirs, cancelled);
            if (cancelled.get()) throw new IOException("Expansion copy cancelled.");
        } finally {
            WorkKeepAliveService.end(context);
            if (jobId != null) CANCELLED_OBB_COPIES.remove(jobId);
        }
    }

    private static void copyObbs(Context context, String packageName, String releaseDirectory,
                                 ArrayList<String> paths, AtomicBoolean cancelled) throws IOException {
        if (packageName == null || !PACKAGE_NAME.matcher(packageName).matches()) throw new IOException("Invalid package name");
        File release = new File(releaseDirectory).getCanonicalFile();
        File content = new File(release, "content").getCanonicalFile();
        String contentPrefix = content.getPath() + File.separator;
        File obbRoot = new File(Environment.getExternalStorageDirectory(), "Android/obb").getCanonicalFile();
        for (String path : paths) {
            if (cancelled.get()) throw new IOException("Expansion copy cancelled.");
            File source = new File(path).getCanonicalFile();
            String name = source.getName();
            if (!source.exists()) continue; // already moved into place by an earlier attempt
            if (!source.getPath().startsWith(contentPrefix) || !source.isFile() || !safeObbName(name)) {
                throw new IOException("Invalid OBB source");
            }
            File destination = new File(obbRoot, obbTargetPackage(source, packageName)).getCanonicalFile();
            if (!destination.getPath().startsWith(obbRoot.getPath() + File.separator)) throw new IOException("Invalid destination");
            if (!destination.isDirectory() && !destination.mkdirs()) throw new IOException("Cannot create package OBB directory");
            File target = new File(destination, name).getCanonicalFile();
            if (!target.getParentFile().equals(destination)) throw new IOException("Invalid OBB target");
            ensureRoom(destination, source.length());
            File temporary = File.createTempFile(".quest-library-obb-", ".part", destination);
            try {
                try (FileInputStream input = new FileInputStream(source);
                     FileOutputStream output = new FileOutputStream(temporary)) {
                    byte[] buffer = new byte[64 * 1024];
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        if (cancelled.get()) throw new IOException("Expansion copy cancelled.");
                        output.write(buffer, 0, count);
                    }
                    output.getFD().sync();
                }
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                // Moved, not copied: the private copy goes as soon as this one is in place, so a
                // big game never needs room for two full copies of its data.
                source.delete();
            } finally {
                if (temporary.exists()) temporary.delete();
            }
        }
    }

    /**
     * Copies each game-data folder whole into Android/obb/<folder name>: every file and
     * subfolder, whatever kind of file it is. Each file is written to a temporary name first
     * and then moved into place, and nothing can be written outside that game's folder.
     */
    private static void copyDataDirs(String releaseDirectory, ArrayList<String> dirs, AtomicBoolean cancelled) throws IOException {
        if (dirs.isEmpty()) return;
        File content = new File(new File(releaseDirectory).getCanonicalFile(), "content").getCanonicalFile();
        String contentPrefix = content.getPath() + File.separator;
        File obbRoot = new File(Environment.getExternalStorageDirectory(), "Android/obb").getCanonicalFile();
        for (String path : dirs) {
            File source = new File(path).getCanonicalFile();
            if (!source.getPath().startsWith(contentPrefix) || !source.isDirectory()
                    || !PACKAGE_NAME.matcher(source.getName()).matches()) throw new IOException("Invalid data folder");
            File destination = new File(obbRoot, source.getName()).getCanonicalFile();
            if (!destination.getPath().startsWith(obbRoot.getPath() + File.separator)) throw new IOException("Invalid destination");
            if (!destination.isDirectory() && !destination.mkdirs()) throw new IOException("Cannot create package OBB directory");
            copyTree(source, source, destination, cancelled, 0);
        }
    }

    private static void copyTree(File root, File directory, File destination, AtomicBoolean cancelled, int depth) throws IOException {
        if (depth > 30) throw new IOException("Data folder is nested too deeply.");
        File[] children = directory.listFiles();
        if (children == null) throw new IOException("Cannot read data folder");
        String rootPrefix = root.getPath() + File.separator;
        String destinationPrefix = destination.getPath() + File.separator;
        for (File child : children) {
            if (cancelled.get()) throw new IOException("Expansion copy cancelled.");
            File source = child.getCanonicalFile();
            if (!source.getPath().startsWith(rootPrefix)) continue; // a link pointing elsewhere
            File target = new File(destination, source.getPath().substring(rootPrefix.length())).getCanonicalFile();
            if (!target.getPath().startsWith(destinationPrefix)) throw new IOException("Invalid data target");
            if (source.isDirectory()) {
                if (!target.isDirectory() && !target.mkdirs()) throw new IOException("Cannot create data folder");
                copyTree(root, source, destination, cancelled, depth + 1);
                continue;
            }
            if (!source.isFile()) continue;
            File parent = target.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) throw new IOException("Cannot create data folder");
            ensureRoom(parent, source.length());
            File temporary = File.createTempFile(".quest-library-data-", ".part", parent);
            try {
                try (FileInputStream input = new FileInputStream(source);
                     FileOutputStream output = new FileOutputStream(temporary)) {
                    byte[] buffer = new byte[256 * 1024];
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        if (cancelled.get()) throw new IOException("Expansion copy cancelled.");
                        output.write(buffer, 0, count);
                    }
                    output.getFD().sync();
                }
                Files.move(temporary.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING);
                // Moved, not copied: the private copy goes as soon as this one is in place, so a
                // big game never needs room for two full copies of its data.
                source.delete();
            } finally {
                if (temporary.exists()) temporary.delete();
            }
        }
    }

    /** Stops with a clear message, before writing anything, when the headset has no room for the next file. */
    private static void ensureRoom(File directory, long bytes) throws IOException {
        long free = directory.getUsableSpace();
        long margin = 200L * 1024L * 1024L;
        if (free > 0 && bytes + margin > free) {
            long shortBy = bytes + margin - free;
            throw new IOException("Not enough free space on the headset for the game data. Free up about "
                    + Math.max(1, (shortBy + 999_999_999L) / 1_000_000_000L) + " GB and download it again.");
        }
    }

    /** A window that stays until it is read (a toast is too easy to miss for this). */
    private static void warn(Context context, String title, String message) {
        new android.os.Handler(context.getMainLooper()).post(() -> {
            Activity shown = MainActivity.current();
            if (shown != null && !shown.isFinishing() && !shown.isDestroyed()) {
                try {
                    new android.app.AlertDialog.Builder(shown).setTitle(L.t(title)).setMessage(L.t(message))
                            .setPositiveButton(L.t("OK"), null).show();
                    return;
                } catch (RuntimeException ignored) { }
            }
            L.toast(context, L.t(title) + ": " + L.t(message), Toast.LENGTH_LONG);
        });
    }

    /** A plain file name ending in .obb: no folders, nothing that could point elsewhere. */
    static boolean safeObbName(String name) {
        return name != null && name.length() <= 200 && !name.startsWith(".")
                && name.matches("(?i)[A-Za-z0-9._ ()+-]+\\.obb");
    }

    /**
     * Which app's expansion folder a file belongs in. Releases follow the convention of
     * "main.<n>.<package>.obb" inside a folder named after the package, but not always. The
     * name inside the file wins, then the folder it came in, then the app being installed.
     */
    static String obbTargetPackage(File source, String installedPackage) {
        java.util.regex.Matcher named = Pattern.compile("(?i)^(?:main|patch)\\.[0-9]+\\.(.+)\\.obb$").matcher(source.getName());
        if (named.find() && PACKAGE_NAME.matcher(named.group(1)).matches()) return named.group(1);
        File parent = source.getParentFile();
        if (parent != null && PACKAGE_NAME.matcher(parent.getName()).matches()) return parent.getName();
        return installedPackage;
    }

    private static void cleanup(Context context, String releaseDirectory) {
        if (releaseDirectory != null) {
            ForgeServerClient.cleanupRelease(new File(context.getFilesDir(), "downloads"), new File(releaseDirectory));
        }
    }

    private static void sendProgress(Context context, String jobId, String stage) {
        Intent update = new Intent(context.getPackageName() + ACTION_PROGRESS)
                .setPackage(context.getPackageName())
                .putExtra(EXTRA_JOB_ID, jobId)
                .putExtra(EXTRA_STAGE, stage);
        context.sendBroadcast(update);
    }

    private static boolean showCompletionMessages(Context context) {
        return context.getSharedPreferences("aetherforge_settings", Context.MODE_PRIVATE)
                .getBoolean("show_completion_messages", true);
    }

    private static void updatePersistedQueue(Context context, String jobId, boolean installCommitted) {
        if (jobId == null || jobId.isEmpty()) return;
        // Shared with the Activity and the transfer service; see QueueStore.
        synchronized (QueueStore.LOCK) {
        android.content.SharedPreferences prefs = context.getSharedPreferences("aetherforge_settings", Context.MODE_PRIVATE);
        String raw = prefs.getString(RECOVERABLE_QUEUE_PREF, "");
        if (raw.isEmpty()) return;
        try {
            org.json.JSONObject saved = new org.json.JSONObject(raw);
            org.json.JSONArray oldJobs = saved.optJSONArray("jobs");
            org.json.JSONArray newJobs = new org.json.JSONArray();
            if (oldJobs != null) for (int i = 0; i < oldJobs.length(); i++) {
                org.json.JSONObject item = oldJobs.optJSONObject(i);
                if (item == null) continue;
                if (jobId.equals(item.optString("id"))) {
                    if (installCommitted) {
                        item.put("state", "install_committed");
                        newJobs.put(item);
                    }
                } else newJobs.put(item);
            }
            if (newJobs.length() == 0) prefs.edit().remove(RECOVERABLE_QUEUE_PREF).apply();
            else { saved.put("jobs", newJobs); prefs.edit().putString(RECOVERABLE_QUEUE_PREF, saved.toString()).apply(); }
        } catch (Exception ignored) { }
        }
    }
}
