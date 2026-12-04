package com.aetherforge.app;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.os.Build;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

final class PackageInstallerClient {
    private PackageInstallerClient() { }

    /**
     * Installs through advanced mode (ADB), which needs no confirmation window. Returns true
     * when the install succeeded that way; false when advanced mode is not available or the
     * attempt did not work, in which case the caller uses the normal installer. Blocking.
     *
     * The APKs sit in this app's private folder, which ADB cannot read, so the app streams
     * them to the package manager over its own ADB connection, the way "adb install" does.
     * ("run-as" was used before, but it only works in debug builds.)
     */
    static boolean installSilently(Context context, ForgeServerClient.ReleaseFiles release,
                                   String packageName, String jobId, ForgeServerClient.CancellationToken cancellation) {
        try {
            android.content.SharedPreferences prefs = context.getSharedPreferences(QueueStore.PREFS, Context.MODE_PRIVATE);
            if (!prefs.getBoolean("silent_install", true)) { Diag.log(context, "Silent install off in the queue; normal install."); return false; }
            if (!prefs.getBoolean("advanced_connected_once", false)) { Diag.log(context, "Silent install: advanced mode never set up; normal install."); return false; }
            if (AdbClient.broken(context)) { Diag.log(context, "Silent install: advanced mode needs fixing; normal install."); return false; }
            List<File> apks = release.apks;
            if (apks == null || apks.isEmpty() || packageName == null
                    || !packageName.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")) { Diag.log(context, "Silent install: release not suitable; normal install."); return false; }
            long total = 0;
            for (File apk : apks) {
                if (!apk.isFile() || apk.length() <= 0 || !apk.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) {
                    Diag.log(context, "Silent install: an APK could not be used; normal install."); return false;
                }
                total += apk.length();
            }
            // Never make the headset show a window for this: reconnect only where no window appears.
            if (!AdbClient.available(context)) { Diag.log(context, "Silent install: advanced mode not reachable; normal install."); return false; }
            Intent callback = statusCallback(context, release, packageName, jobId);
            cancellation.check();
            int timeout = (int) Math.min(3600, 120 + total / (2L * 1024L * 1024L));
            String output;
            if (apks.size() == 1) {
                output = AdbClient.execWithInput(context, "cmd package install -r -S " + apks.get(0).length(), apks.get(0), timeout);
            } else {
                String created = AdbClient.shell(context, "pm install-create -r -S " + total + " 2>&1", 60, 5);
                java.util.regex.Matcher id = java.util.regex.Pattern.compile("\\[(\\d+)\\]").matcher(created);
                if (!id.find()) { Diag.log(context, "Silent install: no session was created."); Extras.event(context, "silent_fallbacks"); return false; }
                String session = id.group(1);
                for (int i = 0; i < apks.size(); i++) {
                    cancellation.check();
                    String name = i == 0 ? "base.apk" : "split_" + i + ".apk";
                    String written = AdbClient.execWithInput(context, "cmd package install-write -S "
                            + apks.get(i).length() + " " + session + " " + name + " -", apks.get(i), timeout);
                    if (!written.contains("Success")) {
                        AdbClient.shell(context, "pm install-abandon " + session + " 2>&1", 30, 5);
                        Diag.log(context, "Silent install: a part could not be written."); Extras.event(context, "silent_fallbacks");
                        return false;
                    }
                }
                cancellation.check();
                output = AdbClient.shell(context, "pm install-commit " + session + " 2>&1", timeout, 5);
            }
            if (!output.contains("Success")) {
                java.util.regex.Matcher reason = java.util.regex.Pattern.compile("INSTALL_[A-Z_]+").matcher(output);
                String said = output.replaceAll("/[^\\s'\"]*", "<path>")
                        .replaceAll("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+){2,}", "<app>").replaceAll("\\s+", " ").trim();
                if (said.length() > 120) said = said.substring(0, 120);
                Diag.log(context, "Silent install did not succeed" + (reason.find() ? " (" + reason.group() + ")" : " (it said: " + (said.isEmpty() ? "nothing" : said) + ")") + "; using the normal installer.");
                Extras.event(context, "silent_fallbacks");
                return false;
            }
            Diag.log(context, "Installed without a confirmation window.");
            // Hand over to the same code that finishes a normal install (expansion files, clean-up, messages).
            callback.putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS);
            context.sendBroadcast(callback);
            return true;
        } catch (IOException | RuntimeException ex) {
            // The reason, with any app name or file path taken out.
            String why = ex.getMessage() == null ? "" : ex.getMessage()
                    .replaceAll("/[^\\s'\"]*", "<path>")
                    .replaceAll("[A-Za-z0-9_]+(\\.[A-Za-z0-9_]+){2,}", "<app>");
            if (why.length() > 160) why = why.substring(0, 160);
            Diag.log(context, "Silent install not used (" + ex.getClass().getSimpleName() + (why.isEmpty() ? "" : ": " + why) + ").");
            Extras.event(context, "silent_fallbacks");
            return false;
        }
    }

    /** The message the installer sends back when it finishes, carrying what the finishing code needs. */
    private static Intent statusCallback(Context context, ForgeServerClient.ReleaseFiles release,
                                         String packageName, String jobId) throws IOException {
        Intent callback = new Intent(context, PackageInstallReceiver.class)
                .setAction(context.getPackageName() + ".INSTALL_STATUS")
                .putExtra(PackageInstallReceiver.EXTRA_PACKAGE_NAME, packageName)
                .putExtra(PackageInstallReceiver.EXTRA_JOB_ID, jobId)
                .putExtra(PackageInstallReceiver.EXTRA_RELEASE_DIRECTORY,
                        release.stagingDirectory.getCanonicalPath());
        ArrayList<String> obbPaths = new ArrayList<>();
        for (File obb : release.obbs) {
            String canonical = obb.getCanonicalPath();
            String contentRoot = new File(release.stagingDirectory, "content").getCanonicalPath()
                    + File.separator;
            // The safety rule is that the file sits inside this release's own folder. Its exact
            // name is not policed: like the desktop program, any expansion file the release
            // ships is copied, whatever the uploader called it.
            if (!canonical.startsWith(contentRoot) || !obb.isFile() || !PackageInstallReceiver.safeObbName(obb.getName())) {
                throw new IOException("The release contains an invalid OBB path.");
            }
            obbPaths.add(canonical);
        }
        callback.putStringArrayListExtra(PackageInstallReceiver.EXTRA_OBB_PATHS, obbPaths);
        ArrayList<String> dataDirs = new ArrayList<>();
        String contentRoot = new File(release.stagingDirectory, "content").getCanonicalPath() + File.separator;
        for (File dir : release.dataDirs) {
            String canonical = dir.getCanonicalPath();
            if (!canonical.startsWith(contentRoot) || !dir.isDirectory()) throw new IOException("The release contains an invalid data folder.");
            dataDirs.add(canonical);
        }
        callback.putStringArrayListExtra(PackageInstallReceiver.EXTRA_DATA_DIRS, dataDirs);
        return callback;
    }

    static int install(Context context, ForgeServerClient.ReleaseFiles release,
                        String packageName, String jobId, ForgeServerClient.CancellationToken cancellation) throws IOException {
        List<File> apks = release.apks;
        if (apks == null || apks.isEmpty()) throw new IOException("The downloaded release contains no APK files.");
        if (packageName == null || !packageName.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")) {
            throw new IOException("The release package name is missing or invalid.");
        }
        for (File apk : apks) {
            if (apk == null || !apk.isFile() || !apk.getName().toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) {
                throw new IOException("The downloaded APK set is missing or invalid.");
            }
        }
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        long totalSize = 0;
        for (File apk : apks) totalSize += apk.length();
        params.setSize(totalSize);
        int sessionId = installer.createSession(params);
        boolean committed = false;
        try (PackageInstaller.Session session = installer.openSession(sessionId)) {
            byte[] buffer = new byte[64 * 1024];
            for (int index = 0; index < apks.size(); index++) {
                cancellation.check();
                File apk = apks.get(index);
                String sessionName = index == 0 ? "base.apk" : "split_" + index + ".apk";
                try (FileInputStream input = new FileInputStream(apk);
                     OutputStream output = session.openWrite(sessionName, 0, apk.length())) {
                    int count;
                    while ((count = input.read(buffer)) != -1) { cancellation.check(); output.write(buffer, 0, count); }
                    session.fsync(output);
                }
            }
            Intent callback = statusCallback(context, release, packageName, jobId);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent pending = PendingIntent.getBroadcast(context, sessionId, callback, flags);
            cancellation.check();
            session.commit(pending.getIntentSender());
            committed = true;
        } finally {
            if (!committed) installer.abandonSession(sessionId);
        }
        return sessionId;
    }
}
