import com.lzg.studentschedule.BlockDetector;
import com.lzg.studentschedule.TimetableParser;
import com.lzg.studentschedule.TimetableParser.Candidate;
import com.lzg.studentschedule.TimetableParser.OcrBlock;
import com.lzg.studentschedule.TimetableParser.OcrLine;

import java.util.ArrayList;
import java.util.List;

/** Desktop-JVM smoke test for the OCR timetable parser. */
public class ParserTest {
    static int failures = 0;

    static void check(String label, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + label);
        if (!ok) failures++;
    }

    static OcrBlock block(int x, int y, String... lines) {
        OcrBlock b = new OcrBlock();
        int yy = y;
        for (String s : lines) {
            b.add(new OcrLine(s, x, yy, x + 160, yy + 30));
            yy += 34;
        }
        return b;
    }

    public static void main(String[] args) {
        // Simulated OCR of a grid timetable: weekday headers, time gutter,
        // course cells without explicit weekday/time inside the cell.
        List<OcrBlock> blocks = new ArrayList<>();
        String[] wds = {"周一", "周二", "周三", "周四", "周五"};
        for (int i = 0; i < wds.length; i++) {
            blocks.add(block(200 + i * 200, 40, wds[i]));
        }
        blocks.add(block(20, 120, "08:00"));
        blocks.add(block(20, 320, "10:00"));
        blocks.add(block(20, 520, "14:00"));
        blocks.add(block(200, 110, "高等数学", "教学一楼201", "1-16周"));
        blocks.add(block(600, 110, "大学英语", "外语楼305"));
        blocks.add(block(400, 310, "数据结构", "实验楼402", "教师：张伟"));
        blocks.add(block(1000, 510, "体育", "体育馆"));

        List<Candidate> cs = TimetableParser.parse(blocks);
        for (Candidate c : cs) {
            System.out.printf("candidate: %s wd=%d %02d:%02d-%02d:%02d room=%s teacher=%s weeks=%s%n",
                    c.name, c.weekday, c.startMin / 60, c.startMin % 60,
                    c.endMin / 60, c.endMin % 60, c.room, c.teacher, c.weeks);
        }
        check("found 4 courses", cs.size() == 4);
        Candidate math = find(cs, "高等数学");
        check("math weekday Mon (column)", math != null && math.weekday == 1);
        check("math start 08:00 (gutter)", math != null && math.startMin == 480);
        check("math room", math != null && math.room.contains("201"));
        check("math weeks", math != null && math.weeks.contains("1-16"));
        Candidate eng = find(cs, "大学英语");
        check("english weekday Wed", eng != null && eng.weekday == 3);
        Candidate ds = find(cs, "数据结构");
        check("ds weekday Tue", ds != null && ds.weekday == 2);
        check("ds start 10:00", ds != null && ds.startMin == 600);
        check("ds teacher", ds != null && ds.teacher.equals("张伟"));
        Candidate pe = find(cs, "体育");
        check("pe weekday Fri", pe != null && pe.weekday == 5);
        check("pe start 14:00", pe != null && pe.startMin == 840);

        // Explicit text form: "周三 10:00-11:40 线性代数 A305"
        List<OcrBlock> b2 = new ArrayList<>();
        b2.add(block(100, 100, "周三 10:00-11:40 线性代数 A305"));
        b2.add(block(100, 300, "第5-6节 操作系统 实验楼402"));
        List<Candidate> cs2 = TimetableParser.parse(b2);
        Candidate la = find(cs2, "线性代数");
        check("explicit weekday/time", la != null && la.weekday == 3 && la.startMin == 600
                && la.endMin == 700);
        check("explicit room A305", la != null && la.room.contains("A305"));
        Candidate os = find(cs2, "操作系统");
        check("section 5-6 -> 14:00", os != null && os.startMin == 840 && os.endMin == 940);

        // Noise only -> no candidates.
        List<OcrBlock> b3 = new ArrayList<>();
        b3.add(block(100, 100, "课程表"));
        check("noise yields none", TimetableParser.parse(b3).isEmpty());

        // --- parseBlockText: teacher/weeks are metadata, not name/room.
        Candidate t1 = TimetableParser.parseBlockText(
                "高等数学\n@教学楼A101\n张伟老师\n1-16周");
        check("blocktext name clean", t1.name.equals("高等数学"));
        check("blocktext room clean", t1.room.equals("教学楼A101"));
        check("blocktext teacher", t1.teacher.equals("张伟"));
        check("blocktext weeks", t1.weeks.contains("1-16"));

        // --- parseBlockText: OCR-confused code, code not on first line.
        Candidate t2 = TimetableParser.parseBlockText(
                "Lecture\nEC0N 2020 - L01\n14:00 - 15:40\nRoom B312");
        check("blocktext code EC0N->ECON", t2.name.startsWith("ECON 2020"));
        check("blocktext code time", t2.startMin == 840 && t2.endMin == 940);
        Candidate t3 = TimetableParser.parseBlockText(
                "MATH2010-L01\nLecture\n08:00 - 09:40\nRoom A101");
        check("blocktext code nospace", t3.name.startsWith("MATH 2010"));

        // --- splitStacked: two Chinese courses fused in one block.
        List<BlockDetector.Block> fused = new ArrayList<>();
        fused.add(new BlockDetector.Block(100, 100, 280, 700));
        List<OcrLine> fusedLines = new ArrayList<>();
        fusedLines.add(new OcrLine("高等数学", 110, 120, 260, 155));
        fusedLines.add(new OcrLine("@教学楼A101", 110, 165, 270, 200));
        fusedLines.add(new OcrLine("大学英语", 110, 420, 260, 455));
        fusedLines.add(new OcrLine("@外语楼305", 110, 465, 270, 500));
        check("splitStacked chinese",
                TimetableParser.splitStacked(fused, fusedLines).size() == 2);
        // Single course with teacher line after room must not split.
        List<OcrLine> singleLines = new ArrayList<>();
        singleLines.add(new OcrLine("高等数学", 110, 120, 260, 155));
        singleLines.add(new OcrLine("@教学楼A101", 110, 165, 270, 200));
        singleLines.add(new OcrLine("张伟老师", 110, 210, 220, 245));
        check("splitStacked no false split",
                TimetableParser.splitStacked(fused, singleLines).size() == 1);

        // --- inferWeekdays: date-suffixed headers near the top edge.
        List<BlockDetector.Block> wdBlocks = new ArrayList<>();
        wdBlocks.add(new BlockDetector.Block(110, 200, 280, 490));
        wdBlocks.add(new BlockDetector.Block(470, 200, 640, 490));
        List<OcrLine> wdLines = new ArrayList<>();
        String[] hdrs = {"周一 12/23", "周二 12/24", "周三 12/25",
                "周四 12/26", "周五 12/27"};
        for (int i = 0; i < hdrs.length; i++) {
            int cx = 195 + i * 180;
            wdLines.add(new OcrLine(hdrs[i], cx - 55, 8, cx + 55, 42));
        }
        boolean[] inf = new boolean[2];
        int[] wds2 = TimetableParser.inferWeekdays(
                wdBlocks, wdLines, 1000, 1720, inf);
        check("weekday date headers", wds2[0] == 1 && wds2[1] == 3);

        // --- inferWeekdays: no header, Mon/Wed/Fri only (empty columns).
        List<BlockDetector.Block> gapBlocks = new ArrayList<>();
        gapBlocks.add(new BlockDetector.Block(110, 200, 280, 490));
        gapBlocks.add(new BlockDetector.Block(470, 200, 640, 490));
        gapBlocks.add(new BlockDetector.Block(830, 200, 1000, 490));
        boolean[] inf3 = new boolean[3];
        int[] wds3 = TimetableParser.inferWeekdays(gapBlocks,
                new ArrayList<OcrLine>(), 1100, 1720, inf3);
        check("weekday gap columns", wds3[0] == 1 && wds3[1] == 3
                && wds3[2] == 5);

        // --- inferTimes: section-only gutter.
        List<BlockDetector.Block> secBlocks = new ArrayList<>();
        secBlocks.add(new BlockDetector.Block(110, 200, 280, 490));
        secBlocks.add(new BlockDetector.Block(110, 800, 280, 1090));
        List<OcrLine> secLines = new ArrayList<>();
        secLines.add(new OcrLine("1-2节", 10, 330, 90, 365));
        secLines.add(new OcrLine("3-4节", 10, 630, 90, 665));
        secLines.add(new OcrLine("5-6节", 10, 930, 90, 965));
        secLines.add(new OcrLine("7-8节", 10, 1230, 90, 1265));
        boolean[] tinf = new boolean[2];
        int[][] secTimes = TimetableParser.inferTimes(
                secBlocks, secLines, 1000, 1720, tinf);
        check("section gutter first", secTimes[0] != null
                && secTimes[0][0] == 480 && secTimes[0][1] == 580);
        check("section gutter third", secTimes[1] != null
                && secTimes[1][0] == 840 && secTimes[1][1] == 940);

        // --- inferTimes: start-only gutter must not fabricate end =
        // next start.
        List<OcrLine> startLines = new ArrayList<>();
        startLines.add(new OcrLine("08:00", 10, 215, 85, 245));
        startLines.add(new OcrLine("10:00", 10, 515, 85, 545));
        startLines.add(new OcrLine("14:00", 10, 815, 85, 845));
        startLines.add(new OcrLine("16:00", 10, 1115, 85, 1145));
        boolean[] tinf2 = new boolean[2];
        int[][] startTimes = TimetableParser.inferTimes(
                secBlocks, startLines, 1000, 1720, tinf2);
        check("startonly gutter start", startTimes[0] != null
                && startTimes[0][0] == 480);
        check("startonly gutter end sane", startTimes[0] != null
                && startTimes[0][1] > 560 && startTimes[0][1] < 600);

        // --- parse() fallback with one OCR block per line (white table).
        List<OcrBlock> b4 = new ArrayList<>();
        String[] hdrs2 = {"Mon", "Tue", "Wed", "Thu", "Fri"};
        for (int i = 0; i < hdrs2.length; i++) {
            b4.add(block(200 + i * 200, 40, hdrs2[i]));
        }
        b4.add(block(20, 120, "08:00"));
        b4.add(block(20, 160, "09:40"));
        b4.add(block(20, 320, "10:00"));
        b4.add(block(20, 360, "11:40"));
        b4.add(block(20, 520, "14:00"));
        b4.add(block(20, 560, "15:40"));
        b4.add(block(200, 110, "高等数学"));
        b4.add(block(200, 148, "@教学楼A101"));
        b4.add(block(600, 310, "大学英语"));
        b4.add(block(600, 348, "@外语楼305"));
        List<Candidate> cs4 = TimetableParser.parse(b4);
        Candidate m4 = find(cs4, "高等数学");
        Candidate e4 = find(cs4, "大学英语");
        check("fallback line-blocks count", cs4.size() == 2);
        check("fallback math wd/time/room", m4 != null && m4.weekday == 1
                && m4.startMin == 480 && m4.room.contains("A101"));
        check("fallback eng wd/time", e4 != null && e4.weekday == 3
                && e4.startMin == 600);

        System.out.println(failures == 0 ? "ALL TESTS PASSED" : failures + " FAILURES");
        if (failures > 0) System.exit(1);
    }

    static Candidate find(List<Candidate> cs, String name) {
        for (Candidate c : cs) if (c.name.equals(name)) return c;
        return null;
    }
}
