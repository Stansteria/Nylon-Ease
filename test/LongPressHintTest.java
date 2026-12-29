import com.lzg.studentschedule.LongPressHint;

public class LongPressHintTest {
    static void check(boolean ok, String msg) {
        if (!ok) throw new AssertionError(msg);
    }
    public static void main(String[] args) {
        check(LongPressHint.expandFraction(0) == 0f, "start 0");
        check(Math.abs(LongPressHint.expandFraction(325) - 0.5f) < 1e-6,
                "half at 325ms");
        check(LongPressHint.expandFraction(650) == 1f, "full at 650ms");
        check(LongPressHint.expandFraction(900) == 1f, "clamped full");
        check(LongPressHint.shrinkFraction(0.8f, 0) == 0.8f, "shrink start");
        check(Math.abs(LongPressHint.shrinkFraction(0.8f, 60) - 0.4f) < 1e-6,
                "shrink half at 60ms");
        check(LongPressHint.shrinkFraction(0.8f, 120) == 0f, "gone at 120ms");
        check(LongPressHint.halfWidth(200f, 0f) == 0f, "centre point");
        check(LongPressHint.halfWidth(200f, 0.5f) == 50f, "quarter each side");
        check(LongPressHint.halfWidth(200f, 1f) == 100f,
                "full bounds, never beyond");
        check(LongPressHint.halfWidth(200f, 2f) == 100f, "clamped to bounds");
        System.out.println("LongPressHintTest OK");
    }
}
