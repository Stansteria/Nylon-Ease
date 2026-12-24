import com.lzg.studentschedule.UpdateFeed;

/** Desktop unit tests for the Atom-feed update check (v1.21). */
public class UpdateFeedTest {
    private static int passed = 0, failed = 0;

    private static void check(String name, boolean cond) {
        if (cond) { passed++; }
        else { failed++; System.out.println("FAIL: " + name); }
    }

    private static String entry(String tag, String title, String content) {
        return "<entry><id>tag:github.com,2008:Repository/1509858931/"
                + tag + "</id><updated>2026-12-24T17:37:18Z</updated>"
                + "<link rel=\"alternate\" type=\"text/html\" href=\""
                + "https://github.com/Stansteria/Nylon-Ease/releases/tag/"
                + tag + "\"/><title>" + title + "</title>"
                + "<content type=\"html\">" + content + "</content>"
                + "<author><name>Stansteria</name></author></entry>";
    }

    public static void main(String[] args) {
        String feed = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<feed xmlns=\"http://www.w3.org/2005/Atom\">"
                + "<id>tag:github.com,2008:https://github.com/Stansteria/"
                + "Nylon-Ease/releases</id><title>Release notes</title>"
                + entry("v1.20", "Nylon Ease 1.20",
                        "&lt;ul&gt;&lt;li&gt;统计上报强化&lt;/li&gt;"
                                + "&lt;li&gt;需 Android 14+&lt;/li&gt;&lt;/ul&gt;")
                + entry("v1.19", "Nylon Ease 1.19",
                        "&lt;p&gt;首个正式版。&lt;/p&gt;")
                + "</feed>";

        UpdateFeed.Entry e = UpdateFeed.parseAtom(feed);
        check("atom parses", e != null);
        check("latest formal tag", e != null && "v1.20".equals(e.tag));
        check("version stripped", e != null && "1.20".equals(e.version));
        check("notes flattened", e != null
                && e.notes.contains("统计上报强化")
                && !e.notes.contains("<li>"));
        check("apk url rule", UpdateFeed.apkUrlFor("1.20").equals(
                "https://github.com/Stansteria/Nylon-Ease/releases/"
                        + "download/v1.20/nylon-ease-1.20-debug.apk"));
        check("apk url tolerates v", UpdateFeed.apkUrlFor("v1.21")
                .contains("/v1.21/nylon-ease-1.21-debug.apk"));

        // Beta on top must not shadow the newest formal release.
        String betaFeed = "<feed>"
                + entry("v0.22", "Nylon Ease 0.22(beta)", "beta")
                + entry("v1.20", "Nylon Ease 1.20", "formal")
                + entry("v1.19", "Nylon Ease 1.19", "older")
                + "</feed>";
        UpdateFeed.Entry b = UpdateFeed.parseAtom(betaFeed);
        check("beta skipped for formal", b != null
                && "1.20".equals(b.version));

        // Out-of-order formal entries: largest y wins.
        String shuffled = "<feed>"
                + entry("v1.19", "a", "x")
                + entry("v1.21", "b", "y")
                + "</feed>";
        check("largest y wins", "1.21".equals(
                UpdateFeed.parseAtom(shuffled).version));

        // Beta-only feed returns newest entry (UI says already latest).
        String betaOnly = "<feed>"
                + entry("v0.18", "beta", "x") + "</feed>";
        check("beta-only returns entry", "0.18".equals(
                UpdateFeed.parseAtom(betaOnly).version));

        check("empty feed null", UpdateFeed.parseAtom("") == null);
        check("garbage null", UpdateFeed.parseAtom("hello") == null);
        check("null feed null", UpdateFeed.parseAtom(null) == null);

        // Version rule unchanged.
        check("formal newer prompts",
                UpdateFeed.isFormalUpdate("1.21", "1.20"));
        check("same version no prompt",
                !UpdateFeed.isFormalUpdate("1.20", "1.20"));
        check("beta never prompts",
                !UpdateFeed.isFormalUpdate("0.22", "1.20"));
        check("formal over beta prompts",
                UpdateFeed.isFormalUpdate("1.19", "0.18(beta)"));

        System.out.println("UpdateFeedTest: " + passed + " passed, "
                + failed + " failed");
        if (failed > 0) System.exit(1);
        System.out.println("ALL UPDATE FEED TESTS PASSED");
    }
}
