package com.aetherforge.app;

import java.util.Locale;

final class CatalogEntry {
    final String gameName;
    final String releaseName;
    final String packageName;
    final String versionCode;
    final String updatedAt;
    final String sizeMb;
    final String popularity;
    final String releasePath;

    CatalogEntry(String[] fields) {
        gameName = field(fields, 0);
        releaseName = field(fields, 1);
        packageName = field(fields, 2);
        versionCode = field(fields, 3);
        updatedAt = field(fields, 4);
        sizeMb = field(fields, 5);
        popularity = field(fields, 6);
        // Retain the original field slot for the unused direct-APK helper; the
        // active release download path is based on releaseName.
        releasePath = field(fields, 4);
    }

    boolean matches(String query) {
        if (query == null || query.isEmpty()) return true;
        String searchable = (gameName + " " + releaseName + " " + packageName + " "
                + versionCode + " " + updatedAt).toLowerCase(Locale.ROOT);
        return searchable.contains(query.toLowerCase(Locale.ROOT));
    }

    boolean isAdultContent() {
        return gameName.toLowerCase(Locale.ROOT).contains("(18+)")
                || releaseName.toLowerCase(Locale.ROOT).contains("(18+)");
    }

    long versionNumber() {
        try { return Long.parseLong(versionCode.replaceFirst("^[vV]", "").trim()); }
        catch (RuntimeException ignored) { return 0L; }
    }

    double popularityScore() {
        try { return Double.parseDouble(popularity.trim()); }
        catch (RuntimeException ignored) { return 0d; }
    }

    double sizeInMb() {
        try { return Double.parseDouble(sizeMb.trim()); }
        catch (RuntimeException ignored) { return -1d; }
    }

    private static String field(String[] values, int index) {
        return index < values.length ? values[index].trim() : "";
    }
}
