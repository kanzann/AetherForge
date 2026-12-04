package com.aetherforge.app;

import android.content.Context;
import android.content.pm.PackageManager;
import android.net.nsd.NsdManager;
import android.net.nsd.NsdServiceInfo;
import android.provider.Settings;
import android.util.Base64;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Principal;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedKeyManager;
import javax.net.ssl.X509TrustManager;

/**
 * A small ADB client that talks to this headset's own debugging service over the loopback
 * address, so the app can run shell commands with ADB's privileges and no PC attached.
 *
 * Two ways in, tried in this order:
 *   1. The plain port 5555, open after "adb tcpip 5555" from a PC. It closes when the
 *      headset restarts and the system refuses to make it permanent.
 *   2. Wireless debugging (encrypted). With the WRITE_SECURE_SETTINGS permission, granted
 *      once from a PC, the app switches wireless debugging on by itself after a restart.
 *      The headset shows its own "allow wireless debugging" window the first time on a
 *      network; after that the app reconnects with no PC.
 *
 * The app's key must have been approved once ("Always allow") through way 1.
 */
final class AdbClient {
    private static final int CNXN = 0x4e584e43, AUTH = 0x48545541, OPEN = 0x4e45504f,
            OKAY = 0x59414b4f, CLSE = 0x45534c43, WRTE = 0x45545257, STLS = 0x534c5453;
    private static final byte[] SHA1_PREFIX = {0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14};
    static final int PORT = 5555;

    private static AdbClient shared;

    private Socket socket;
    private InputStream in;
    private OutputStream out;
    private int nextLocal = 1;
    /** The largest message the headset accepts, from its connect reply. */
    private int maxData = 4096;

    private static final class Message {
        int command, arg0, arg1;
        byte[] data;
    }

    /** Thrown when the headset wanted the wearer to approve this app and nobody did in time. */
    static final class ApprovalNeeded extends IOException {
        ApprovalNeeded() { super("Approval needed in the headset."); }
    }

    /** Thrown when advanced mode cannot start; {@code reason} is "permission", "waiting" or "key". */
    static final class SetupNeeded extends IOException {
        final String reason;
        SetupNeeded(String reason) { super("Setup needed: " + reason); this.reason = reason; }
    }

    private AdbClient() { }

    /**
     * True when a connection can be made right now without the headset showing any window:
     * the plain port is open, or wireless debugging is already on. Blocking; never changes
     * a setting.
     */
    static boolean reachableWithoutPrompt(Context context) {
        try (Socket probe = new Socket()) {
            probe.connect(new InetSocketAddress("127.0.0.1", PORT), 1200);
            return true;
        } catch (IOException ignored) { }
        return currentWirelessPort(context, 1500) > 0;
    }

    /**
     * For work the app does by itself (silent installs, save backups, keep-awake layers).
     * True when advanced mode can be used now. If it is off only because the headset dropped
     * its Wi-Fi while asleep (Android then switches wireless debugging off on its own), it is
     * switched back on, but only when this headset has already been told to trust the
     * network, so no window appears. If a window would appear after all, the attempt is
     * withdrawn and this returns false. Blocking: up to about 12 seconds.
     */
    static boolean available(Context context) {
        if (reachableWithoutPrompt(context)) return true;
        android.content.SharedPreferences prefs = context.getSharedPreferences(QueueStore.PREFS, Context.MODE_PRIVATE);
        if (!prefs.getBoolean("wireless_trusted", false) || !canEnableWireless(context)) return false;
        try { Settings.Global.putInt(context.getContentResolver(), "adb_wifi_enabled", 1); }
        catch (RuntimeException ex) { return false; }
        long deadline = System.currentTimeMillis() + 12000L;
        while (System.currentTimeMillis() < deadline) {
            if (currentWirelessPort(context, 1500) > 0) {
                Diag.log(context, "Advanced mode switched back on quietly.");
                return true;
            }
            try { Thread.sleep(700); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); break; }
        }
        // No port came up: the headset is asking about this network. Withdraw rather than leave a window open.
        try { Settings.Global.putInt(context.getContentResolver(), "adb_wifi_enabled", 0); } catch (RuntimeException ignored) { }
        Diag.log(context, "Advanced mode could not be switched back on quietly (this network has not been allowed).");
        return false;
    }

    static boolean canEnableWireless(Context context) {
        return context.checkSelfPermission("android.permission.WRITE_SECURE_SETTINGS") == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Runs one shell command and returns everything it printed. Connects (waiting up to
     * {@code approvalSeconds} for the headset's approval windows) when needed. Blocking.
     */
    static synchronized String shell(Context context, String command, int timeoutSeconds, int approvalSeconds) throws IOException {
        IOException last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                if (shared == null) shared = open(context, approvalSeconds);
                return shared.run(command, timeoutSeconds);
            } catch (IOException ex) {
                last = ex;
                disconnect();
                if (ex instanceof ApprovalNeeded || ex instanceof SetupNeeded) break;
            }
        }
        throw last;
    }

    /**
     * Runs a command and feeds a file to it as its input, the way "adb install" streams an
     * APK, and returns what it printed. The file never has to be readable by ADB itself, so
     * it works from the app's private folder in any build. Blocking.
     */
    static synchronized String execWithInput(Context context, String command, java.io.File input, int timeoutSeconds) throws IOException {
        // The kept connection can have gone stale (the headset slept, or ADB restarted). Like
        // shell(), try once more on a fresh connection before giving up.
        IOException last = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                if (shared == null) shared = open(context, 5);
                return shared.runWithInput("exec:" + command, input, timeoutSeconds);
            } catch (IOException ex) {
                last = ex;
                disconnect();
                Diag.log(context, "Advanced mode: streaming attempt " + (attempt + 1) + " failed (" + Diag.describe(ex) + ").");
                if (ex instanceof ApprovalNeeded || ex instanceof SetupNeeded) break;
            }
        }
        throw last;
    }

    /** Opens any ADB service by name (for example "tcpip:5555") and returns what it printed. Blocking. */
    static synchronized String service(Context context, String name, int timeoutSeconds, int approvalSeconds) throws IOException {
        if (shared == null) shared = open(context, approvalSeconds);
        return shared.runService(name, timeoutSeconds);
    }

    static synchronized void disconnect() {
        if (shared != null) {
            try { shared.socket.close(); } catch (IOException | RuntimeException ignored) { }
            shared = null;
        }
    }

    // ---- Health: whether advanced mode really works -----------------------------------
    // "advanced_connected_once" only says it worked once. These say whether it works NOW:
    // set when the headset stops trusting the app, cleared by the next good connection.

    static final String PREF_BROKEN = "advanced_broken";
    static final String PREF_BROKEN_REASON = "advanced_broken_reason";
    static final String PREF_BROKEN_NOTIFIED = "advanced_broken_notified";
    /** True right after the wearer approved this app in the headset's window. */
    private static volatile boolean justApproved;

    private static android.content.SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(QueueStore.PREFS, Context.MODE_PRIVATE);
    }

    /** True when advanced mode was set up but the headset no longer lets the app in. */
    static boolean broken(Context context) {
        android.content.SharedPreferences p = prefs(context);
        return p.getBoolean(PREF_BROKEN, false) && p.getBoolean("advanced_connected_once", false);
    }

    private static void markWorking(Context context) {
        android.content.SharedPreferences p = prefs(context);
        if (p.contains("advanced_key_strikes")) p.edit().remove("advanced_key_strikes").apply();
        if (!p.getBoolean(PREF_BROKEN, false)) return;
        p.edit().remove(PREF_BROKEN).remove(PREF_BROKEN_REASON).remove(PREF_BROKEN_NOTIFIED).apply();
        Diag.log(context, "Advanced mode works again.");
    }

    /**
     * definite: the headset itself said no (it asked for approval, or the permission is gone).
     * Otherwise (an encrypted connection dropped right after it started) it could also be a
     * passing network hiccup, so it only counts the second time in a row.
     */
    private static void markBroken(Context context, String reason, boolean definite) {
        android.content.SharedPreferences p = prefs(context);
        if (!p.getBoolean("advanced_connected_once", false)) return; // never set up: nothing broke
        if (!definite) {
            int strikes = p.getInt("advanced_key_strikes", 0) + 1;
            p.edit().putInt("advanced_key_strikes", strikes).apply();
            if (strikes < 2) return;
        }
        if (p.getBoolean(PREF_BROKEN, false) && reason.equals(p.getString(PREF_BROKEN_REASON, ""))) return;
        p.edit().putBoolean(PREF_BROKEN, true).putString(PREF_BROKEN_REASON, reason)
                .putBoolean(PREF_BROKEN_NOTIFIED, false).apply();
        Diag.log(context, "Advanced mode stopped working (" + reason + ").");
    }

    /** True once after the wearer approved this app; the caller then checks it was for good. */
    static boolean consumeJustApproved() {
        boolean was = justApproved;
        justApproved = false;
        return was;
    }

    /**
     * Android forgets an approved key that has not connected for a week (setting
     * adb_allowed_connection_time, 7 days by default). 0 means never forget. Needs the
     * WRITE_SECURE_SETTINGS permission that the setup gives.
     */
    static void keepApprovalForever(Context context) {
        if (!canEnableWireless(context)) return;
        try {
            android.content.ContentResolver resolver = context.getContentResolver();
            if (Settings.Global.getLong(resolver, "adb_allowed_connection_time", -1L) == 0L) return;
            Settings.Global.putLong(resolver, "adb_allowed_connection_time", 0L);
            Diag.log(context, "Advanced mode: the headset no longer forgets this app's approval after a week.");
        } catch (RuntimeException ignored) { }
    }

    private static AdbClient open(Context context, int approvalSeconds) throws IOException {
        try {
            AdbClient client = openAny(context, approvalSeconds);
            markWorking(context);
            keepApprovalForever(context);
            return client;
        } catch (ApprovalNeeded ex) {
            markBroken(context, "key", true);
            throw ex;
        } catch (SetupNeeded ex) {
            // "waiting": the headset is only asking about this Wi-Fi; that is not broken.
            if (!"waiting".equals(ex.reason)) markBroken(context, ex.reason, "permission".equals(ex.reason));
            throw ex;
        }
    }

    private static AdbClient openAny(Context context, int approvalSeconds) throws IOException {
        try {
            return openPlain(context, approvalSeconds);
        } catch (ConnectException plainClosed) {
            int port = wirelessPort(context, approvalSeconds);
            Diag.log(context, "Advanced mode: using wireless debugging.");
            return openEncrypted(context, port);
        }
    }

    // ---- Way 1: the plain port --------------------------------------------------------

    private static AdbClient openPlain(Context context, int approvalSeconds) throws IOException {
        AdbClient client = new AdbClient();
        client.socket = new Socket();
        client.socket.connect(new InetSocketAddress("127.0.0.1", PORT), 3000);
        client.socket.setTcpNoDelay(true);
        client.in = client.socket.getInputStream();
        client.out = client.socket.getOutputStream();
        try {
            KeyPair keys = keys(context);
            client.send(CNXN, 0x01000000, 256 * 1024, "host::\0".getBytes(StandardCharsets.UTF_8));
            boolean signed = false, offeredKey = false;
            client.socket.setSoTimeout(8000);
            while (true) {
                Message message;
                try { message = client.read(); }
                catch (SocketTimeoutException ex) {
                    if (offeredKey) throw new ApprovalNeeded();
                    throw ex;
                }
                if (message.command == CNXN) {
                    if (offeredKey) justApproved = true; // the wearer just pressed Allow
                    client.maxData = Math.max(4096, message.arg1);
                    return client;
                }
                if (message.command == STLS) { client.upgrade(keys); continue; }
                if (message.command != AUTH || message.arg0 != 1) continue;
                if (!signed) {
                    signed = true;
                    Signature signer = Signature.getInstance("NONEwithRSA");
                    signer.initSign(keys.getPrivate());
                    signer.update(SHA1_PREFIX);
                    signer.update(message.data);
                    client.send(AUTH, 2, 0, signer.sign());
                } else if (!offeredKey) {
                    offeredKey = true;
                    client.send(AUTH, 3, 0, adbPublicKey((RSAPublicKey) keys.getPublic()));
                    // The headset now shows its approval window; give the wearer time to answer.
                    client.socket.setSoTimeout(Math.max(5, approvalSeconds) * 1000);
                } else {
                    throw new ApprovalNeeded();
                }
            }
        } catch (IOException ex) {
            try { client.socket.close(); } catch (IOException ignored) { }
            throw ex;
        } catch (Exception ex) {
            try { client.socket.close(); } catch (IOException ignored) { }
            throw new IOException("Could not authenticate (" + ex.getClass().getSimpleName() + ").");
        }
    }

    // ---- Way 2: wireless debugging ----------------------------------------------------

    /** Finds the wireless debugging port, switching the feature on first when allowed to. */
    private static int wirelessPort(Context context, int approvalSeconds) throws IOException {
        int port = currentWirelessPort(context, 1500);
        if (port > 0) return port;
        if (!canEnableWireless(context)) throw new SetupNeeded("permission");
        try {
            Settings.Global.putInt(context.getContentResolver(), "adb_wifi_enabled", 1);
        } catch (RuntimeException ex) {
            throw new SetupNeeded("permission");
        }
        // The headset may now be showing "Allow wireless debugging on this network?".
        long deadline = System.currentTimeMillis() + Math.max(8, approvalSeconds) * 1000L;
        while (System.currentTimeMillis() < deadline) {
            port = currentWirelessPort(context, 2500);
            if (port > 0) return port;
            try { Thread.sleep(700); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); break; }
        }
        throw new SetupNeeded("waiting");
    }

    private static int currentWirelessPort(Context context, int discoveryMillis) {
        try {
            Object value = Class.forName("android.os.SystemProperties")
                    .getMethod("get", String.class, String.class).invoke(null, "service.adb.tls.port", "");
            int port = Integer.parseInt(String.valueOf(value).trim());
            if (port > 0 && port < 65536) return port;
        } catch (Exception | LinkageError ignored) { }
        return discover(context, discoveryMillis);
    }

    /** Asks the network-service list for this headset's own wireless debugging port. */
    private static int discover(Context context, int millis) {
        final NsdManager manager = context.getSystemService(NsdManager.class);
        if (manager == null) return 0;
        final int[] port = {0};
        final CountDownLatch done = new CountDownLatch(1);
        NsdManager.DiscoveryListener listener = new NsdManager.DiscoveryListener() {
            @Override public void onStartDiscoveryFailed(String type, int error) { done.countDown(); }
            @Override public void onStopDiscoveryFailed(String type, int error) { }
            @Override public void onDiscoveryStarted(String type) { }
            @Override public void onDiscoveryStopped(String type) { }
            @Override public void onServiceLost(NsdServiceInfo info) { }
            @Override public void onServiceFound(NsdServiceInfo info) {
                try {
                    manager.resolveService(info, new NsdManager.ResolveListener() {
                        @Override public void onResolveFailed(NsdServiceInfo failed, int error) { }
                        @Override public void onServiceResolved(NsdServiceInfo resolved) {
                            try {
                                // Only this headset: another device's port is of no use here.
                                if (resolved.getHost() != null && NetworkInterface.getByInetAddress(resolved.getHost()) != null) {
                                    port[0] = resolved.getPort();
                                    done.countDown();
                                }
                            } catch (IOException | RuntimeException ignored) { }
                        }
                    });
                } catch (RuntimeException ignored) { }
            }
        };
        try {
            manager.discoverServices("_adb-tls-connect._tcp", NsdManager.PROTOCOL_DNS_SD, listener);
            done.await(millis, TimeUnit.MILLISECONDS);
        } catch (RuntimeException ignored) {
        } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
        try { manager.stopServiceDiscovery(listener); } catch (RuntimeException ignored) { }
        return port[0];
    }

    private static AdbClient openEncrypted(Context context, int port) throws IOException {
        AdbClient client = new AdbClient();
        client.socket = new Socket();
        client.socket.connect(new InetSocketAddress("127.0.0.1", port), 4000);
        client.socket.setTcpNoDelay(true);
        client.in = client.socket.getInputStream();
        client.out = client.socket.getOutputStream();
        boolean upgraded = false;
        try {
            KeyPair keys = keys(context);
            client.send(CNXN, 0x01000000, 256 * 1024, "host::\0".getBytes(StandardCharsets.UTF_8));
            client.socket.setSoTimeout(10000);
            while (true) {
                Message message = client.read();
                if (message.command == CNXN) {
                    // Reaching here means the wearer allowed wireless debugging on this network
                    // with "Always allow": from now on it can be switched back on without a window.
                    context.getSharedPreferences(QueueStore.PREFS, Context.MODE_PRIVATE).edit().putBoolean("wireless_trusted", true).apply();
                    client.maxData = Math.max(4096, message.arg1);
                    return client;
                }
                if (message.command == STLS && !upgraded) { client.upgrade(keys); upgraded = true; }
                else if (message.command == AUTH) throw new SetupNeeded("key");
            }
        } catch (SetupNeeded ex) {
            try { client.socket.close(); } catch (IOException ignored) { }
            throw ex;
        } catch (IOException ex) {
            try { client.socket.close(); } catch (IOException ignored) { }
            // The headset drops an encrypted connection from a key it has not approved.
            if (upgraded) throw new SetupNeeded("key");
            throw ex;
        } catch (Exception ex) {
            try { client.socket.close(); } catch (IOException ignored) { }
            throw new IOException("Could not start the encrypted connection (" + ex.getClass().getSimpleName() + ").");
        }
    }

    /** Answers the headset's request to encrypt, then continues on the same connection. */
    private void upgrade(KeyPair keys) throws Exception {
        send(STLS, 0x01000000, 0, new byte[0]);
        final X509Certificate certificate = selfSigned(keys);
        final PrivateKey privateKey = keys.getPrivate();
        KeyManager keyManager = new X509ExtendedKeyManager() {
            @Override public String[] getClientAliases(String type, Principal[] issuers) { return new String[]{"adb"}; }
            @Override public String chooseClientAlias(String[] types, Principal[] issuers, Socket s) { return "adb"; }
            @Override public String chooseEngineClientAlias(String[] types, Principal[] issuers, SSLEngine e) { return "adb"; }
            @Override public String[] getServerAliases(String type, Principal[] issuers) { return null; }
            @Override public String chooseServerAlias(String type, Principal[] issuers, Socket s) { return null; }
            @Override public X509Certificate[] getCertificateChain(String alias) { return new X509Certificate[]{certificate}; }
            @Override public PrivateKey getPrivateKey(String alias) { return privateKey; }
        };
        // The headset's own certificate is self-made, and this is the loopback address.
        TrustManager trustAll = new X509TrustManager() {
            @Override public void checkClientTrusted(X509Certificate[] chain, String authType) { }
            @Override public void checkServerTrusted(X509Certificate[] chain, String authType) { }
            @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
        };
        SSLContext sslContext = SSLContext.getInstance("TLSv1.3");
        sslContext.init(new KeyManager[]{keyManager}, new TrustManager[]{trustAll}, null);
        SSLSocket secure = (SSLSocket) sslContext.getSocketFactory()
                .createSocket(socket, "127.0.0.1", socket.getPort(), true);
        secure.setUseClientMode(true);
        secure.startHandshake();
        socket = secure;
        in = secure.getInputStream();
        out = secure.getOutputStream();
    }

    // ---- Shell ------------------------------------------------------------------------

    private String run(String command, int timeoutSeconds) throws IOException {
        return runService("shell:" + command, timeoutSeconds);
    }

    private String runService(String service, int timeoutSeconds) throws IOException {
        int local = nextLocal++;
        socket.setSoTimeout(Math.max(3, timeoutSeconds) * 1000);
        send(OPEN, local, 0, (service + "\0").getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        long deadline = System.currentTimeMillis() + Math.max(3, timeoutSeconds) * 1000L;
        while (true) {
            if (System.currentTimeMillis() > deadline) throw new SocketTimeoutException("The command took too long.");
            Message message = read();
            if (message.command == WRTE && message.arg1 == local) {
                if (output.size() < 2 * 1024 * 1024) output.write(message.data, 0, message.data.length);
                send(OKAY, local, message.arg0, new byte[0]);
            } else if (message.command == CLSE && (message.arg1 == local || message.arg1 == 0)) {
                send(CLSE, local, message.arg0, new byte[0]);
                break;
            }
        }
        return new String(output.toByteArray(), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private String runWithInput(String service, java.io.File input, int timeoutSeconds) throws IOException {
        int local = nextLocal++;
        socket.setSoTimeout(Math.max(30, timeoutSeconds) * 1000);
        long deadline = System.currentTimeMillis() + Math.max(30, timeoutSeconds) * 1000L;
        send(OPEN, local, 0, (service + "\0").getBytes(StandardCharsets.UTF_8));
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        int remote = 0;
        while (remote == 0) {
            Message message = read();
            if (message.command == OKAY && message.arg1 == local) remote = message.arg0;
            else if (message.command == CLSE && message.arg1 == local) throw new IOException("The headset refused the command.");
        }
        int chunk = Math.max(4096, Math.min(maxData, 256 * 1024));
        byte[] buffer = new byte[chunk];
        boolean closed = false;
        try (java.io.InputStream data = new java.io.FileInputStream(input)) {
            while (!closed) {
                int filled = 0, count;
                while (filled < chunk && (count = data.read(buffer, filled, chunk - filled)) > 0) filled += count;
                if (filled == 0) break;
                send(WRTE, local, remote, filled == chunk ? buffer : java.util.Arrays.copyOf(buffer, filled));
                // One piece at a time: wait for the headset to take it before sending the next.
                while (true) {
                    if (System.currentTimeMillis() > deadline) throw new SocketTimeoutException("The command took too long.");
                    Message message = read();
                    if (message.command == OKAY && message.arg1 == local) break;
                    if (message.command == WRTE && message.arg1 == local) {
                        if (output.size() < 64 * 1024) output.write(message.data, 0, message.data.length);
                        send(OKAY, local, message.arg0, new byte[0]);
                    } else if (message.command == CLSE && message.arg1 == local) { closed = true; break; }
                }
            }
        }
        while (!closed) {
            if (System.currentTimeMillis() > deadline) throw new SocketTimeoutException("The command took too long.");
            Message message = read();
            if (message.command == WRTE && message.arg1 == local) {
                if (output.size() < 64 * 1024) output.write(message.data, 0, message.data.length);
                send(OKAY, local, message.arg0, new byte[0]);
            } else if (message.command == CLSE && message.arg1 == local) {
                send(CLSE, local, message.arg0, new byte[0]);
                closed = true;
            }
        }
        return new String(output.toByteArray(), StandardCharsets.UTF_8).replace("\r\n", "\n");
    }

    private void send(int command, int arg0, int arg1, byte[] data) throws IOException {
        int sum = 0;
        for (byte b : data) sum += b & 0xff;
        ByteBuffer header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        header.putInt(command).putInt(arg0).putInt(arg1).putInt(data.length).putInt(sum).putInt(~command);
        out.write(header.array());
        if (data.length > 0) out.write(data);
        out.flush();
    }

    private Message read() throws IOException {
        byte[] header = new byte[24];
        readFully(header);
        ByteBuffer buffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
        Message message = new Message();
        message.command = buffer.getInt();
        message.arg0 = buffer.getInt();
        message.arg1 = buffer.getInt();
        int length = buffer.getInt();
        if (length < 0 || length > 1024 * 1024) throw new IOException("Unexpected reply from the headset.");
        message.data = new byte[length];
        readFully(message.data);
        return message;
    }

    private void readFully(byte[] target) throws IOException {
        int offset = 0;
        while (offset < target.length) {
            int count = in.read(target, offset, target.length - offset);
            if (count < 0) throw new EOFException("The headset closed the connection.");
            offset += count;
        }
    }

    // ---- Keys and certificate ---------------------------------------------------------

    private static KeyPair keys(Context context) throws Exception {
        File privateFile = new File(context.getFilesDir(), "adbkey");
        File publicFile = new File(context.getFilesDir(), "adbkey.pub");
        KeyFactory factory = KeyFactory.getInstance("RSA");
        if (privateFile.isFile() && publicFile.isFile()) {
            PrivateKey privateKey = factory.generatePrivate(new PKCS8EncodedKeySpec(readAll(privateFile)));
            return new KeyPair(factory.generatePublic(new X509EncodedKeySpec(readAll(publicFile))), privateKey);
        }
        KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        KeyPair pair = generator.generateKeyPair();
        try (FileOutputStream stream = new FileOutputStream(privateFile)) { stream.write(pair.getPrivate().getEncoded()); }
        try (FileOutputStream stream = new FileOutputStream(publicFile)) { stream.write(pair.getPublic().getEncoded()); }
        return pair;
    }

    private static byte[] readAll(File file) throws IOException {
        byte[] bytes = new byte[(int) file.length()];
        try (FileInputStream stream = new FileInputStream(file)) {
            int offset = 0, count;
            while (offset < bytes.length && (count = stream.read(bytes, offset, bytes.length - offset)) > 0) offset += count;
        }
        return bytes;
    }

    /** The public key in the layout the debugging service expects, base64 with a name on the end. */
    private static byte[] adbPublicKey(RSAPublicKey key) {
        final int words = 64; // 2048 bits
        BigInteger n = key.getModulus();
        BigInteger r32 = BigInteger.ONE.shiftLeft(32);
        BigInteger n0inv = r32.subtract(n.mod(r32).modInverse(r32));
        BigInteger rr = BigInteger.ONE.shiftLeft(words * 32 * 2).mod(n);
        ByteBuffer buffer = ByteBuffer.allocate(4 + 4 + words * 4 + words * 4 + 4).order(ByteOrder.LITTLE_ENDIAN);
        buffer.putInt(words);
        buffer.putInt(n0inv.intValue());
        putWords(buffer, n, words);
        putWords(buffer, rr, words);
        buffer.putInt(key.getPublicExponent().intValue());
        String encoded = Base64.encodeToString(buffer.array(), Base64.NO_WRAP) + " aetherforge@headset\0";
        return encoded.getBytes(StandardCharsets.UTF_8);
    }

    private static void putWords(ByteBuffer buffer, BigInteger value, int words) {
        BigInteger mask = BigInteger.ONE.shiftLeft(32).subtract(BigInteger.ONE);
        for (int i = 0; i < words; i++) {
            buffer.putInt(value.and(mask).intValue());
            value = value.shiftRight(32);
        }
    }

    /** A minimal self-signed certificate for the key, which the encrypted connection requires. */
    private static X509Certificate selfSigned(KeyPair keys) throws Exception {
        byte[] algorithm = der(0x30, concat(
                new byte[]{0x06, 0x09, 0x2a, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xf7, 0x0d, 0x01, 0x01, 0x0b},
                new byte[]{0x05, 0x00}));
        byte[] name = der(0x30, der(0x31, der(0x30, concat(
                new byte[]{0x06, 0x03, 0x55, 0x04, 0x03},
                der(0x0c, "adb".getBytes(StandardCharsets.UTF_8))))));
        byte[] validity = der(0x30, concat(
                der(0x17, "240101000000Z".getBytes(StandardCharsets.US_ASCII)),
                der(0x17, "491231235959Z".getBytes(StandardCharsets.US_ASCII))));
        byte[] body = der(0x30, concat(
                new byte[]{(byte) 0xa0, 0x03, 0x02, 0x01, 0x02},   // version 3
                new byte[]{0x02, 0x01, 0x01},                        // serial 1
                algorithm, name, validity, name, keys.getPublic().getEncoded()));
        Signature signer = Signature.getInstance("SHA256withRSA");
        signer.initSign(keys.getPrivate());
        signer.update(body);
        byte[] signature = signer.sign();
        byte[] certificate = der(0x30, concat(body, algorithm, der(0x03, concat(new byte[]{0x00}, signature))));
        return (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new java.io.ByteArrayInputStream(certificate));
    }

    private static byte[] der(int tag, byte[] content) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        int length = content.length;
        if (length < 0x80) out.write(length);
        else if (length < 0x100) { out.write(0x81); out.write(length); }
        else { out.write(0x82); out.write(length >> 8); out.write(length & 0xff); }
        out.write(content, 0, content.length);
        return out.toByteArray();
    }

    private static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] part : parts) out.write(part, 0, part.length);
        return out.toByteArray();
    }
}
