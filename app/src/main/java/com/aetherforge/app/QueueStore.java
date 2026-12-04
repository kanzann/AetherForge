package com.aetherforge.app;

/**
 * The saved queue (one JSON string in private preferences) is written by three parties:
 * the Activity, the transfer service's worker thread, and the install receiver. They all
 * run in one process, so every read-modify-write of that string must hold this lock.
 */
final class QueueStore {
    static final Object LOCK = new Object();
    static final String PREFS = "aetherforge_settings";
    static final String QUEUE_PREF = "recoverable_install_queue";

    private QueueStore() { }
}
