import com.lzg.studentschedule.ImportReplacer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Simulates the import-replace ordering with a fake store. */
public class ImportReplaceTest {
    static int passed = 0;

    static void check(boolean cond, String name) {
        if (!cond) throw new AssertionError("FAIL: " + name);
        passed++;
        System.out.println("ok - " + name);
    }

    static class FakeStore implements ImportReplacer.Ops<String> {
        final List<String> log = new ArrayList<>();
        int failAt = -1; // insert index that returns -1
        int inserts = 0;

        public long insert(String item) {
            log.add("insert:" + item);
            if (inserts++ == failAt) return -1;
            return 100 + inserts;
        }

        public int deleteOldImported(List<Long> keepIds) {
            log.add("deleteOld keep=" + keepIds);
            return 3;
        }
    }

    public static void main(String[] args) {
        // Success: all inserts happen before the old-import delete,
        // and the delete keeps exactly the new row ids.
        FakeStore ok = new FakeStore();
        int n = ImportReplacer.replace(Arrays.asList("A", "B", "C"), ok);
        check(n == 3, "success returns count");
        check(ok.log.size() == 4
                && ok.log.get(3).startsWith("deleteOld"),
                "delete old runs last, after all inserts");
        check(ok.log.get(3).contains("101")
                && ok.log.get(3).contains("103"),
                "delete keeps new ids");

        // Insert failure midway: delete must never run, so the old
        // timetable is not cleared (caller transaction rolls back).
        FakeStore bad = new FakeStore();
        bad.failAt = 1;
        boolean threw = false;
        try {
            ImportReplacer.replace(Arrays.asList("A", "B", "C"), bad);
        } catch (IllegalStateException e) {
            threw = true;
        }
        check(threw, "insert failure throws");
        check(bad.log.stream().noneMatch(s -> s.startsWith("deleteOld")),
                "insert failure never deletes old timetable");

        // Empty selection: rejected before touching the store.
        FakeStore empty = new FakeStore();
        threw = false;
        try {
            ImportReplacer.replace(new ArrayList<String>(), empty);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check(threw && empty.log.isEmpty(),
                "empty import rejected, store untouched");

        // Append mode: inserts only, never deletes old courses.
        FakeStore app = new FakeStore();
        int an = ImportReplacer.append(Arrays.asList("D", "E"), app);
        check(an == 2, "append returns count");
        check(app.log.size() == 2
                && app.log.stream().noneMatch(s -> s.startsWith("deleteOld")),
                "append never deletes old timetable");

        // Append insert failure throws (caller rolls back).
        FakeStore appBad = new FakeStore();
        appBad.failAt = 0;
        threw = false;
        try {
            ImportReplacer.append(Arrays.asList("D"), appBad);
        } catch (IllegalStateException e) {
            threw = true;
        }
        check(threw, "append insert failure throws");

        System.out.println("ImportReplaceTest: " + passed + " passed");
    }
}
