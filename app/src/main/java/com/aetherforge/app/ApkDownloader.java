package com.aetherforge.app;

import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;

final class ApkDownloader {
    private static final long MAX_APK_BYTES = 4L * 1024L * 1024L * 1024L;

    interface ProgressListener {
        void onProgress(long downloaded, long total);
    }

    private ApkDownloader() { }

    static File download(CatalogEntry entry, String catalogUrl, String apiKey,
                         File downloadsDirectory, ProgressListener progress) throws IOException {
        URL catalog = new URL(catalogUrl);
        URI release;
        try {
            URI candidate = URI.create(entry.releasePath.trim());
            release = candidate.isAbsolute() ? candidate : catalog.toURI().resolve(candidate);
        } catch (Exception ex) {
            throw new IOException("The catalog entry does not contain a valid APK URL.");
        }

        if (!"https".equalsIgnoreCase(release.getScheme())
                || release.getHost() == null
                || !release.getHost().equalsIgnoreCase(catalog.getHost())
                || release.getUserInfo() != null) {
            throw new IOException("APK links must use HTTPS on the same server as the catalog.");
        }
        String path = release.getPath();
        if (path == null || !path.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) {
            throw new IOException("This entry is an archive or folder; direct APK download is not supported yet.");
        }
        String fileName = Uri.parse(release.toString()).getLastPathSegment();
        if (!isSafeFileName(fileName) || !fileName.toLowerCase(java.util.Locale.ROOT).endsWith(".apk")) {
            throw new IOException("The server supplied an unsafe APK file name.");
        }

        if (!downloadsDirectory.exists() && !downloadsDirectory.mkdirs()) {
            throw new IOException("Could not create the app's private download folder.");
        }
        String stem = entry.packageName.replaceAll("[^A-Za-z0-9._-]", "_");
        if (stem.isEmpty()) stem = fileName.substring(0, fileName.length() - 4);
        String version = entry.versionCode.replaceAll("[^A-Za-z0-9._-]", "_");
        File partial = new File(downloadsDirectory, stem + (version.isEmpty() ? "" : "_" + version) + ".apk.part");
        File complete = new File(downloadsDirectory, stem + (version.isEmpty() ? "" : "_" + version) + ".apk");

        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(release.toString()).openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(60000);
            connection.setInstanceFollowRedirects(false);
            if (apiKey != null && !apiKey.isEmpty()) connection.setRequestProperty("X-API-Key", apiKey);
            connection.setRequestProperty("Accept", "application/vnd.android.package-archive, application/octet-stream");

            long existing = partial.exists() ? partial.length() : 0;
            if (existing > 0) connection.setRequestProperty("Range", "bytes=" + existing + "-");
            int status = connection.getResponseCode();
            if (status >= 300 && status < 400) {
                throw new IOException("The server redirected the APK request; use its final HTTPS URL.");
            }
            if (status != HttpURLConnection.HTTP_OK && status != HttpURLConnection.HTTP_PARTIAL) {
                throw new IOException("The server returned HTTP " + status + " for the APK.");
            }

            boolean append = status == HttpURLConnection.HTTP_PARTIAL && existing > 0;
            if (status == HttpURLConnection.HTTP_PARTIAL && existing == 0) {
                throw new IOException("The server returned an invalid partial download.");
            }
            if (!append && partial.exists() && !partial.delete()) {
                throw new IOException("Could not restart the partial APK download.");
            }
            long responseLength = connection.getContentLengthLong();
            long total = responseLength < 0 ? -1 : responseLength + (append ? existing : 0);
            if (total > MAX_APK_BYTES) throw new IOException("APK exceeds the 4 GB safety limit.");

            try (InputStream input = connection.getInputStream();
                 FileOutputStream output = new FileOutputStream(partial, append)) {
                byte[] buffer = new byte[64 * 1024];
                long downloaded = append ? existing : 0;
                int read;
                while ((read = input.read(buffer)) != -1) {
                    downloaded += read;
                    if (downloaded > MAX_APK_BYTES) throw new IOException("APK exceeds the 4 GB safety limit.");
                    output.write(buffer, 0, read);
                    if (progress != null) progress.onProgress(downloaded, total);
                }
                output.flush();
            }

            if (complete.exists() && !complete.delete()) {
                throw new IOException("Could not replace an older downloaded APK.");
            }
            if (!partial.renameTo(complete)) {
                throw new IOException("Could not finalize the downloaded APK.");
            }
            return complete;
        } catch (IOException ex) {
            // Keep a partial file so a later attempt can resume with Range.
            throw ex;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static boolean isSafeFileName(String name) {
        if (name == null || name.isEmpty() || name.equals(".") || name.equals("..")) return false;
        if (name.contains("..") || name.contains("/") || name.contains("\\") || name.contains(":")) return false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isISOControl(c) || "<>\"|?*".indexOf(c) >= 0) return false;
        }
        return true;
    }
}
