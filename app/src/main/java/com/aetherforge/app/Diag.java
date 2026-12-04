package com.aetherforge.app;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Small private on-headset diagnostics log. It records only generic events (service
 * lifecycle, lock state, retry counts, exception class names, process exit reasons).
 * Never pass release names, URLs, hosts or credentials to it.
 */
final class Diag {
    private static final String TAG = "AetherForge";
    private static final Object LOCK = new Object();
    private static final long MAX_BYTES = 256L * 1024L;
    private static volatile boolean processStartRecorded;

    private Diag() { }

    static void log(Context context, String message) {
        Log.i(TAG, message);
        if (context == null) return;
        synchronized (LOCK) {
            try {
                File file = new File(context.getFilesDir(), "diagnostics.log");
                if (file.length() > MAX_BYTES) {
                    File old = new File(context.getFilesDir(), "diagnostics.old.log");
                    old.delete();
                    file.renameTo(old);
                }
                String stamp = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT).format(new Date());
                try (FileWriter writer = new FileWriter(file, true)) {
                    writer.write(stamp + "  " + message + "\n");
                }
                File copy = mirrorFile(context);
                if (copy != null) {
                    if (copy.length() > MAX_BYTES) copy.delete();
                    try (FileWriter writer = new FileWriter(copy, true)) {
                        writer.write(stamp + "  " + message + "\n");
                    }
                }
            } catch (IOException | RuntimeException ignored) { }
        }
    }

    /**
     * A copy of the log in the app's own folder under Android/data, which a PC can read over
     * USB ("adb pull") even in the public build. It holds the same generic lines, no names.
     */
    private static File mirrorFile(Context context) {
        try {
            if (android.os.Build.VERSION.SDK_INT < 30 || !android.os.Environment.isExternalStorageManager()) return null;
            File dir = new File(android.os.Environment.getExternalStorageDirectory(), "AetherForge/Logs");
            if (!dir.isDirectory() && !dir.mkdirs()) return null;
            return new File(dir, "diagnostics.log");
        } catch (RuntimeException ex) {
            return null;
        }
    }

    /** Copies the whole private log to the readable copy (once per start, so older lines are there too). */
    private static void refreshMirror(Context context) {
        synchronized (LOCK) {
            try {
                File copy = mirrorFile(context);
                if (copy == null) return;
                try (java.io.FileOutputStream out = new java.io.FileOutputStream(copy, false)) {
                    for (String name : new String[]{"diagnostics.old.log", "diagnostics.log"}) {
                        File part = new File(context.getFilesDir(), name);
                        if (part.isFile()) java.nio.file.Files.copy(part.toPath(), out);
                    }
                }
            } catch (IOException | RuntimeException ignored) { }
        }
    }

    /** Describes an error without its message when the message could carry a path, host or URL. */
    static String describe(Throwable error) {
        if (error == null) return "unknown";
        String name = error.getClass().getSimpleName();
        String message = error.getMessage();
        if (message == null || message.isEmpty() || message.length() > 160
                || message.contains("/") || message.contains("\\") || message.contains("://")
                || message.toLowerCase(Locale.ROOT).contains("host")) return name;
        return name + ": " + message;
    }

    static String tail(Context context, int maxBytes) {
        synchronized (LOCK) {
            File file = new File(context.getFilesDir(), "diagnostics.log");
            if (!file.isFile() || file.length() == 0) return "No diagnostics recorded yet.";
            try (RandomAccessFile reader = new RandomAccessFile(file, "r")) {
                long length = reader.length();
                long start = Math.max(0, length - maxBytes);
                byte[] bytes = new byte[(int) (length - start)];
                reader.seek(start);
                reader.readFully(bytes);
                String text = new String(bytes, StandardCharsets.UTF_8);
                if (start > 0) {
                    int newline = text.indexOf('\n');
                    if (newline >= 0) text = text.substring(newline + 1);
                }
                return text;
            } catch (IOException | RuntimeException ex) {
                return "Diagnostics could not be read.";
            }
        }
    }

    /** Once per process: note that the process started and why the previous one ended. */
    static void recordProcessStart(Context context) {
        if (processStartRecorded || context == null) return;
        processStartRecorded = true;
        Context app = context.getApplicationContext();
        refreshMirror(app);
        log(app, "Process started (pid " + android.os.Process.myPid() + ").");
        try {
            ActivityManager manager = (ActivityManager) app.getSystemService(Context.ACTIVITY_SERVICE);
            if (manager == null) return;
            List<ApplicationExitInfo> exits = manager.getHistoricalProcessExitReasons(null, 0, 3);
            SharedPreferences preferences = app.getSharedPreferences(QueueStore.PREFS, Context.MODE_PRIVATE);
            long lastSeen = preferences.getLong("diag_last_exit_timestamp", 0L);
            long newest = lastSeen;
            for (int i = exits.size() - 1; i >= 0; i--) {
                ApplicationExitInfo exit = exits.get(i);
                if (exit.getTimestamp() <= lastSeen) continue;
                newest = Math.max(newest, exit.getTimestamp());
                String when = new SimpleDateFormat("MM-dd HH:mm:ss", Locale.ROOT).format(new Date(exit.getTimestamp()));
                log(app, "Previous process ended at " + when + ": " + reasonName(exit.getReason())
                        + " (importance " + exit.getImportance() + ", status " + exit.getStatus() + ").");
            }
            if (newest != lastSeen) preferences.edit().putLong("diag_last_exit_timestamp", newest).apply();
        } catch (RuntimeException ignored) { }
    }

    private static String reasonName(int reason) {
        switch (reason) {
            case ApplicationExitInfo.REASON_EXIT_SELF: return "exited by itself";
            case ApplicationExitInfo.REASON_SIGNALED: return "killed by a signal";
            case ApplicationExitInfo.REASON_LOW_MEMORY: return "killed for low memory";
            case ApplicationExitInfo.REASON_CRASH: return "Java crash";
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return "native crash";
            case ApplicationExitInfo.REASON_ANR: return "not responding (ANR)";
            case ApplicationExitInfo.REASON_INITIALIZATION_FAILURE: return "initialization failure";
            case ApplicationExitInfo.REASON_PERMISSION_CHANGE: return "permission change";
            case ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE: return "excessive resource usage";
            case ApplicationExitInfo.REASON_USER_REQUESTED: return "closed by the user or system UI";
            case ApplicationExitInfo.REASON_USER_STOPPED: return "force-stopped";
            case ApplicationExitInfo.REASON_DEPENDENCY_DIED: return "a dependency died";
            case ApplicationExitInfo.REASON_OTHER: return "killed by the system (other)";
            case ApplicationExitInfo.REASON_FREEZER: return "killed by the app freezer";
            default: return "reason code " + reason;
        }
    }
}
