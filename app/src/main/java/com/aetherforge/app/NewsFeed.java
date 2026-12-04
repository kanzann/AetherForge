package com.aetherforge.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * News posts (official builds only, see Extras). Each post is a block of lines:
 *
 *   NEWS
 *   id=7                         stays "the same announcement" when its text is edited
 *   title.en= / text.en=         English
 *   title.ar= / text.ar=         Arabic (title= / text= work for both)
 *   apk=https://...              adds an Install button
 *   link=https://...             adds a button that opens a web page
 *   obb=https://...              game data: downloaded straight into Android/obb/<package>
 *   package=com.example.game     which game the obb= data belongs to (needed with obb=).
 *                                A .zip is unpacked there; any other file is saved as it is.
 *                                With apk= too, one button gets the data, then installs.
 *   pin=yes                      kept at the top, marked as pinned
 *   important=yes                always shown, until the reader presses "Got it"
 *   to=AF-7K3Q, AF-2M9X          only these headsets
 *   until=2026-12-31             not shown after this day
 *   minversion=1.1               only for this app version or newer
 *   END
 *
 * "\n" inside a text means a new line. Plain Java: no Android types, so it can be tested anywhere.
 */
final class NewsFeed {
    static final class Item {
        String id = "";
        String titleEn = "", textEn = "", titleAr = "", textAr = "";
        String apk = "", link = "", obb = "", pkg = "";
        boolean pin, important;
        List<String> to = new ArrayList<>();
        String until = "", minVersion = "";
        int order;

        /** What identifies this announcement for "already read": its id, or else its content. */
        String key() {
            if (!id.isEmpty()) return "id:" + id;
            return "h:" + Integer.toHexString((titleEn + "|" + textEn + "|" + titleAr + "|" + textAr + "|" + apk + "|" + link
                    + (obb.isEmpty() ? "" : "|" + obb + "|" + pkg)).hashCode());
        }

        String title(boolean arabic) { return pick(arabic ? titleAr : titleEn, arabic ? titleEn : titleAr); }
        String text(boolean arabic) { return pick(arabic ? textAr : textEn, arabic ? textEn : textAr); }

        /** Game data to download, with the game it belongs to. */
        boolean hasData() { return !obb.isEmpty() && !pkg.isEmpty(); }

        private static String pick(String first, String second) { return first.isEmpty() ? second : first; }
    }

    private NewsFeed() { }

    /** Reads every NEWS…END block from the page's plain text, in page order. */
    static List<Item> parse(String text) {
        List<Item> items = new ArrayList<>();
        String[] lines = text.replace("\r", "").split("\n");
        Item current = null;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.equals("NEWS")) { current = new Item(); current.order = items.size(); continue; }
            if (current == null) continue;
            if (line.equals("END")) {
                if (!(current.titleEn + current.titleAr + current.textEn + current.textAr + current.apk + current.link + current.obb).isEmpty()) items.add(current);
                current = null;
                continue;
            }
            int split = line.indexOf('=');
            if (split <= 0) continue;
            String key = line.substring(0, split).trim().toLowerCase(Locale.ROOT);
            String value = line.substring(split + 1).trim();
            String words = value.replace("\\n", "\n");
            switch (key) {
                case "id": current.id = value; break;
                case "title": current.titleEn = words; current.titleAr = current.titleAr.isEmpty() ? words : current.titleAr; break;
                case "text": current.textEn = words; current.textAr = current.textAr.isEmpty() ? words : current.textAr; break;
                case "title.en": current.titleEn = words; break;
                case "text.en": current.textEn = words; break;
                case "title.ar": current.titleAr = words; break;
                case "text.ar": current.textAr = words; break;
                case "apk": if (value.startsWith("https://")) current.apk = value; break;
                case "link": if (value.startsWith("https://")) current.link = value; break;
                case "obb": if (value.startsWith("https://")) current.obb = value; break;
                case "package": if (value.matches("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")) current.pkg = value; break;
                case "pin": current.pin = yes(value); break;
                case "important": current.important = yes(value); break;
                case "to":
                    for (String code : value.split("[,\\s]+")) if (!code.isEmpty()) current.to.add(code.trim().toUpperCase(Locale.ROOT));
                    break;
                case "until": current.until = value; break;
                case "minversion": current.minVersion = value; break;
                default:
            }
        }
        return items;
    }

    private static boolean yes(String value) {
        return Arrays.asList("yes", "true", "1", "on").contains(value.trim().toLowerCase(Locale.ROOT));
    }

    /**
     * What this headset should see: meant for it, not expired, right app version. Pinned
     * ones first, then page order (newest at the top of the page). The 20 newest are kept,
     * plus every important one.
     */
    static List<Item> forHeadset(List<Item> all, String headsetCode, String today, String appVersion) {
        List<Item> keep = new ArrayList<>();
        for (Item item : all) {
            if (!item.to.isEmpty() && !item.to.contains(headsetCode.toUpperCase(Locale.ROOT))) continue;
            if (item.until.matches("\\d{4}-\\d{2}-\\d{2}") && today.compareTo(item.until) > 0) continue;
            if (!item.minVersion.isEmpty() && Updater.isNewer(item.minVersion, appVersion)) continue;
            keep.add(item);
        }
        List<Item> limited = new ArrayList<>();
        for (Item item : keep) if (item.important || limited.size() < 20) limited.add(item);
        limited.sort((a, b) -> a.pin != b.pin ? (a.pin ? -1 : 1) : Integer.compare(a.order, b.order));
        return limited;
    }
}
