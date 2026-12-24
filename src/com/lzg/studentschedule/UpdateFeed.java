package com.lzg.studentschedule;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-logic helpers for the GitHub Releases update check (v1.21).
 *
 * <p>The check used to hit {@code api.github.com}, whose unauthenticated
 * quota is 60 requests/hour/IP — easily exhausted on shared campus/NAT
 * IPs, which surfaced to the user as "GitHub 接口限流". The primary
 * channel is now the public Atom feed
 * ({@code github.com/<owner>/<repo>/releases.atom}), which is not
 * rate-limited the same way; the API remains only as a silent fallback.
 *
 * <p>No Android dependencies, so the desktop unit tests can compile
 * this file directly.
 */
public final class UpdateFeed {
    private UpdateFeed() {}

    public static final String REPO = "Stansteria/Nylon-Ease";
    public static final String ATOM_URL =
            "https://github.com/" + REPO + "/releases.atom";
    public static final String API_LATEST_URL =
            "https://api.github.com/repos/" + REPO + "/releases/latest";

    /** One release entry parsed from the Atom feed. */
    public static final class Entry {
        public String tag = "";        // e.g. "v1.20"
        public String version = "";    // e.g. "1.20"
        public String notes = "";      // plain-text release notes
    }

    // Entry id: <id>tag:github.com,2008:Repository/123456/v1.20</id>
    private static final Pattern ENTRY_ID = Pattern.compile(
            "Repository/\\d+/(v?\\d+\\.\\d+(?:\\.\\d+)?)</id>");
    // Fallback: alternate link .../releases/tag/v1.20
    private static final Pattern TAG_LINK = Pattern.compile(
            "/releases/tag/(v?\\d+\\.\\d+(?:\\.\\d+)?)[\"<]");
    private static final Pattern CONTENT = Pattern.compile(
            "<content[^>]*>(.*?)</content>", Pattern.DOTALL);

    /**
     * Pick the release to offer from an Atom feed body: the formal
     * (x&gt;=1) entry with the largest y; if the feed has no formal
     * entry, the first (newest) entry, so the UI can still say
     * "already latest". Returns null when nothing parses.
     */
    public static Entry parseAtom(String xml) {
        if (xml == null || xml.isEmpty()) return null;
        Entry bestFormal = null;
        Entry first = null;
        String[] chunks = xml.split("<entry>");
        for (int i = 1; i < chunks.length; i++) {
            Entry e = parseEntry(chunks[i]);
            if (e == null) continue;
            if (first == null) first = e;
            int[] xy = parseXY(e.version);
            if (xy[0] >= 1 && (bestFormal == null
                    || xy[1] > parseXY(bestFormal.version)[1])) {
                bestFormal = e;
            }
        }
        if (bestFormal != null) return bestFormal;
        if (first != null) return first;
        // No <entry> structure (truncated feed?): last-ditch tag scan.
        Matcher m = TAG_LINK.matcher(xml);
        if (m.find()) {
            Entry e = new Entry();
            e.tag = m.group(1);
            e.version = stripV(e.tag);
            return e;
        }
        return null;
    }

    private static Entry parseEntry(String chunk) {
        Matcher m = ENTRY_ID.matcher(chunk);
        if (!m.find()) {
            m = TAG_LINK.matcher(chunk);
            if (!m.find()) return null;
        }
        Entry e = new Entry();
        e.tag = m.group(1);
        e.version = stripV(e.tag);
        Matcher c = CONTENT.matcher(chunk);
        if (c.find()) e.notes = htmlToText(c.group(1));
        return e;
    }

    private static String stripV(String tag) {
        return tag.startsWith("v") || tag.startsWith("V")
                ? tag.substring(1) : tag;
    }

    /** Asset URL following the project's naming rule. */
    public static String apkUrlFor(String version) {
        String v = stripV(version == null ? "" : version.trim());
        return "https://github.com/" + REPO + "/releases/download/v" + v
                + "/nylon-ease-" + v + "-debug.apk";
    }

    /** Parse "x.y" (tolerates v-prefix / (beta) suffix). */
    public static int[] parseXY(String v) {
        if (v == null) return new int[]{0, 0};
        Matcher m = Pattern.compile("(\\d+)\\.(\\d+)").matcher(v);
        if (!m.find()) return new int[]{0, 0};
        return new int[]{Integer.parseInt(m.group(1)),
                Integer.parseInt(m.group(2))};
    }

    /**
     * Version rule: x.y, x=0 beta / x=1 formal, y increments every
     * build and is shared. Updates are pushed only for formal
     * releases (x&gt;=1) whose y is greater than the installed y —
     * a beta tag never prompts.
     */
    public static boolean isFormalUpdate(String remote, String current) {
        int[] r = parseXY(remote);
        int[] c = parseXY(current);
        return r[0] >= 1 && r[1] > c[1];
    }

    /** Atom content is HTML-escaped markup; flatten to readable text. */
    static String htmlToText(String html) {
        if (html == null) return "";
        String s = html;
        // Unescape first so escaped tags become real tags to strip.
        s = s.replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'")
                .replace("&apos;", "'");
        s = s.replaceAll("(?i)<br\\s*/?>", "\n");
        s = s.replaceAll("(?i)</(p|li|h\\d|div)>", "\n");
        s = s.replaceAll("(?i)<li[^>]*>", "• ");
        s = s.replaceAll("<[^>]+>", "");
        s = s.replace("&amp;", "&").replace("&nbsp;", " ");
        s = s.replaceAll("[ \\t]+", " ");
        s = s.replaceAll("\\n{3,}", "\n\n");
        return s.trim();
    }
}
