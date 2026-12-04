package com.aetherforge.app;

import android.content.Context;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * Extra features of the official Aether Forge release. In a build from this source they
 * are switched off: every method below does nothing, and updates come from GitHub only.
 */
final class Extras {
    private Extras() { }

    /** The News button and feed. */
    static final boolean HAS_NEWS = false;
    /** Server settings read online (the "Use online settings" button). */
    static final boolean HAS_ONLINE_SERVER = false;

    /** No built-in server key: an imported server brings its own. */
    static String builtInKey() { return ""; }

    static void start(Context context) { }

    static void opened(Context context, String headsetCode, String version, boolean arabic) { }

    static void event(Context context, String name) { }

    static void note(Context context, String key, String value) { }

    static boolean refreshServer(Context context) { return false; }

    /** The newest release of this app on GitHub. Blocking. */
    static Updater.Release latestRelease(Context context) throws IOException {
        Updater.Release github = Updater.githubLatest(Updater.BUILT_IN_REPO);
        if (github == null) throw new IOException("GitHub did not answer.");
        return github;
    }

    static List<NewsFeed.Item> news(Context context) { return new ArrayList<>(); }

    static boolean privateSetting(String key) { return false; }
}
