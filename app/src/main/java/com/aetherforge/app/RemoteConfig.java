package com.aetherforge.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * The download server in use: the one imported from a config file in Setup, or (official
 * builds only, see Extras) the one read online. Also the list of every config used, and
 * plain web page reading.
 */
final class RemoteConfig {
    static final String PREF_REMOTE_BASE = "remote_base_uri";
    static final String PREF_REMOTE_PASSWORD = "remote_archive_password";

    private RemoteConfig() { }

    // ---- Server settings -------------------------------------------------------------

    /** A config imported by hand in Setup wins; otherwise the last one read online. */
    static String baseUri(SharedPreferences prefs) {
        String manual = prefs.getString("server_base_uri", "");
        return manual.isEmpty() ? prefs.getString(PREF_REMOTE_BASE, "") : manual;
    }

    static String archivePassword(SharedPreferences prefs) {
        String manual = prefs.getString("server_archive_password", "");
        // An imported server never borrows the online server's password.
        if (chosenHasOwnKey(prefs) && !(manual.isEmpty()
                && sameHost(prefs.getString("server_base_uri", ""), prefs.getString(PREF_REMOTE_BASE, "")))) return manual;
        return manual.isEmpty() ? prefs.getString(PREF_REMOTE_PASSWORD, "") : manual;
    }

    /** false: the chosen server is one of the owner's (built-in key). true: it was imported. */
    static final String PREF_BUILT_IN_KEY = "server_uses_builtin_key";
    /** The key that came with an imported config (may be empty: then no key is sent). */
    static final String PREF_OWN_KEY = "server_api_key";

    /**
     * True when the server in use was imported from a file, so it gets only its own key and
     * password and never the built-in ones. A server chosen before 1.3.3 has no flag: it
     * counts as imported when the saved list shows that server came from a file.
     */
    static boolean chosenHasOwnKey(SharedPreferences prefs) {
        String base = prefs.getString("server_base_uri", "");
        if (base.isEmpty()) return false;
        if (prefs.contains(PREF_BUILT_IN_KEY)) return !prefs.getBoolean(PREF_BUILT_IN_KEY, true);
        try {
            org.json.JSONArray list = new org.json.JSONArray(prefs.getString(PREF_HISTORY, "[]"));
            for (int i = 0; i < list.length(); i++) {
                org.json.JSONObject one = list.optJSONObject(i);
                if (one != null && base.equals(one.optString("base")) && "file".equals(one.optString("source"))) return true;
            }
        } catch (org.json.JSONException ignored) { }
        return false;
    }

    /** The key to send to the server in use: the built-in key only goes to the owner's servers. */
    static String apiKey(SharedPreferences prefs) {
        if (!chosenHasOwnKey(prefs)) return Extras.builtInKey();
        String own = prefs.getString(PREF_OWN_KEY, "");
        // The owner's own server imported as a file (with no key in it) still gets the built-in key.
        if (own.isEmpty() && sameHost(prefs.getString("server_base_uri", ""), prefs.getString(PREF_REMOTE_BASE, "")))
            return Extras.builtInKey();
        return own;
    }

    private static boolean sameHost(String a, String b) {
        try {
            String hostA = java.net.URI.create(a).getHost(), hostB = java.net.URI.create(b).getHost();
            return hostA != null && hostA.equalsIgnoreCase(hostB);
        } catch (RuntimeException ex) { return false; }
    }

    static boolean hasServer(SharedPreferences prefs) { return !baseUri(prefs).isEmpty(); }

    // ---- Saved configs ------------------------------------------------------------------
    // Every server config the app has used (read online or imported from a file) is kept in
    // the app's settings, so the owner can go back to an earlier one. Each entry:
    //   {key, base, password, source, added, used, count, loaded}
    // "count" is how many releases the last good library load found with it, "loaded" when.

    private static final String PREF_HISTORY = "config_history";

    static String configKey(String base, String password) {
        return base + "|" + Integer.toHexString((password == null ? "" : password).hashCode());
    }

    static org.json.JSONArray configHistory(Context context) {
        try { return new org.json.JSONArray(context.getSharedPreferences(QueueStore.PREFS, Context.MODE_PRIVATE).getString(PREF_HISTORY, "[]")); }
        catch (org.json.JSONException ex) { return new org.json.JSONArray(); }
    }

    private static void saveHistory(Context context, org.json.JSONArray list) {
        context.getSharedPreferences(QueueStore.PREFS, Context.MODE_PRIVATE).edit().putString(PREF_HISTORY, list.toString()).apply();
    }

    /** Adds a config to the list, or marks it as just used if it is already there. */
    static synchronized void rememberConfig(Context context, String base, String password, String source) {
        rememberConfig(context, base, password, source, null);
    }

    /** ownKey: the key of an imported config ("" for none), or null for the built-in key. */
    static synchronized void rememberConfig(Context context, String base, String password, String source, String ownKey) {
        if (base == null || base.isEmpty()) return;
        String key = configKey(base, password);
        long now = System.currentTimeMillis();
        org.json.JSONArray list = configHistory(context), kept = new org.json.JSONArray();
        try {
            org.json.JSONObject entry = null;
            for (int i = 0; i < list.length(); i++) {
                org.json.JSONObject one = list.optJSONObject(i);
                if (one == null) continue;
                if (key.equals(one.optString("key"))) entry = one; else kept.put(one);
            }
            if (entry == null) entry = new org.json.JSONObject().put("key", key).put("base", base)
                    .put("password", password == null ? "" : password).put("added", now).put("count", -1).put("loaded", 0);
            entry.put("source", source).put("used", now);
            if (ownKey != null) entry.put("ownkey", true).put("apikey", ownKey);
            else if (!source.equals("earlier")) { entry.remove("ownkey"); entry.remove("apikey"); }
            org.json.JSONArray ordered = new org.json.JSONArray().put(entry);
            for (int i = 0; i < kept.length() && ordered.length() < 30; i++) ordered.put(kept.get(i));
            saveHistory(context, ordered);
        } catch (org.json.JSONException ignored) { }
    }

    /** After a good library load: how many releases this config gave, and when. */
    static synchronized void recordLoad(Context context, String base, String password, int count) {
        if (base == null || base.isEmpty()) return;
        String key = configKey(base, password);
        // A config in use that was never recorded (for example from before this list existed) is added first.
        for (int pass = 0; pass < 2; pass++) {
            org.json.JSONArray list = configHistory(context);
            try {
                for (int i = 0; i < list.length(); i++) {
                    org.json.JSONObject one = list.optJSONObject(i);
                    if (one != null && key.equals(one.optString("key"))) {
                        one.put("count", count).put("loaded", System.currentTimeMillis()).put("used", System.currentTimeMillis());
                        saveHistory(context, list);
                        return;
                    }
                }
            } catch (org.json.JSONException ignored) { }
            if (pass == 0) rememberConfig(context, base, password, "earlier");
        }
    }

    static synchronized void forgetConfig(Context context, String key) {
        org.json.JSONArray list = configHistory(context), kept = new org.json.JSONArray();
        for (int i = 0; i < list.length(); i++) {
            org.json.JSONObject one = list.optJSONObject(i);
            if (one != null && !key.equals(one.optString("key"))) kept.put(one);
        }
        saveHistory(context, kept);
    }

    static String fetch(String address) throws IOException {
        // An empty address: nothing to read.
        if (address == null || address.isEmpty()) throw new IOException("No address set in this build.");
        HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
        connection.setConnectTimeout(12000);
        connection.setReadTimeout(15000);
        // Always the newest page, never a copy stored along the way.
        connection.setUseCaches(false);
        connection.setRequestProperty("Cache-Control", "no-cache");
        connection.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36");
        connection.setRequestProperty("Accept", "text/html,application/json;q=0.9,*/*;q=0.8");
        try {
            if (connection.getResponseCode() != 200) throw new IOException("HTTP " + connection.getResponseCode());
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            try (InputStream input = connection.getInputStream()) {
                byte[] buffer = new byte[16 * 1024]; int count;
                while ((count = input.read(buffer)) != -1) {
                    bytes.write(buffer, 0, count);
                    if (bytes.size() > 3 * 1024 * 1024) throw new IOException("Page too large.");
                }
            }
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            connection.disconnect();
        }
    }

    /** Turns a web page into plain lines: line breaks kept, tags dropped, entities decoded. */
    static String plain(String html) {
        String text = html.replace("\r", "")
                .replaceAll("(?i)<br\\s*/?>", "\n")
                .replaceAll("(?i)</(div|p|pre|tr|li)>", "\n")
                .replaceAll("<[^>]*>", "");
        return text.replace("&quot;", "\"").replace("&#34;", "\"").replace("&#x22;", "\"")
                .replace("&#39;", "'").replace("&#x27;", "'").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&nbsp;", " ").replace("&#61;", "=").replace("&#x3D;", "=").replace("&amp;", "&");
    }
}
