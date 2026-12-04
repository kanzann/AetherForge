package com.aetherforge.app;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class CatalogClient {
    private static final int MAX_CATALOG_BYTES = 8 * 1024 * 1024;

    private CatalogClient() { }

    static List<CatalogEntry> fetch(String catalogUrl, String apiKey) throws IOException {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(catalogUrl).openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "text/plain, */*");
            if (apiKey != null && !apiKey.isEmpty()) connection.setRequestProperty("X-API-Key", apiKey);

            int responseCode = connection.getResponseCode();
            if (responseCode >= 300 && responseCode < 400) {
                throw new IOException("The server redirected the request; use its final HTTPS URL.");
            }
            if (responseCode < 200 || responseCode >= 300) {
                throw new IOException("The server returned HTTP " + responseCode + ".");
            }
            int contentLength = connection.getContentLength();
            if (contentLength > MAX_CATALOG_BYTES) {
                throw new IOException("The catalog is larger than the 8 MB safety limit.");
            }

            byte[] body = readLimited(connection.getInputStream());
            return parse(new String(body, StandardCharsets.UTF_8));
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static byte[] readLimited(InputStream stream) throws IOException {
        try (InputStream input = stream; ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int total = 0;
            int count;
            while ((count = input.read(buffer)) != -1) {
                total += count;
                if (total > MAX_CATALOG_BYTES) {
                    throw new IOException("The catalog is larger than the 8 MB safety limit.");
                }
                output.write(buffer, 0, count);
            }
            return output.toByteArray();
        }
    }

    static List<CatalogEntry> parse(String content) throws IOException {
        List<CatalogEntry> entries = new ArrayList<>();
        boolean skippedHeader = false;
        try (BufferedReader reader = new BufferedReader(new StringReader(content))) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null) {
                lineNumber++;
                if (lineNumber == 1 && line.startsWith("\uFEFF")) line = line.substring(1);
                if (line.trim().isEmpty()) continue;
                if (!skippedHeader) {
                    skippedHeader = true;
                    continue;
                }
                String[] fields = line.split(";", -1);
                if (fields.length < 2) continue;
                CatalogEntry entry = new CatalogEntry(fields);
                if (!entry.gameName.isEmpty() && !entry.releaseName.isEmpty()) {
                    entries.add(entry);
                }
            }
        }
        if (!skippedHeader) throw new IOException("The catalog is empty.");
        return entries;
    }

    static String safeError(Exception error) {
        if (error == null || error.getMessage() == null || error.getMessage().trim().isEmpty()) {
            return "check the URL and network connection.";
        }
        String message = error.getMessage();
        if (message.contains("api_key") || message.contains("X-API-Key")) {
            return "the server rejected the connection.";
        }
        return message;
    }
}
