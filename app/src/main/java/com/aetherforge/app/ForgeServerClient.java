package com.aetherforge.app;

import android.net.Uri;
import android.net.http.HttpEngine;
import android.os.Build;
import android.util.Log;
import android.content.Context;

import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry;
import org.apache.commons.compress.archivers.sevenz.SevenZFile;
import org.apache.commons.compress.utils.MultiReadOnlySeekableByteChannel;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.nio.channels.SeekableByteChannel;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class ForgeServerClient {
    private static final String LOG_TAG = "AetherForge";
    private static final int MAX_METADATA_ARCHIVE = 256 * 1024 * 1024;
    private static final int MAX_CATALOG_BYTES = 32 * 1024 * 1024;
    private static final int MAX_DIRECTORY_HTML = 4 * 1024 * 1024;
    private static final long MAX_METADATA_ASSET_BYTES = 8L * 1024L * 1024L;
    private static final long MAX_METADATA_ASSETS_TOTAL = 96L * 1024L * 1024L;
    private static final long MAX_SINGLE_DOWNLOAD = 80L * 1024L * 1024L * 1024L;
    private static final Pattern HREF = Pattern.compile("href\\s*=\\s*['\\\"]([^'\\\"]+)['\\\"]", Pattern.CASE_INSENSITIVE);
    private static long lastRequestAt;
    private static HttpEngine httpEngine;
    private static File persistentCatalogCacheDirectory;
    private static File persistentCatalogCache;
    private static volatile Context appContext;
    /** Retries with the network present before a request is reported as failed. */
    private static final int MAX_NETWORK_ATTEMPTS = 8;
    /** How long a transfer waits for the headset to get its network back (for example after sleep). */
    private static final long NETWORK_WAIT_MS = 2L * 60L * 60L * 1000L;
    private static final String DOWNLOAD_MARKER = "download-complete";
    private static final String EXTRACT_MARKER = "extract-complete";
    // The catalogue refresh and the release transfer run on different threads. Each thread
    // has its own cancellation token and stage listener so one can never cancel, pause or
    // relabel the other's requests.
    private static final ThreadLocal<CancellationToken> CURRENT_TOKEN = new ThreadLocal<>();
    private static final ThreadLocal<StageListener> CURRENT_STAGE = new ThreadLocal<>();

    private static CancellationToken current() { return CURRENT_TOKEN.get(); }

    /** A failure that is worth retrying later and must not delete already downloaded parts. */
    static final class TransientIOException extends IOException {
        TransientIOException(String message) { super(message); }
    }

    static boolean isRetryableFailure(Throwable error) { return error instanceof TransientIOException; }

    static final class CancellationToken {
        private volatile boolean cancelled;
        private volatile boolean paused;
        private volatile boolean interrupted;
        private volatile boolean keepPartialFiles;
        private volatile HttpURLConnection connection;
        void cancel() { cancelled = true; disconnect(); }
        void pause() { paused = true; disconnect(); }
        /** The service is shutting down: stop quietly and keep everything so the job resumes later. */
        void interrupt() { interrupted = true; disconnect(); }
        private void disconnect() {
            HttpURLConnection c = connection;
            if (c != null) { try { c.disconnect(); } catch (RuntimeException ignored) { } }
        }
        void keepPartialFiles(boolean keep) { keepPartialFiles = keep; }
        boolean shouldKeepPartialFiles() { return keepPartialFiles; }
        boolean isCancelled() { return cancelled; }
        boolean isPaused() { return paused && !cancelled; }
        boolean isInterrupted() { return interrupted && !cancelled; }
        boolean isStopped() { return cancelled || paused || interrupted; }
        void check() throws IOException {
            if (cancelled) throw new java.io.InterruptedIOException("Download cancelled.");
            if (paused) throw new java.io.InterruptedIOException("Download paused.");
            if (interrupted) throw new java.io.InterruptedIOException("Transfer interrupted.");
        }
        void attach(HttpURLConnection c) throws IOException { check(); connection = c; }
        void detach(HttpURLConnection c) { if (connection == c) connection = null; }
    }

    interface ProgressListener {
        void onProgress(long downloaded, long total);
    }

    interface StageListener {
        void onStage(String stage);
    }

    interface CatalogListener {
        void onCatalogParsed(List<CatalogEntry> entries);
    }

    private ForgeServerClient() { }

    static synchronized void initialize(Context context) throws IOException {
        appContext = context.getApplicationContext();
        persistentCatalogCacheDirectory = new File(context.getFilesDir(), "catalog-list-cache");
        if (Build.VERSION.SDK_INT < 34 || httpEngine != null) return;
        try {
            httpEngine = new HttpEngine.Builder(context.getApplicationContext())
                    .setEnableHttp2(true)
                    .setEnableQuic(false)
                    .setUserAgent("rclone/v1.72.1")
                    .build();
        } catch (RuntimeException ex) {
            throw new IOException("The headset HTTP/2 network engine could not start.");
        }
    }

    static List<CatalogEntry> readCachedCatalog(Context context, String baseUri) {
        File cache = catalogCacheFile(new File(context.getFilesDir(), "catalog-list-cache"), baseUri);
        if (!cache.isFile() || cache.length() <= 0 || cache.length() > MAX_CATALOG_BYTES) return Collections.emptyList();
        try (FileInputStream input = new FileInputStream(cache); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16 * 1024]; int count;
            while ((count = input.read(buffer)) != -1) {
                if (output.size() + count > MAX_CATALOG_BYTES) return Collections.emptyList();
                output.write(buffer, 0, count);
            }
            return CatalogClient.parse(new String(output.toByteArray(), StandardCharsets.UTF_8));
        } catch (IOException ignored) { return Collections.emptyList(); }
    }

    static List<CatalogEntry> fetchCatalog(String baseUri, String apiKey, String password,
                                           File cacheDirectory, CatalogListener listener,
                                           ProgressListener downloadProgress, ProgressListener unpackProgress,
                                           StageListener stage) throws IOException {
        URI root = validateRoot(baseUri);
        persistentCatalogCache = catalogCacheFile(persistentCatalogCacheDirectory, baseUri);
        if (!cacheDirectory.exists() && !cacheDirectory.mkdirs()) {
            throw new IOException("Could not create the private cache folder.");
        }
        File metadata = new File(cacheDirectory, "metadata-cache.bin");
        try {
            URL metadataUrl = new URL(root.resolve("meta.7z").toString());
            if (stage != null) stage.onStage("Checking catalogue server…");
            checkMetadataHead(metadataUrl, root, apiKey);
            if (stage != null) stage.onStage("Downloading catalogue archive…");
            downloadToFile(metadataUrl, root, apiKey,
                    metadata, MAX_METADATA_ARCHIVE, downloadProgress);
            if (stage != null) stage.onStage("Unpacking catalogue metadata…");
            return readCatalog(metadata, password, cacheDirectory, listener, unpackProgress, stage);
        } finally {
            if (metadata.exists()) metadata.delete();
            File partial = new File(cacheDirectory, "metadata-cache.bin.part");
            if (partial.exists()) partial.delete();
        }
    }

    /**
     * A short description of the library file as the server has it right now (its version tag,
     * last-changed date and size), or null when the server does not say. Two equal values mean
     * nothing has changed, so the download can be skipped. Blocking; costs one tiny request.
     */
    static String catalogFingerprint(String baseUri, String apiKey) {
        HttpURLConnection connection = null;
        try {
            URI root = validateRoot(baseUri);
            connection = open(new URL(root.resolve("meta.7z").toString()), root, apiKey, "HEAD");
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) return null;
            String tag = connection.getHeaderField("ETag"), changed = connection.getHeaderField("Last-Modified");
            long length = connection.getContentLengthLong();
            if (tag == null && changed == null && length <= 0) return null;
            return tag + "|" + changed + "|" + length;
        } catch (IOException | RuntimeException ex) {
            return null;
        } finally {
            if (connection != null) { if (current() != null) current().detach(connection); connection.disconnect(); }
        }
    }

    private static void checkMetadataHead(URL url, URI root, String apiKey) throws IOException {
        HttpURLConnection connection = null;
        try {
            connection = open(url, root, apiKey, "HEAD");
            int status = connection.getResponseCode();
            Log.i(LOG_TAG, "Metadata HEAD " + status + " via system HttpEngine.");
            if (status >= 300 && status < 400) throw new IOException("The server redirected a secure request.");
            if (status < 200 || status >= 300) throw new IOException("The server returned HTTP " + status + ".");
        } finally { if (connection != null) { if (current() != null) current().detach(connection); connection.disconnect(); } }
    }

    private static List<CatalogEntry> readCatalog(File archive, String password, File cacheDirectory,
                                                  CatalogListener listener, ProgressListener progress,
                                                  StageListener stage) throws IOException {
        byte[] catalogBytes = null;
        List<CatalogEntry> parsedEntries = null;
        int seenEntries = 0;
        long extractedAssets = 0;
        File thumbnails = new File(cacheDirectory, "thumbnails");
        File notes = new File(cacheDirectory, "notes");
        if (!thumbnails.mkdirs() && !thumbnails.isDirectory()) throw new IOException("Could not create the image cache.");
        if (!notes.mkdirs() && !notes.isDirectory()) throw new IOException("Could not create the description cache.");
        try (SevenZFile sevenZ = SevenZFile.builder()
                .setFile(archive)
                .setPassword(password.toCharArray())
                .setMaxMemoryLimitKiB(256 * 1024)
                .get()) {
            long totalProgressBytes = 0;
            long plannedAssetBytes = 0;
            for (SevenZArchiveEntry declared : sevenZ.getEntries()) {
                if (declared.isDirectory() || declared.getName() == null || declared.getSize() <= 0) continue;
                if (declared.getName().toLowerCase(Locale.ROOT).endsWith("amelist.txt")) {
                    totalProgressBytes += Math.min(declared.getSize(), MAX_CATALOG_BYTES);
                } else {
                    long candidate = metadataAssetProgressSize(declared.getName(), declared);
                    if (candidate > 0 && plannedAssetBytes <= MAX_METADATA_ASSETS_TOTAL - candidate) {
                        plannedAssetBytes += candidate;
                        totalProgressBytes += candidate;
                    }
                }
            }
            if (stage != null) stage.onStage("Unpacking catalogue metadata…");
            long completedProgressBytes = 0;
            SevenZArchiveEntry entry;
            while ((entry = sevenZ.getNextEntry()) != null) {
                if (++seenEntries > 10000) throw new IOException("Metadata archive has too many entries.");
                String name = entry.getName();
                if (entry.isDirectory() || name == null) continue;
                if (name.toLowerCase(Locale.ROOT).endsWith("amelist.txt")) {
                    if (catalogBytes != null) throw new IOException("Metadata archive contains multiple catalog lists.");
                    if (entry.getSize() < 0 || entry.getSize() > MAX_CATALOG_BYTES) {
                        throw new IOException("Catalog list exceeds the safety limit.");
                    }
                    try (ByteArrayOutputStream output = new ByteArrayOutputStream((int) entry.getSize())) {
                        byte[] buffer = new byte[32 * 1024];
                        int count;
                        int total = 0;
                        while ((count = sevenZ.read(buffer, 0, buffer.length)) != -1) {
                            total += count;
                            if (total > MAX_CATALOG_BYTES) throw new IOException("Catalog list exceeds the safety limit.");
                            output.write(buffer, 0, count);
                            if (progress != null) progress.onProgress(completedProgressBytes + total, totalProgressBytes);
                        }
                        catalogBytes = output.toByteArray();
                    }
                    completedProgressBytes += catalogBytes.length;
                    parsedEntries = CatalogClient.parse(new String(catalogBytes, StandardCharsets.UTF_8));
                    cacheCatalogList(catalogBytes);
                    if (listener != null) listener.onCatalogParsed(parsedEntries);
                } else {
                    long plannedBytes = metadataAssetProgressSize(name, entry);
                    if (plannedBytes > 0 && extractedAssets <= MAX_METADATA_ASSETS_TOTAL - plannedBytes) {
                        extractMetadataAsset(sevenZ, entry, name, thumbnails, notes,
                                MAX_METADATA_ASSETS_TOTAL - extractedAssets, progress,
                                completedProgressBytes, totalProgressBytes);
                        extractedAssets += plannedBytes;
                        completedProgressBytes += plannedBytes;
                    }
                }
            }
            if (progress != null) progress.onProgress(totalProgressBytes, totalProgressBytes);
        } catch (IOException ex) {
            if (ex.getMessage() != null && ex.getMessage().toLowerCase(Locale.ROOT).contains("password")) {
                throw new IOException("Could not open the server metadata archive.");
            }
            throw ex;
        }
        if (catalogBytes == null || parsedEntries == null) throw new IOException("The server metadata did not contain a catalog list.");
        return parsedEntries;
    }

    private static long metadataAssetProgressSize(String archiveName, SevenZArchiveEntry entry) {
        if (archiveName == null || entry == null || entry.isDirectory()) return 0;
        String normalized = archiveName.replace('\\', '/');
        String lower = normalized.toLowerCase(Locale.ROOT);
        boolean image = lower.contains(".meta/thumbnails/");
        boolean note = lower.contains(".meta/notes/");
        if (!image && !note) return 0;
        int marker = lower.lastIndexOf(image ? ".meta/thumbnails/" : ".meta/notes/");
        String leaf = normalized.substring(marker + (image ? ".meta/thumbnails/" : ".meta/notes/").length());
        long size = entry.getSize();
        if (leaf.isEmpty() || leaf.contains("/") || leaf.equals(".") || leaf.equals("..") || size <= 0) return 0;
        long limit = image ? MAX_METADATA_ASSET_BYTES : 1024L * 1024L;
        if (size > limit) return 0;
        if (image && !leaf.matches("(?i)[A-Za-z0-9._-]{1,180}\\.(jpg|png)")) return 0;
        if (note && (!leaf.toLowerCase(Locale.ROOT).endsWith(".txt") || leaf.length() > 180
                || leaf.contains(":") || leaf.indexOf('\0') >= 0)) return 0;
        return size;
    }

    private static void cacheCatalogList(byte[] bytes) {
        File destination = persistentCatalogCache;
        if (destination == null || bytes == null || bytes.length > MAX_CATALOG_BYTES) return;
        if (!destination.getParentFile().exists() && !destination.getParentFile().mkdirs()) return;
        File temporary = new File(destination.getParentFile(), destination.getName() + ".part");
        try (FileOutputStream output = new FileOutputStream(temporary)) {
            output.write(bytes); output.getFD().sync();
            if (destination.exists() && !destination.delete()) { temporary.delete(); return; }
            if (!temporary.renameTo(destination)) temporary.delete();
        } catch (IOException ex) { temporary.delete(); }
    }

    private static File catalogCacheFile(File directory, String baseUri) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(baseUri.getBytes(StandardCharsets.UTF_8));
            StringBuilder name = new StringBuilder(64);
            for (byte value : digest) name.append(String.format(Locale.ROOT, "%02x", value & 0xff));
            return new File(directory, "catalog-" + name + ".txt");
        } catch (NoSuchAlgorithmException ex) { return new File(directory, "catalog-cache.txt"); }
    }

    private static long extractMetadataAsset(SevenZFile archive, SevenZArchiveEntry entry, String archiveName,
                                             File thumbnails, File notes, long remainingBudget,
                                             ProgressListener progress, long progressBase, long progressTotal) {
        String normalized = archiveName.replace('\\', '/');
        String lower = normalized.toLowerCase(Locale.ROOT);
        boolean image = lower.contains(".meta/thumbnails/");
        boolean note = lower.contains(".meta/notes/");
        if (!image && !note) return 0;
        int marker = lower.lastIndexOf(image ? ".meta/thumbnails/" : ".meta/notes/");
        String leaf = normalized.substring(marker + (image ? ".meta/thumbnails/" : ".meta/notes/").length());
        long size = entry.getSize();
        long limit = image ? MAX_METADATA_ASSET_BYTES : 1024L * 1024L;
        if (leaf.isEmpty() || leaf.contains("/") || leaf.equals(".") || leaf.equals("..")
                || size < 0 || size > limit || size > remainingBudget) return 0;
        if (image && !leaf.matches("(?i)[A-Za-z0-9._-]{1,180}\\.(jpg|png)")) return 0;
        if (note && (!leaf.toLowerCase(Locale.ROOT).endsWith(".txt") || leaf.length() > 180
                || leaf.contains(":") || leaf.indexOf('\0') >= 0)) return 0;
        File root = image ? thumbnails : notes;
        File output;
        try {
            output = new File(root, leaf).getCanonicalFile();
            if (!root.getCanonicalFile().equals(output.getParentFile())) return 0;
        } catch (IOException ex) { return 0; }
        File temporary = new File(root, leaf + ".meta-part");
        try (FileOutputStream stream = new FileOutputStream(temporary)) {
            byte[] buffer = new byte[16 * 1024];
            long written = 0;
            int count;
            while ((count = archive.read(buffer, 0, buffer.length)) != -1) {
                written += count;
                if (written > size || written > limit || written > remainingBudget) throw new IOException("Asset limit");
                stream.write(buffer, 0, count);
                if (progress != null) progress.onProgress(progressBase + written, progressTotal);
            }
            if (written != size) throw new IOException("Incomplete asset");
            Files.move(temporary.toPath(), output.toPath(), StandardCopyOption.REPLACE_EXISTING);
            return written;
        } catch (IOException ex) {
            if (temporary.exists()) temporary.delete();
            return 0;
        }
    }

    static ReleaseFiles downloadRelease(CatalogEntry entry, String baseUri, String apiKey,
                                        String password, File downloadsRoot,
                                        ProgressListener progress, ProgressListener unpackProgress,
                                        StageListener stage, CancellationToken cancellation) throws IOException {
        URI root = validateRoot(baseUri);
        CURRENT_TOKEN.set(cancellation);
        CURRENT_STAGE.set(stage);
        // The public mirror hashes the selected release name (column 1), not
        // the parent game name (column 0), to locate its archive directory.
        String hash = gameHash(entry.releaseName);
        URI releaseUri = root.resolve(hash + "/");
        File releaseDir = new File(downloadsRoot, hash);
        File archiveDir = new File(releaseDir, "parts");
        File extractedDir = new File(releaseDir, "content");
        File downloadMarker = new File(releaseDir, DOWNLOAD_MARKER);
        File extractMarker = new File(releaseDir, EXTRACT_MARKER);
        try {
        cancellation.check();
        if (!archiveDir.exists() && !archiveDir.mkdirs()) throw new IOException("Could not create the private download folder.");
        if (!extractedDir.exists() && !extractedDir.mkdirs()) throw new IOException("Could not create the private extraction folder.");

        // Already fully unpacked by an earlier run (for example before a process restart):
        // nothing to download or unpack again.
        if (extractMarker.isFile()) {
            List<File> stagedApks = findApks(extractedDir);
            stagedApks.removeIf(file -> !file.isFile() || file.length() == 0);
            if (!stagedApks.isEmpty()) return releaseFiles(stagedApks, extractedDir, releaseDir);
            extractMarker.delete();
        }

        // Every archive part was already downloaded by an earlier run: unpack without
        // needing the network at all.
        List<File> partFiles = readDownloadMarker(downloadMarker, archiveDir, hash);
        if (partFiles == null) {
            if (stage != null) stage.onStage("Checking release files…");
            List<RemoteFile> parts = listArchiveParts(releaseUri, hash, root, apiKey);
            long totalSize = 0;
            long alreadyOnDisk = 0;
            for (RemoteFile part : parts) {
                cancellation.check();
                if (part.size > MAX_SINGLE_DOWNLOAD || totalSize > MAX_SINGLE_DOWNLOAD - part.size) {
                    throw new IOException("The release archive exceeds the storage safety limit.");
                }
                totalSize += Math.max(part.size, 0);
                File finished = new File(archiveDir, part.name);
                File partial = new File(archiveDir, part.name + ".part");
                long have = finished.isFile() ? finished.length() : partial.isFile() ? partial.length() : 0;
                alreadyOnDisk += part.size > 0 ? Math.min(have, part.size) : have;
            }
            // Only the bytes still to be fetched need free space; a resumed download must
            // not be refused because its own partial files already occupy the disk.
            long stillNeeded = Math.max(0, totalSize - alreadyOnDisk);
            if (stillNeeded > 0 && stillNeeded + 128L * 1024L * 1024L > archiveDir.getUsableSpace()) {
                throw new IOException("There is not enough free headset storage for this download.");
            }

            long downloadedTotal = 0;
            if (stage != null) stage.onStage("Downloading release files…");
            final long expectedTotal = totalSize;
            partFiles = new ArrayList<>();
            for (RemoteFile part : parts) {
                cancellation.check();
                File target = new File(archiveDir, part.name);
                long existing = target.isFile() ? target.length() : 0;
                if (part.size > 0 && existing == part.size) {
                    downloadedTotal += existing;
                    partFiles.add(target);
                    if (progress != null) progress.onProgress(downloadedTotal, totalSize);
                    continue;
                }
                final long bytesFromPreviousParts = downloadedTotal;
                long offset;
                try {
                    offset = downloadToFile(part.url, root, apiKey, target, MAX_SINGLE_DOWNLOAD,
                            (bytes, ignored) -> { if (progress != null) progress.onProgress(bytesFromPreviousParts + bytes, expectedTotal); });
                } catch (IOException ex) {
                    cancellation.check();
                    throw stageFailure("downloading the release archive", ex);
                }
                downloadedTotal += offset;
                if (part.size > 0 && offset != part.size) {
                    // The finished file does not match the size the server announced, so it
                    // cannot be trusted or resumed. Drop only this part and retry later.
                    target.delete();
                    throw new TransientIOException("A release archive part did not match its expected size. Retry to download it again.");
                }
                partFiles.add(target);
            }
            writeDownloadMarker(downloadMarker, partFiles);
        } else if (progress != null) {
            progress.onProgress(1, 1);
        }

        if (stage != null) stage.onStage("Unpacking release…");
        cancellation.check();
        extractMarker.delete();
        clearDirectoryContents(extractedDir);
        extractArchive(partFiles, password, extractedDir, cancellation, unpackProgress);
        List<File> apks = findApks(extractedDir);
        if (apks.isEmpty()) throw new IOException("The downloaded release did not contain an APK.");
        ReleaseFiles found = releaseFiles(apks, extractedDir, releaseDir);
        // Written last: its presence means the content folder is complete and safe to install from.
        try (FileOutputStream done = new FileOutputStream(extractMarker)) { done.write('1'); done.getFD().sync(); }
        // The downloaded pieces are no longer needed once everything is unpacked (a retry uses the
        // unpacked copy). Keeping them meant a big game took three times its size on the headset.
        try {
            clearDirectoryContents(archiveDir);
            downloadMarker.delete();
        } catch (IOException | RuntimeException ignored) { }
        return found;
        } catch (IOException | RuntimeException | Error ex) {
            // Keep the downloaded pieces when the user paused or asked to keep them, when the
            // service is only being restarted, or when the failure was a network problem that
            // a retry can resume from. Anything else (corrupt archive, no space, user cancel)
            // clears this release's private staging as before.
            boolean keep = cancellation.isPaused() || cancellation.isInterrupted()
                    || cancellation.shouldKeepPartialFiles()
                    || (!cancellation.isCancelled() && ex instanceof TransientIOException);
            if (!keep) cleanupRelease(downloadsRoot, releaseDir);
            throw ex;
        } finally {
            CURRENT_TOKEN.remove();
            CURRENT_STAGE.remove();
        }
    }

    /** Returns the downloaded part files if the marker says the download finished and every file still matches. */
    private static List<File> readDownloadMarker(File marker, File archiveDir, String hash) {
        if (!marker.isFile() || marker.length() <= 0 || marker.length() > 1024L * 1024L) return null;
        try {
            String text = new String(Files.readAllBytes(marker.toPath()), StandardCharsets.UTF_8);
            List<File> files = new ArrayList<>();
            for (String line : text.split("\n")) {
                if (line.isEmpty()) continue;
                int tab = line.indexOf('\t');
                if (tab <= 0) return null;
                String name = line.substring(0, tab);
                long size = Long.parseLong(line.substring(tab + 1).trim());
                if (!isSafeLeaf(name) || !isArchivePartName(name, hash)) return null;
                File file = new File(archiveDir, name);
                if (!file.isFile() || size <= 0 || file.length() != size) return null;
                files.add(file);
            }
            if (files.isEmpty()) return null;
            Collections.sort(files, Comparator.comparing(File::getName));
            return files;
        } catch (IOException | RuntimeException ex) {
            return null;
        }
    }

    private static void writeDownloadMarker(File marker, List<File> partFiles) {
        StringBuilder text = new StringBuilder();
        for (File file : partFiles) text.append(file.getName()).append('\t').append(file.length()).append('\n');
        File temporary = new File(marker.getParentFile(), marker.getName() + ".tmp");
        try (FileOutputStream output = new FileOutputStream(temporary)) {
            output.write(text.toString().getBytes(StandardCharsets.UTF_8));
            output.getFD().sync();
        } catch (IOException ex) { temporary.delete(); return; }
        try { Files.move(temporary.toPath(), marker.toPath(), StandardCopyOption.REPLACE_EXISTING); }
        catch (IOException ex) { temporary.delete(); }
    }

    static void cleanupRelease(File downloadsRoot, File releaseDir) {
        if (downloadsRoot == null || releaseDir == null) return;
        try {
            String base = downloadsRoot.getCanonicalPath() + File.separator;
            String target = releaseDir.getCanonicalPath();
            if (target.startsWith(base)) deleteTree(releaseDir);
        } catch (IOException ignored) { }
    }

    /** The private staging folder name used for a release, or null if it cannot be derived. */
    static String stagingName(String releaseName) {
        if (releaseName == null || releaseName.isEmpty()) return null;
        try { return gameHash(releaseName); }
        catch (IOException | RuntimeException ex) { return null; }
    }

    static void cleanupReleaseForEntry(File downloadsRoot, CatalogEntry entry) {
        if (downloadsRoot == null || entry == null) return;
        try { cleanupRelease(downloadsRoot, new File(downloadsRoot, gameHash(entry.releaseName))); }
        catch (IOException ignored) { }
    }

    static ReleaseFiles restoreReleaseFiles(CatalogEntry entry, File downloadsRoot) throws IOException {
        if (entry == null || downloadsRoot == null) return null;
        File releaseDir = new File(downloadsRoot, gameHash(entry.releaseName)).getCanonicalFile();
        String root = downloadsRoot.getCanonicalPath() + File.separator;
        if (!releaseDir.getPath().startsWith(root)) return null;
        File content = new File(releaseDir, "content");
        if (!content.isDirectory()) return null;
        // Without the marker the content folder may be a half-finished extraction (for
        // example the APK is complete but its expansion file is still being written).
        if (!new File(releaseDir, EXTRACT_MARKER).isFile()) return null;
        List<File> apks = findApks(content);
        apks.removeIf(file -> !file.isFile() || file.length() == 0);
        if (apks.isEmpty()) return null;
        return releaseFiles(apks, content, releaseDir);
    }

    static final class ReleaseFiles {
        final List<File> apks;
        /** Loose .obb files, outside any game-data folder. */
        final List<File> obbs;
        /**
         * Game-data folders: a folder named after an app (com.example.game) holding the game's
         * data, copied whole, subfolders and every kind of file, into Android/obb/<that name>.
         */
        final List<File> dataDirs;
        final File stagingDirectory;
        ReleaseFiles(List<File> apks, List<File> obbs, File stagingDirectory) {
            this(apks, obbs, new ArrayList<>(), stagingDirectory);
        }
        ReleaseFiles(List<File> apks, List<File> obbs, List<File> dataDirs, File stagingDirectory) {
            this.apks = apks;
            this.obbs = obbs;
            this.dataDirs = dataDirs;
            this.stagingDirectory = stagingDirectory;
        }
        /** True when the release brings game data that has to be put in Android/obb. */
        boolean hasData() { return !obbs.isEmpty() || !dataDirs.isEmpty(); }
    }

    private static final Pattern PACKAGE_FOLDER = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+");

    /** The APKs plus the game data found in an unpacked release. */
    private static ReleaseFiles releaseFiles(List<File> apks, File content, File releaseDir) throws IOException {
        List<File> dataDirs = new ArrayList<>();
        collectDataDirs(content, dataDirs, 0);
        List<File> loose = new ArrayList<>();
        for (File obb : findFiles(content, ".obb")) {
            boolean inside = false;
            for (File dir : dataDirs) if (obb.getCanonicalPath().startsWith(dir.getCanonicalPath() + File.separator)) inside = true;
            if (!inside) loose.add(obb);
        }
        return new ReleaseFiles(apks, loose, dataDirs, releaseDir);
    }

    /** Folders named like an app that hold data rather than the APK itself. */
    private static void collectDataDirs(File directory, List<File> found, int depth) throws IOException {
        if (depth > 6) return;
        File[] children = directory.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (!child.isDirectory()) continue;
            if (PACKAGE_FOLDER.matcher(child.getName()).matches() && !holdsApk(child) && holdsFiles(child)) found.add(child);
            else collectDataDirs(child, found, depth + 1);
        }
    }

    private static boolean holdsApk(File directory) {
        File[] children = directory.listFiles();
        if (children == null) return false;
        for (File child : children) if (child.isFile() && child.getName().toLowerCase(Locale.ROOT).endsWith(".apk")) return true;
        return false;
    }

    private static boolean holdsFiles(File directory) {
        File[] children = directory.listFiles();
        if (children == null) return false;
        for (File child : children) if (child.isFile() || (child.isDirectory() && holdsFiles(child))) return true;
        return false;
    }

    private static List<RemoteFile> listArchiveParts(URI releaseUri, String hash, URI root,
                                                      String apiKey) throws IOException {
        byte[] htmlBytes;
        try {
            htmlBytes = requestBytes(new URL(releaseUri.toString()), root, apiKey, MAX_DIRECTORY_HTML, "GET");
        } catch (IOException ex) {
            throw stageFailure("listing the selected release archive", ex);
        }
        String html = new String(htmlBytes, StandardCharsets.UTF_8);
        Matcher matcher = HREF.matcher(html);
        List<RemoteFile> parts = new ArrayList<>();
        while (matcher.find()) {
            if (current() != null) current().check();
            String href = matcher.group(1).trim();
            if (href.isEmpty() || href.equals("../") || href.startsWith("?") || href.startsWith("#")
                    || href.endsWith("/")) continue;
            URI resolved;
            try { resolved = releaseUri.resolve(href); }
            catch (IllegalArgumentException ex) { continue; }
            if (!isSameHostHttps(resolved, root) || !resolved.getPath().startsWith(releaseUri.getPath())) continue;
            String path = resolved.getPath();
            int slash = path.lastIndexOf('/');
            String filename = Uri.decode(path.substring(slash + 1));
            if (!isSafeLeaf(filename) || !isArchivePartName(filename, hash)) continue;
            boolean duplicate = false;
            for (RemoteFile existing : parts) if (existing.name.equals(filename)) { duplicate = true; break; }
            if (!duplicate) parts.add(new RemoteFile(filename, resolved.toURL(), headSize(resolved.toURL(), root, apiKey)));
        }
        Collections.sort(parts, Comparator.comparing(file -> file.name));
        if (parts.isEmpty() || !parts.get(0).name.equals(hash + ".7z")
                && !parts.get(0).name.equals(hash + ".7z.001")) {
            throw new IOException("The selected release archive was not found on the server.");
        }
        if (parts.get(0).name.endsWith(".001")) {
            for (int i = 0; i < parts.size(); i++) {
                String expected = String.format(Locale.ROOT, "%s.7z.%03d", hash, i + 1);
                if (!parts.get(i).name.equals(expected)) throw new IOException("The release archive has a missing part.");
            }
        } else if (parts.size() != 1) {
            throw new IOException("The release server returned an unexpected archive layout.");
        }
        return parts;
    }

    private static boolean isArchivePartName(String name, String hash) {
        String prefix = hash + ".7z";
        if (name.equals(prefix)) return true;
        if (!name.startsWith(prefix + ".") || name.length() != prefix.length() + 4) return false;
        String suffix = name.substring(prefix.length() + 1);
        return suffix.matches("[0-9]{3}");
    }

    /** Size of a server file, or -1 if the server does not report one. Network trouble is retried. */
    private static long headSize(URL url, URI root, String apiKey) throws IOException {
        try {
            return withRetries("checking a file size", null, () -> headSizeOnce(url, root, apiKey));
        } catch (IOException ex) {
            if (current() != null) current().check();
            // Without a network the following download cannot work either; say so now
            // instead of treating finished parts as unknown and downloading them again.
            if (isTransientNetworkFailure(ex) || ex instanceof TransientIOException) {
                throw stageFailure("checking the release files", ex);
            }
            return -1;
        }
    }

    private static long headSizeOnce(URL url, URI root, String apiKey) throws IOException {
        HttpURLConnection connection = null;
        try {
            connection = open(url, root, apiKey, "HEAD");
            int status = connection.getResponseCode();
            if (isRetryableStatus(status)) throw new IOException("The server returned HTTP " + status + ".");
            return status >= 200 && status < 300 ? connection.getContentLengthLong() : -1;
        } finally { if (connection != null) { if (current() != null) current().detach(connection); connection.disconnect(); } }
    }

    private static boolean isRetryableStatus(int status) {
        return status == 429 || status == 500 || status == 502 || status == 503 || status == 504;
    }

    private interface NetworkCall<T> { T run() throws IOException; }

    /**
     * Runs one network request with patience suited to a headset that may be asleep:
     * it first waits for a network, retries transient failures with a growing delay,
     * and starts counting again whenever the partial file grew (so a long download on a
     * flaky link keeps going as long as it makes progress).
     */
    private static <T> T withRetries(String what, File growingFile, NetworkCall<T> call) throws IOException {
        // Only background transfers (which carry a token) are this patient. The on-screen
        // catalogue refresh keeps its short retry so the user sees an error promptly.
        final boolean transfer = current() != null;
        final int maxAttempts = transfer ? MAX_NETWORK_ATTEMPTS : 4;
        int failures = 0;
        long lastSize = growingFile != null && growingFile.isFile() ? growingFile.length() : 0;
        while (true) {
            if (transfer) awaitNetwork();
            try {
                return call.run();
            } catch (IOException ex) {
                CancellationToken token = current();
                if (token != null) token.check();
                if (!isTemporaryServerError(ex) && !isTransientNetworkFailure(ex)) throw ex;
                long size = growingFile != null && growingFile.isFile() ? growingFile.length() : 0;
                if (size > lastSize) { failures = 0; lastSize = size; }
                failures++;
                Diag.log(appContext, "Network retry " + failures + "/" + maxAttempts + " while " + what
                        + " (" + describeNetworkFailure(ex) + ").");
                if (failures >= maxAttempts) throw ex;
                pauseForRetry(failures);
            }
        }
    }

    /** Blocks (pause/cancel aware) while the headset has no usable network. */
    private static void awaitNetwork() throws IOException {
        Context context = appContext;
        if (context == null) return;
        android.net.ConnectivityManager manager = context.getSystemService(android.net.ConnectivityManager.class);
        if (manager == null || hasInternet(manager)) return;
        Diag.log(context, "No network; transfer is waiting for the connection to return.");
        StageListener stage = CURRENT_STAGE.get();
        if (stage != null) stage.onStage("Waiting for network…");
        long deadline = android.os.SystemClock.elapsedRealtime() + NETWORK_WAIT_MS;
        while (!hasInternet(manager)) {
            CancellationToken token = current();
            if (token != null) token.check();
            if (android.os.SystemClock.elapsedRealtime() > deadline) {
                throw new TransientIOException("The headset had no network connection for two hours. Downloaded parts were kept; retry when it is back online.");
            }
            try { Thread.sleep(2000L); }
            catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new java.io.InterruptedIOException("Request cancelled.");
            }
        }
        Diag.log(context, "Network is back; transfer continues.");
        if (stage != null) stage.onStage("Reconnected · continuing…");
    }

    private static boolean hasInternet(android.net.ConnectivityManager manager) {
        try {
            android.net.Network network = manager.getActiveNetwork();
            if (network == null) return false;
            android.net.NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
            return capabilities != null
                    && capabilities.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (RuntimeException ex) {
            return true;
        }
    }

    /** Exception class plus the system HTTP engine's numeric error code; never a URL or host. */
    private static String describeNetworkFailure(IOException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (Build.VERSION.SDK_INT >= 34 && cause instanceof android.net.http.NetworkException) {
                return "NetworkException code " + ((android.net.http.NetworkException) cause).getErrorCode();
            }
        }
        String message = error.getMessage();
        if (message != null && message.startsWith("The server returned HTTP ")) return message;
        return error.getClass().getSimpleName();
    }

    private static long downloadToFile(URL url, URI root, String apiKey, File target,
                                       long maximumBytes, ProgressListener progress) throws IOException {
        File partial = new File(target.getParentFile(), target.getName() + ".part");
        return withRetries("downloading a file", partial,
                () -> downloadToFileOnce(url, root, apiKey, target, maximumBytes, progress));
    }

    private static long downloadToFileOnce(URL url, URI root, String apiKey, File target,
                                           long maximumBytes, ProgressListener progress) throws IOException {
        HttpURLConnection connection = null;
        File partial = new File(target.getParentFile(), target.getName() + ".part");
        try {
            long existing = partial.isFile() ? partial.length() : 0;
            connection = open(url, root, apiKey, "GET");
            if (existing > 0) connection.setRequestProperty("Range", "bytes=" + existing + "-");
            int status = connection.getResponseCode();
            Log.i(LOG_TAG, "File GET " + status + " via system HttpEngine.");
            if (status >= 300 && status < 400) throw new IOException("The server redirected a secure request.");
            if (status == 416 && existing > 0) {
                // The saved partial file is already as long as (or longer than) the server's
                // file, so it cannot be resumed. Start this one file again.
                partial.delete();
                throw new java.net.SocketException("Partial file could not be resumed; restarting it.");
            }
            if (status != HttpURLConnection.HTTP_OK && status != HttpURLConnection.HTTP_PARTIAL) {
                throw new IOException("The server returned HTTP " + status + ".");
            }
            boolean append = status == HttpURLConnection.HTTP_PARTIAL && existing > 0;
            if (status == HttpURLConnection.HTTP_PARTIAL && existing == 0) throw new IOException("The server returned an invalid partial response.");
            if (!append) existing = 0;
            long expected = connection.getContentLengthLong();
            if (expected > maximumBytes || existing + Math.max(expected, 0) > maximumBytes) {
                throw new IOException("A server file exceeds the download safety limit.");
            }
            try (InputStream input = connection.getInputStream();
                 FileOutputStream output = new FileOutputStream(partial, append)) {
                byte[] buffer = new byte[64 * 1024];
                long done = existing;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (current() != null) current().check();
                    done += count;
                    if (done > maximumBytes) throw new IOException("A server file exceeds the download safety limit.");
                    output.write(buffer, 0, count);
                    if (progress != null) progress.onProgress(done, expected < 0 ? -1 : expected + existing);
                }
                output.getFD().sync();
                // The stream ended early (connection dropped without an error). The partial
                // file is kept, so the retry resumes from where this attempt stopped.
                if (expected >= 0 && done != expected + existing) throw new java.io.EOFException("A server file download was incomplete.");
                if (target.exists() && !target.delete()) throw new IOException("Could not replace a previous download.");
                if (!partial.renameTo(target)) throw new IOException("Could not finalize a downloaded file.");
                return done;
            }
        } finally { if (connection != null) { if (current() != null) current().detach(connection); connection.disconnect(); } }
    }

    private static byte[] requestBytes(URL url, URI root, String apiKey, int limit, String method) throws IOException {
        return withRetries("requesting server data", null, () -> requestBytesOnce(url, root, apiKey, limit, method));
    }

    private static byte[] requestBytesOnce(URL url, URI root, String apiKey, int limit, String method) throws IOException {
        HttpURLConnection connection = null;
        try {
            connection = open(url, root, apiKey, method);
            int status = connection.getResponseCode();
            if (status >= 300 && status < 400) throw new IOException("The server redirected a secure request.");
            if (status < 200 || status >= 300) throw new IOException("The server returned HTTP " + status + ".");
            if (connection.getContentLengthLong() > limit) throw new IOException("Server response exceeds the safety limit.");
            try (InputStream input = connection.getInputStream(); ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int total = 0;
                int count;
                while ((count = input.read(buffer)) != -1) {
                    if (current() != null) current().check();
                    total += count;
                    if (total > limit) throw new IOException("Server response exceeds the safety limit.");
                    output.write(buffer, 0, count);
                }
                return output.toByteArray();
            }
        } finally { if (connection != null) { if (current() != null) current().detach(connection); connection.disconnect(); } }
    }

    private static HttpURLConnection open(URL url, URI root, String apiKey, String method) throws IOException {
        if (current() != null) current().check();
        URI candidate;
        try { candidate = url.toURI(); }
        catch (java.net.URISyntaxException ex) { throw new IOException("The server supplied an unsafe URL."); }
        if (!isSameHostHttps(candidate, root)) throw new IOException("The server supplied an unsafe URL.");
        throttleRequests();
        HttpURLConnection connection;
        if (Build.VERSION.SDK_INT >= 34) {
            if (httpEngine == null) throw new IOException("The headset HTTP/2 network engine is not initialized.");
            try { connection = (HttpURLConnection) httpEngine.openConnection(url); }
            catch (ClassCastException ex) { throw new IOException("The headset HTTP/2 engine returned an invalid connection."); }
        } else {
            connection = (HttpURLConnection) url.openConnection();
        }
        connection.setRequestMethod(method);
        connection.setConnectTimeout(20000);
        connection.setReadTimeout(120000);
        connection.setInstanceFollowRedirects(false);
        if (apiKey != null && !apiKey.isEmpty()) connection.setRequestProperty("X-API-Key", apiKey);
        connection.setRequestProperty("User-Agent", "rclone/v1.72.1");
        if (current() != null) current().attach(connection);
        return connection;
    }

    private static synchronized void throttleRequests() throws IOException {
        long now = System.currentTimeMillis();
        long wait = 1100L - (now - lastRequestAt);
        if (wait > 0) {
            try { Thread.sleep(wait); }
            catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new java.io.InterruptedIOException("Request cancelled.");
            }
        }
        lastRequestAt = System.currentTimeMillis();
    }

    private static boolean isTemporaryServerError(IOException error) {
        String message = error.getMessage();
        return message != null && (message.contains("HTTP 429") || message.contains("HTTP 500")
                || message.contains("HTTP 502") || message.contains("HTTP 503")
                || message.contains("HTTP 504"));
    }

    private static boolean isTransientNetworkFailure(IOException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            String name = cause.getClass().getSimpleName();
            if (name.contains("NetworkException") || name.contains("NetworkExeption")
                    || cause instanceof java.net.SocketTimeoutException
                    || cause instanceof java.net.SocketException
                    || cause instanceof java.net.UnknownHostException
                    || cause instanceof java.net.ProtocolException
                    || cause instanceof javax.net.ssl.SSLException
                    || cause instanceof java.io.EOFException) return true;
        }
        return false;
    }

    private static IOException stageFailure(String stage, IOException cause) {
        if (cause instanceof TransientIOException) return cause;
        String message = cause.getMessage();
        Matcher status = message == null ? null : Pattern.compile("HTTP ([0-9]{3})").matcher(message);
        if (status != null && status.find()) {
            String text = "The server returned HTTP " + status.group(1) + " while " + stage + ".";
            return isTemporaryServerError(cause)
                    ? new TransientIOException(text + " Downloaded parts were kept; retry later.")
                    : new IOException(text);
        }
        if (isTransientNetworkFailure(cause)) {
            return new TransientIOException("A network failure continued after several retries while " + stage
                    + ". Downloaded parts were kept; check the connection and retry.");
        }
        return new IOException("Could not complete " + stage + " (" + cause.getClass().getSimpleName() + ").");
    }

    /** Waits 2, 4, 8, 16, 32 and then 60 seconds between attempts; pause/cancel end the wait within a second. */
    private static void pauseForRetry(int failures) throws IOException {
        long total = Math.min(60000L, 2000L << Math.min(5, Math.max(0, failures - 1)));
        long waited = 0;
        while (waited < total) {
            if (current() != null) current().check();
            try { Thread.sleep(500L); }
            catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new java.io.InterruptedIOException("Request cancelled.");
            }
            waited += 500L;
        }
    }

    private static void extractArchive(List<File> files,
                                       String password, File destination, CancellationToken cancellation,
                                       ProgressListener progress) throws IOException {
        List<SeekableByteChannel> channels = new ArrayList<>();
        try {
            for (File file : files) channels.add(java.nio.channels.FileChannel.open(file.toPath(), java.nio.file.StandardOpenOption.READ));
            try (SeekableByteChannel combined = MultiReadOnlySeekableByteChannel.forSeekableByteChannels(
                        channels.toArray(new SeekableByteChannel[0]));
                 SevenZFile archive = SevenZFile.builder()
                        .setSeekableByteChannel(combined)
                        .setPassword(password.toCharArray())
                        .setMaxMemoryLimitKiB(256 * 1024)
                        .get()) {
                long totalUnpacked = 0;
                int declaredEntries = 0;
                for (SevenZArchiveEntry declared : archive.getEntries()) {
                    if (++declaredEntries > 100000) throw new IOException("Release archive has too many entries.");
                    long declaredSize = declared.getSize();
                    if (!declared.isDirectory() && declaredSize > 0) {
                        if (declaredSize > MAX_SINGLE_DOWNLOAD || totalUnpacked > MAX_SINGLE_DOWNLOAD - declaredSize)
                            throw new IOException("Release contents exceed the app's 80 GiB safety limit.");
                        totalUnpacked += declaredSize;
                    }
                }
                SevenZArchiveEntry entry;
                long extracted = 0;
                int countEntries = 0;
                while ((entry = archive.getNextEntry()) != null) {
                    cancellation.check();
                    if (++countEntries > 100000) throw new IOException("Release archive has too many entries.");
                    File output = safeArchiveTarget(destination, entry.getName());
                    if (entry.isDirectory()) {
                        if (!output.exists() && !output.mkdirs()) throw new IOException("Could not create an extracted folder.");
                        continue;
                    }
                    File parent = output.getParentFile();
                    if (!parent.exists() && !parent.mkdirs()) throw new IOException("Could not create an extracted folder.");
                    long size = entry.getSize();
                    long remaining = Math.max(0, parent.getUsableSpace() - 64L * 1024L * 1024L);
                    if (size < 0) throw new IOException("Release archive contains a file with an unknown size.");
                    if (size > MAX_SINGLE_DOWNLOAD || extracted > MAX_SINGLE_DOWNLOAD - size) {
                        throw new IOException("Release contents exceed the app's 80 GiB safety limit.");
                    }
                    if (size > remaining) {
                        throw new IOException("Not enough free Quest storage to extract this release. Free up storage and try again.");
                    }
                    try (FileOutputStream stream = new FileOutputStream(output)) {
                        byte[] buffer = new byte[64 * 1024];
                        long written = 0;
                        int read;
                        while ((read = archive.read(buffer, 0, buffer.length)) != -1) {
                            cancellation.check();
                            written += read;
                            if (written > size || written > remaining) throw new IOException("Release archive entry exceeded its declared size.");
                            stream.write(buffer, 0, read);
                            if (progress != null) progress.onProgress(extracted + written, totalUnpacked);
                        }
                        if (written != size) throw new IOException("Release archive entry was incomplete.");
                        stream.getFD().sync();
                        extracted += written;
                    }
                }
                if (progress != null) progress.onProgress(extracted, totalUnpacked);
            }
        } catch (IOException ex) {
            if (ex.getMessage() != null && ex.getMessage().toLowerCase(Locale.ROOT).contains("password")) {
                throw new IOException("Could not open the release archive.");
            }
            throw ex;
        } finally {
            for (SeekableByteChannel channel : channels) try { channel.close(); } catch (IOException ignored) { }
        }
    }

    private static File safeArchiveTarget(File root, String archiveName) throws IOException {
        if (archiveName == null || archiveName.isEmpty() || archiveName.startsWith("/")
                || archiveName.startsWith("\\") || archiveName.contains("\\") || archiveName.contains(":")
                || archiveName.indexOf('\0') >= 0) throw new IOException("Release archive contains an unsafe path.");
        for (String segment : archiveName.split("/", -1)) {
            if (segment.isEmpty() || segment.equals(".") || segment.equals("..")) {
                throw new IOException("Release archive contains an unsafe path.");
            }
            if (!isSafeLeaf(segment)) throw new IOException("Release archive contains an unsafe file name.");
        }
        File target = new File(root, archiveName);
        String base = root.getCanonicalPath() + File.separator;
        if (!target.getCanonicalPath().startsWith(base)) throw new IOException("Release archive path escaped its download folder.");
        return target;
    }

    private static List<File> findApks(File root) throws IOException {
        List<File> found = new ArrayList<>();
        collectApks(root, found, 0);
        Collections.sort(found, Comparator.comparing(File::getName));
        return found;
    }

    private static List<File> findFiles(File root, String suffix) throws IOException {
        List<File> found = new ArrayList<>();
        collectFiles(root, suffix, found, 0);
        if (found.size() > 50) throw new IOException("Downloaded release contains too many data files.");
        return found;
    }

    private static void collectFiles(File directory, String suffix, List<File> found, int depth) throws IOException {
        if (depth > 30) throw new IOException("Downloaded release folder is nested too deeply.");
        File[] children = directory.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isDirectory()) collectFiles(child, suffix, found, depth + 1);
            else if (child.isFile() && child.getName().toLowerCase(Locale.ROOT).endsWith(suffix)) found.add(child);
        }
    }

    private static void deleteTree(File file) {
        if (!file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        file.delete();
    }

    private static void clearDirectoryContents(File directory) throws IOException {
        File[] children = directory.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (!child.delete()) {
                deleteTree(child);
                if (child.exists()) throw new IOException("Could not clear old extracted files before unpacking.");
            }
        }
    }

    private static void collectApks(File directory, List<File> found, int depth) throws IOException {
        if (depth > 30) throw new IOException("Downloaded release folder is nested too deeply.");
        File[] children = directory.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.isDirectory()) collectApks(child, found, depth + 1);
            else if (child.isFile() && child.getName().toLowerCase(Locale.ROOT).endsWith(".apk")) {
                if (found.size() >= 50) throw new IOException("Downloaded release contains too many APK files.");
                found.add(child);
            }
        }
    }

    private static URI validateRoot(String value) throws IOException {
        try {
            URI uri = URI.create(value).normalize();
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                    || uri.getUserInfo() != null || uri.getQuery() != null || uri.getFragment() != null) {
                throw new IOException("The saved server address is invalid.");
            }
            String path = uri.getPath();
            return URI.create(uri.getScheme() + "://" + uri.getRawAuthority()
                    + (path == null || path.isEmpty() ? "/" : path.endsWith("/") ? path : path + "/"));
        } catch (IllegalArgumentException ex) { throw new IOException("The saved server address is invalid."); }
    }

    private static boolean isSameHostHttps(URI candidate, URI root) {
        return "https".equalsIgnoreCase(candidate.getScheme()) && candidate.getHost() != null
                && candidate.getHost().equalsIgnoreCase(root.getHost())
                && candidate.getUserInfo() == null && candidate.getPort() == root.getPort();
    }

    private static boolean isSafeLeaf(String name) {
        if (name == null || name.isEmpty() || name.equals(".") || name.equals("..") || name.contains("..")
                || name.contains("/") || name.contains("\\") || name.contains(":")) return false;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (Character.isISOControl(c) || "<>\"|?*".indexOf(c) >= 0) return false;
        }
        return true;
    }

    private static String gameHash(String gameName) throws IOException {
        try {
            byte[] hash = MessageDigest.getInstance("MD5").digest((gameName + "\n").getBytes(StandardCharsets.UTF_8));
            StringBuilder output = new StringBuilder(32);
            for (byte value : hash) output.append(String.format(Locale.ROOT, "%02x", value & 0xff));
            return output.toString();
        } catch (NoSuchAlgorithmException ex) { throw new IOException("Hash support is unavailable."); }
    }

    private static final class RemoteFile {
        final String name;
        final URL url;
        final long size;
        RemoteFile(String name, URL url, long size) { this.name = name; this.url = url; this.size = size; }
    }
}
