import com.lzg.studentschedule.ScrollPolicy;

/** Desktop regression: settings page must not jump to top on sync. */
public class ScrollPolicyTest {
    static int passed = 0;

    static void check(boolean cond, String label) {
        if (!cond) throw new AssertionError("FAIL: " + label);
        passed++;
        System.out.println("  ok - " + label);
    }

    public static void main(String[] args) {
        System.out.println("ScrollPolicy:");
        // The vc56 bug: a rebuild at the top (y=0) poisoned the
        // saved position so later rebuilds never captured it.
        // Capture is now stateless: each rebuild decides fresh.
        check(ScrollPolicy.restoreY(false, true, 0) == 0,
                "顶部同页重建恢复0");
        check(ScrollPolicy.restoreY(false, true, 1200) == 1200,
                "顶部重建后滚到底再重建仍捕获1200");
        check(ScrollPolicy.restoreY(false, true, 640) == 640,
                "设置页中部同步完成保持位置");
        check(ScrollPolicy.restoreY(true, false, 1200) == -1,
                "切tab从顶部开始");
        check(ScrollPolicy.restoreY(false, false, 1200) == -1,
                "不同页不恢复旧位置");
        // Settings (tab 4) shows no synced records: sync finishing
        // there must not rebuild the page at all.
        check(!ScrollPolicy.rebuildOnDataApplied(4, 4),
                "设置页同步完成不重建只更新状态行");
        check(ScrollPolicy.rebuildOnDataApplied(0, 4),
                "今天页远端变化正常刷新");
        check(ScrollPolicy.rebuildOnDataApplied(1, 4),
                "课程表远端变化正常刷新");
        System.out.println("ScrollPolicy " + passed + " 项通过");
    }
}
