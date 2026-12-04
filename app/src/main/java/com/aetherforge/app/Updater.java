package com.aetherforge.app;

import android.content.Context;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * App updates: the newest release of this app on GitHub (its tag and the attached .apk).
 *
 * Android only accepts an update signed with the same key as the installed app.
 */
final class Updater {
    static final class Release {
        String version;
        String notes;
        String apkUrl;
        /** A second link for the same version, tried if the first download fails. */
        String backupUrl = "";
    }

    private Updater() { }

    /** The GitHub repository whose releases are this app's updates. */
    static final String BUILT_IN_REPO = "kanzann/AetherForge";

    /** Returns the newest release, or null when nothing downloadable is there. Blocking. */
    static Release latest(Context context) throws IOException {
        return Extras.latestRelease(context);
    }

    static boolean validLink(String link) {
        return link != null && link.startsWith("https://") && !link.contains(" ");
    }

    /** The newest published GitHub release that has an .apk attached, or null. Blocking. */
    static Release githubLatest(String repo) {
        try {
            JSONObject json = new JSONObject(RemoteConfig.fetch("https://api.github.com/repos/" + repo + "/releases/latest"));
            if (json.optBoolean("draft") || json.optBoolean("prerelease")) return null;
            Release release = new Release();
            release.version = json.optString("tag_name", "").trim().replaceFirst("^[vV]", "");
            release.notes = json.optString("body", "").trim();
            org.json.JSONArray assets = json.optJSONArray("assets");
            release.apkUrl = "";
            if (assets != null) for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset == null) continue;
                String name = asset.optString("name", "").toLowerCase(java.util.Locale.ROOT);
                String link = asset.optString("browser_download_url", "");
                if (name.endsWith(".apk") && link.startsWith("https://") && !link.contains(" ")) { release.apkUrl = link; break; }
            }
            if (!release.version.matches("[0-9][0-9.]*") || release.apkUrl.isEmpty()) return null;
            return release;
        } catch (IOException | org.json.JSONException | RuntimeException ex) {
            return null;
        }
    }

    /** The release description from GitHub, or "" when there is none or it cannot be reached. */
    static String githubNotes(String repo, String version) {
        for (String tag : new String[]{"v" + version, version}) {
            try {
                String json = RemoteConfig.fetch("https://api.github.com/repos/" + repo + "/releases/tags/" + tag);
                String body = new JSONObject(json).optString("body", "").trim();
                if (!body.isEmpty()) return body;
            } catch (IOException | org.json.JSONException | RuntimeException ignored) { }
        }
        return "";
    }

    /**
     * Release notes as plain text in one language. GitHub notes are Markdown, often with an
     * Arabic and an English part separated by a "---" line: the part in the wanted language
     * is kept, and headings, bold marks, code marks and HTML tags are taken out.
     */
    static String readableNotes(String raw, boolean arabic) {
        if (raw == null || raw.trim().isEmpty()) return "";
        String text = raw.replace("\r", "");
        java.util.List<String> parts = new java.util.ArrayList<>();
        for (String part : text.split("(?m)^\\s*(-{3,}|\\*{3,}|_{3,})\\s*$")) if (!part.trim().isEmpty()) parts.add(part);
        String chosen = parts.isEmpty() ? text : parts.get(0);
        if (parts.size() > 1) {
            double best = arabic ? -1 : 2;
            for (String part : parts) {
                double share = arabicShare(part);
                if (arabic ? share > best : share < best) { best = share; chosen = part; }
            }
        }
        StringBuilder out = new StringBuilder();
        for (String line : chosen.split("\n")) {
            String clean = line.replaceAll("<[^>]+>", "")
                    .replaceAll("!\\[[^\\]]*\\]\\([^)]*\\)", "")
                    .replaceAll("\\[([^\\]]+)\\]\\([^)]*\\)", "$1")
                    .replaceAll("^\\s{0,3}#{1,6}\\s*", "")
                    .replaceAll("^\\s*[-*+]\\s+", "• ")
                    .replace("**", "").replace("__", "").replace("`", "")
                    .trim();
            out.append(clean).append('\n');
        }
        return out.toString().replaceAll("\n{3,}", "\n\n").trim();
    }

    private static double arabicShare(String text) {
        int letters = 0, arabicLetters = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (!Character.isLetter(c)) continue;
            letters++;
            if (c >= 0x0600 && c <= 0x06FF) arabicLetters++;
        }
        return letters == 0 ? 0 : arabicLetters / (double) letters;
    }

    /** True when {@code candidate} ("1.2.10") is a higher version than {@code current}. */
    static boolean isNewer(String candidate, String current) {
        String[] a = candidate.split("[^0-9]+"), b = current.split("[^0-9]+");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            long x = number(a, i), y = number(b, i);
            if (x != y) return x > y;
        }
        return false;
    }

    private static long number(String[] parts, int index) {
        if (index >= parts.length || parts[index].isEmpty()) return 0;
        try { return Long.parseLong(parts[index]); } catch (NumberFormatException ex) { return 0; }
    }

    /** Downloads the release APK into {@code target}. Blocking. */
    /** Download progress: bytes so far and the total (or -1 when the server does not say). */
    interface Progress { void update(long done, long total); }

    static void download(Release release, File target, Progress progress) throws IOException {
        File parent = target.getParentFile();
        if (parent == null || (!parent.mkdirs() && !parent.isDirectory())) throw new IOException("No update folder.");
        try {
            downloadFrom(release.apkUrl, target, progress);
        } catch (IOException first) {
            if (!validLink(release.backupUrl) || release.backupUrl.equals(release.apkUrl)) throw first;
            target.delete();
            downloadFrom(release.backupUrl, target, progress);
        }
    }

    private static void downloadFrom(String link, File target, Progress progress) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(link).openConnection();
        connection.setUseCaches(false);
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setRequestProperty("User-Agent", "AetherForge");
        try {
            if (connection.getResponseCode() != 200) throw new IOException("HTTP " + connection.getResponseCode());
            long size = connection.getContentLengthLong();
            try (InputStream input = connection.getInputStream();
                 FileOutputStream output = new FileOutputStream(target)) {
                byte[] buffer = new byte[64 * 1024]; long total = 0; int count; long lastReport = 0;
                while ((count = input.read(buffer)) != -1) {
                    total += count;
                    if (total > 300L * 1024L * 1024L) throw new IOException("The update file is too large.");
                    output.write(buffer, 0, count);
                    long now = System.currentTimeMillis();
                    if (progress != null && now - lastReport > 150) { lastReport = now; progress.update(total, size); }
                }
                if (progress != null) progress.update(total, size > 0 ? size : total);
                output.getFD().sync();
            }
        } finally {
            connection.disconnect();
        }
    }
}
