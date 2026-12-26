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

        // --- Full-screen SIS screenshot geometry (synthetic miniature):
        // weekday header row, a highlighted sidebar block left of the
        // Monday column, a browser-toolbar block above the header, and
        // "Display Options" weekday checkboxes below the grid.
        List<BlockDetector.Block> sisBlocks = new ArrayList<>();
        sisBlocks.add(new BlockDetector.Block(610, 720, 930, 870));   // Mon
        sisBlocks.add(new BlockDetector.Block(930, 720, 1240, 935));  // Tue
        sisBlocks.add(new BlockDetector.Block(1240, 720, 1550, 935)); // Wed
        sisBlocks.add(new BlockDetector.Block(70, 1910, 460, 2060));  // sidebar
        sisBlocks.add(new BlockDetector.Block(600, 60, 920, 140));    // toolbar
        List<OcrLine> sisLines = new ArrayList<>();
        String[] enHdrs = {"Monday", "Tuesday", "Wednesday", "Thursday",
                "Friday", "Saturday", "Sunday"};
        for (int i = 0; i < enHdrs.length; i++) {
            int cx = 770 + i * 313;
            sisLines.add(new OcrLine(enHdrs[i], cx - 55, 655, cx + 55, 697));
        }
        // Display Options checkboxes below the grid must not win.
        sisLines.add(new OcrLine("Monday", 1100, 2347, 1212, 2390));
        sisLines.add(new OcrLine("Thursday", 1465, 2351, 1587, 2388));
        sisLines.add(new OcrLine("Tuesday", 1103, 2416, 1217, 2459));
        sisLines.add(new OcrLine("Friday", 1459, 2413, 1551, 2461));
        sisLines.add(new OcrLine("Wednesday", 1103, 2473, 1256, 2516));
        sisLines.add(new OcrLine("Saturday", 1462, 2474, 1582, 2516));
        List<BlockDetector.Block> sisKept = TimetableParser.filterToGrid(
                sisBlocks, sisLines, 3096, 2612);
        check("filterToGrid drops sidebar+toolbar", sisKept.size() == 3);
        boolean[] sisInf = new boolean[3];
        int[] sisWds = TimetableParser.inferWeekdays(
                sisKept, sisLines, 3096, 2612, sisInf);
        check("header row beats Display Options",
                sisWds[0] == 1 && sisWds[1] == 2 && sisWds[2] == 3);
        // Tablet whole-page SIS: header reads Mon-Fri plus a glued
        // "Saturday Sunday" (6 anchors) while the Display Options
        // panel below lists all 7 weekdays within the row tolerance.
        // The options panel must not outvote the real header.
        List<BlockDetector.Block> tabBlocks = new ArrayList<>();
        tabBlocks.add(new BlockDetector.Block(406, 1168, 623, 1268));  // Mon
        tabBlocks.add(new BlockDetector.Block(613, 1168, 830, 1313));  // Tue
        tabBlocks.add(new BlockDetector.Block(820, 1444, 1037, 1586)); // Wed
        tabBlocks.add(new BlockDetector.Block(1, 580, 311, 3080));     // menu
        List<OcrLine> tabLines = new ArrayList<>();
        String[] tabHdrs = {"Monday", "Tuesday", "Wednesday", "Thursday",
                "Friday", "Saturday Sunday"};
        for (int i = 0; i < tabHdrs.length; i++) {
            int cx = 512 + i * 207;
            tabLines.add(new OcrLine(tabHdrs[i], cx - 50, 1120, cx + 50, 1153));
        }
        for (int i = 0; i < enHdrs.length; i++) {
            int cx = 770 + (i % 2) * 230;
            int cy = 2270 + i * 14; // all within imgH*0.02 of each other
            tabLines.add(new OcrLine(enHdrs[i], cx - 50, cy, cx + 50, cy + 30));
        }
        List<BlockDetector.Block> tabKept = TimetableParser.filterToGrid(
                tabBlocks, tabLines, 2064, 3096);
        check("tablet filterToGrid drops menu", tabKept.size() == 3);
        boolean[] tabInf = new boolean[3];
        int[] tabWds = TimetableParser.inferWeekdays(
                tabKept, tabLines, 2064, 3096, tabInf);
        check("tablet header beats 7-label options panel",
                tabWds[0] == 1 && tabWds[1] == 2 && tabWds[2] == 3);

        // No header at all: filter is a no-op.
        check("filterToGrid no header no-op",
                TimetableParser.filterToGrid(sisBlocks,
                        new ArrayList<OcrLine>(), 3096, 2612).size() == 5);

        // --- Status-bar clock must not poison the time gutter.
        List<BlockDetector.Block> clockBlocks = new ArrayList<>();
        clockBlocks.add(new BlockDetector.Block(610, 720, 930, 935));
        List<OcrLine> clockLines = new ArrayList<>();
        clockLines.add(new OcrLine("17:17", 46, 24, 146, 67));
        String[] gutter = {"08:30", "09:30", "10:30", "11:30", "13:30"};
        for (int i = 0; i < gutter.length; i++) {
            int y = 777 + i * 102;
            clockLines.add(new OcrLine(gutter[i], 525, y, 608, y + 33));
        }
        boolean[] clockInf = new boolean[1];
        int[][] clockTimes = TimetableParser.inferTimes(
                clockBlocks, clockLines, 3096, 2612, clockInf);
        check("clock anchor ignored", clockTimes[0] != null
                && clockTimes[0][0] >= 450 && clockTimes[0][0] <= 530);

        // --- Empty tail fragment merges into its course block; two
        // content-bearing stacked courses do not merge.
        List<BlockDetector.Block> fragBlocks = new ArrayList<>();
        fragBlocks.add(new BlockDetector.Block(1858, 1615, 2171, 1880));
        fragBlocks.add(new BlockDetector.Block(1858, 1867, 2171, 2039));
        List<OcrLine> fragLines = new ArrayList<>();
        fragLines.add(new OcrLine("MAT 1001 - T39", 1900, 1700, 2130, 1740));
        fragLines.add(new OcrLine("19:00 - 20:20", 1920, 1790, 2110, 1830));
        fragLines.add(new OcrLine("Teaching C Building 106",
                1863, 1830, 2161, 1862));
        List<BlockDetector.Block> fragMerged = TimetableParser.splitStacked(
                fragBlocks, fragLines);
        check("empty fragment merged", fragMerged.size() == 1
                && fragMerged.get(0).bottom == 2039);
        List<OcrLine> stackLines = new ArrayList<>(fragLines);
        stackLines.add(new OcrLine("CSC 1001 - T07", 1900, 1920, 2130, 1960));
        // A full-height cell whose white text whole OCR missed must
        // not be swallowed by the course below it.
        List<BlockDetector.Block> whiteBlocks = new ArrayList<>();
        whiteBlocks.add(new BlockDetector.Block(638, 500, 814, 800));
        whiteBlocks.add(new BlockDetector.Block(638, 802, 814, 1100));
        List<OcrLine> whiteLines = new ArrayList<>();
        whiteLines.add(new OcrLine("操作系统", 649, 826, 775, 864));
        whiteLines.add(new OcrLine("@机房501", 660, 880, 790, 918));
        check("missed-text cell not merged",
                TimetableParser.splitStacked(whiteBlocks, whiteLines)
                        .size() == 2);
        check("content fragment not merged",
                TimetableParser.splitStacked(fragBlocks, stackLines)
                        .size() == 2);

        // --- Orange overlap cell: one block, two courses in its text,
        // plus green duplicates of both -> exactly two candidates.
        List<BlockDetector.Block> orangeBlocks = new ArrayList<>();
        orangeBlocks.add(new BlockDetector.Block(1237, 1609, 1553, 1901));
        orangeBlocks.add(new BlockDetector.Block(1237, 1471, 1553, 1619));
        orangeBlocks.add(new BlockDetector.Block(1237, 1894, 1553, 2039));
        List<String> orangeTexts = new ArrayList<>();
        orangeTexts.add("CSC 1001 - T07\nTutorial\n18:00 - 18:50\n"
                + "Teaching D Building 414\nMAT 2040 - T10\nTutorial\n"
                + "19:00 - 19:50\nTeaching B Building 301");
        orangeTexts.add("CSC1001-T07\n18:00 - 18:50\n"
                + "TeachingDBuilding414");
        orangeTexts.add("MAT 2040-T10\nTutorial\n19:00 - 19:50\n"
                + "Teaching B Building 301");
        List<Candidate> orange = TimetableParser.assemble(orangeBlocks,
                orangeTexts, sisLines, 3096, 2612);
        check("orange cell split + dedup", orange.size() == 2);
        check("orange wed evening times", orange.size() == 2
                && orange.get(0).weekday == 3
                && orange.get(0).startMin == 1080
                && orange.get(1).startMin == 1140);
        check("orange rooms kept", orange.size() == 2
                && orange.get(0).room.contains("414")
                && orange.get(1).room.contains("301"));

        // --- English room glued by OCR is re-spaced.
        Candidate roomy = TimetableParser.parseBlockText(
                "DAI 1000 - L06\nLecture\n08:30 - 09:20\n"
                + "TeachingDBuilding208");
        check("room respaced", roomy.room.equals("Teaching D Building 208"));
        Candidate roomy2 = TimetableParser.parseBlockText(
                "MAT 2040 - L03\nLecture\n08:30 - 09:50\n"
                + "TeachingComplexC201");
        check("room complex respaced",
                roomy2.room.equals("Teaching Complex C201"));

        // --- Sidebar furniture candidate dropped in assemble even
        // without a header fit (no time/room/code/Chinese name).
        List<BlockDetector.Block> furnBlocks = new ArrayList<>();
        furnBlocks.add(new BlockDetector.Block(70, 1910, 460, 2060));
        furnBlocks.add(new BlockDetector.Block(610, 720, 930, 870));
        List<String> furnTexts = new ArrayList<>();
        furnTexts.add("Personal\nCampus\nInformation\nAcademic Records");
        furnTexts.add("DAI 1000 - L06\nLecture\n08:30 - 09:20\n"
                + "Teaching D Building 208");
        List<Candidate> furn = TimetableParser.assemble(furnBlocks,
                furnTexts, new ArrayList<OcrLine>(), 3096, 2612);
        check("furniture candidate dropped", furn.size() == 1
                && furn.get(0).name.startsWith("DAI"));

        // --- CUSIS-style cells: type word stays in the name (Lecture /
        // Interactive Tutorial / Classwork are separate entries) and
        // glued multi-line English rooms are re-spaced.
        Candidate cusis1 = TimetableParser.parseBlockText(
                "ELTU 1001 -\nAFC1\nClasswork\n12:30 - 13:15\n"
                + "LeeShauKee\nBuilding301");
        check("cusis classwork name", cusis1.name.equals(
                "ELTU 1001-AFC1 Classwork"));
        check("cusis classwork room", cusis1.room.equals(
                "Lee Shau Kee Building 301"));
        Candidate cusis2 = TimetableParser.parseBlockText(
                "MATH 1030 -\nFT04\nInteractive\nTutorial\n"
                + "10:30 - 11:15\nYasumoto Inti\nAcadParkLT6");
        check("cusis interactive tutorial name", cusis2.name.equals(
                "MATH 1030-FT04 Interactive Tutorial"));
        check("cusis yasumoto room", cusis2.room.equals(
                "Yasumoto Intl Acad Park LT6"));
        Candidate cusis3 = TimetableParser.parseBlockText(
                "MATH 2010 - ET01\nInteractive Tutorial\n"
                + "15:30 - 16:15\nLee Shau Kee\nBuildingLT3");
        check("cusis type one line capitalised", cusis3.name.equals(
                "MATH 2010-ET01 Interactive Tutorial")
                && cusis3.room.equals("Lee Shau Kee Building LT3"));

        // --- splitStacked: three English courses fused in one tall
        // same-colour column (CUSIS Thursday) split on code lines.
        List<BlockDetector.Block> thuStack = new ArrayList<>();
        thuStack.add(new BlockDetector.Block(570, 730, 720, 1120));
        List<OcrLine> thuLines = new ArrayList<>();
        thuLines.add(new OcrLine("MATH2010-E", 582, 742, 708, 765));
        thuLines.add(new OcrLine("Lecture", 610, 763, 678, 790));
        thuLines.add(new OcrLine("08:30-10:15", 591, 785, 700, 807));
        thuLines.add(new OcrLine("MATH1030-", 588, 860, 699, 886));
        thuLines.add(new OcrLine("FT04", 619, 882, 670, 905));
        thuLines.add(new OcrLine("Interactive", 600, 901, 691, 927));
        thuLines.add(new OcrLine("Tutorial", 612, 922, 677, 946));
        thuLines.add(new OcrLine("10:30-11:15", 590, 939, 700, 968));
        thuLines.add(new OcrLine("MATH1030-F", 582, 1008, 708, 1034));
        thuLines.add(new OcrLine("Lecture", 612, 1030, 677, 1053));
        thuLines.add(new OcrLine("11:30-12:15", 591, 1050, 700, 1073));
        check("splitStacked english triple stack",
                TimetableParser.splitStacked(thuStack, thuLines).size() == 3);

        // --- Same code, Lecture vs Interactive Tutorial at different
        // times must not de-duplicate into one candidate.
        List<BlockDetector.Block> typeBlocks = new ArrayList<>();
        typeBlocks.add(new BlockDetector.Block(286, 1350, 436, 1458));
        typeBlocks.add(new BlockDetector.Block(286, 1458, 436, 1606));
        List<String> typeTexts = new ArrayList<>();
        typeTexts.add("MATH 2010 - E\nLecture\n14:30 - 15:15\n"
                + "Lee Shau Kee Building LT3");
        typeTexts.add("MATH 2010 - ET01\nInteractive Tutorial\n"
                + "15:30 - 16:15\nLee Shau Kee Building LT3");
        List<Candidate> typed = TimetableParser.assemble(typeBlocks,
                typeTexts, new ArrayList<OcrLine>(), 1206, 2622);
        check("lecture vs tutorial not deduped", typed.size() == 2
                && typed.get(0).name.contains("Lecture")
                && typed.get(1).name.contains("Interactive Tutorial"));

        // --- BlockDetector: text-dense narrow green cells at
        // downscale step 2 must not fragment (CUSIS regression).
        // Two touching stacked cells, black text bars filling most
        // of the cell width with thin coloured strips between them.
        int dw = 800, dh = 1600;
        int[] px = new int[dw * dh];
        java.util.Arrays.fill(px, 0xFFFFFFFF);
        int green = 0xFFBBD098; // (187,208,152)
        for (int cell = 0; cell < 2; cell++) {
            int top = 200 + cell * 134;
            for (int y = top; y < top + 134; y++) {
                for (int x = 100; x < 244; x++) px[y * dw + x] = green;
            }
            for (int bar = 0; bar < 5; bar++) {
                int by = top + 10 + bar * 24;
                for (int y = by; y < by + 15; y++) {
                    for (int x = 112; x < 232; x++) {
                        px[y * dw + x] = 0xFF202020;
                    }
                }
            }
        }
        List<BlockDetector.Block> dense = BlockDetector.detect(px, dw, dh);
        boolean coversStack = false;
        for (BlockDetector.Block b : dense) {
            if (b.width() >= 130 && b.top <= 210 && b.bottom >= 458) {
                coversStack = true;
            }
        }
        check("detector text-dense cells not fragmented", coversStack);

        // --- BlockDetector: strict and relaxed passes finding the
        // exact same sharp-edged cell must yield one block, not a
        // duplicate pair (IoU de-duplication).
        int[] px1 = new int[dw * dh];
        java.util.Arrays.fill(px1, 0xFFFFFFFF);
        for (int y = 200; y < 334; y++) {
            for (int x = 100; x < 244; x++) px1[y * dw + x] = green;
        }
        for (int bar = 0; bar < 5; bar++) {
            int by = 210 + bar * 24;
            for (int y = by; y < by + 15; y++) {
                for (int x = 112; x < 232; x++) px1[y * dw + x] = 0xFF202020;
            }
        }
        check("detector no exact duplicate blocks",
                BlockDetector.detect(px1, dw, dh).size() == 1);


        // --- v0.18 ML Kit noise: the user's Tuesday MATH stack read
        // garbled on-device must still split into three courses with
        // exact times, names and rooms.
        Candidate tue1 = TimetableParser.parseBlockText(
                "MATH 2O1O - E\nLecturc\n14：30 - 15：15\n"
                + "Lee Shau Kcc Buildlng LT3");
        check("mlkit tue lecture name", tue1.name.equals(
                "MATH 2010-E Lecture"));
        check("mlkit tue lecture time", tue1.startMin == 870
                && tue1.endMin == 915);
        check("mlkit tue lecture room", tue1.room.equals(
                "Lee Shau Kee Building LT3"));
        Candidate tue2 = TimetableParser.parseBlockText(
                "math2010-etO1\nlnteractive Tutoria1\n15.30-16.15\n"
                + "LeeShauKeeBuilding LT 3");
        check("mlkit tue tutorial name", tue2.name.equals(
                "MATH 2010-ET01 Interactive Tutorial"));
        check("mlkit tue tutorial time", tue2.startMin == 930
                && tue2.endMin == 975);
        check("mlkit tue tutorial room", tue2.room.equals(
                "Lee Shau Kee Building LT3"));
        Candidate tue3 = TimetableParser.parseBlockText(
                "M4TH 1030-F\nLecture\n16 : 30 - 18 : 1S\n"
                + "Lady Shaw B1dg LT2");
        check("mlkit tue math1030 name", tue3.name.equals(
                "MATH 1030-F Lecture"));
        check("mlkit tue math1030 time", tue3.startMin == 990
                && tue3.endMin == 1095);
        check("mlkit tue math1030 room", tue3.room.equals(
                "Lady Shaw Bldg LT2"));

        // Subject / room dictionary correction.
        Candidate eltu = TimetableParser.parseBlockText(
                "EITU 1001 - AFC1\nClasswork\n12:30 - 13:15\n"
                + "Lee Shau Kee Building 301");
        check("mlkit eltu subject fixed", eltu.name.equals(
                "ELTU 1001-AFC1 Classwork"));
        Candidate stat = TimetableParser.parseBlockText(
                "STAT 2001-C\nLecture\n13:30-14:15\nScienee Centre L1");
        check("mlkit science centre fixed",
                stat.room.equals("Science Centre L1"));
        Candidate yasu = TimetableParser.parseBlockText(
                "MATH 1030-FT04\nInteractive Tutorial\n10:30-11:15\n"
                + "Yasurnoto Int1 Acad Park LT6");
        check("mlkit yasumoto fixed", yasu.room.equals(
                "Yasumoto Intl Acad Park LT6"));
        Candidate teach = TimetableParser.parseBlockText(
                "DAI 1000-L06\nLecture\n08:30-09:20\n"
                + "Teachlng D Buildlng 208");
        check("mlkit teaching building fixed", teach.room.equals(
                "Teaching D Building 208"));

        // Variant voting: garbled read vs clean read vs partial read.
        List<String> variants = new ArrayList<>();
        variants.add("M@TH 2O1O ~~\nLccturc\n14:3O-15:15\nLee Shau Kcc");
        variants.add("MATH 2010-E\nLecture\n14:30-15:15\n"
                + "Lee Shau Kee Building LT3");
        variants.add("MATH 2010-E\nLecture");
        String picked = TimetableParser.pickBestBlockText(variants);
        Candidate pickedC = TimetableParser.parseBlockText(picked);
        check("variant voting picks clean read",
                pickedC.name.equals("MATH 2010-E Lecture")
                        && pickedC.startMin == 870
                        && pickedC.room.equals(
                                "Lee Shau Kee Building LT3"));
        // Field merge: winner lacks room, another read supplies it.
        List<String> variants2 = new ArrayList<>();
        variants2.add("MATH 2010-E\nLecture\n14:30-15:15");
        variants2.add("MATH 2010-E\nLecture\nLee Shau Kee Building LT3");
        Candidate mergedC = TimetableParser.parseBlockText(
                TimetableParser.pickBestBlockText(variants2));
        check("variant field merge room+time",
                mergedC.startMin == 870
                        && mergedC.room.equals(
                                "Lee Shau Kee Building LT3"));


        // --- v0.18 device screenshot garble (ML Kit Chinese model
        // reading the CUSIS English timetable on the user's phone).
        Candidate g1 = TimetableParser.parseBlockText(
                "ELTU1001AFC1ClasswprkLeeShauKaeBuilding301\n"
                + "12:30-13:15");
        check("device glued eltu name", g1.name.equals(
                "ELTU 1001-AFC1 Classwork"));
        check("device glued eltu room", g1.room.equals(
                "Lee Shau Kee Building 301"));
        Candidate g2 = TimetableParser.parseBlockText(
                "$TAT 2001-C\nLocturg\n13:30-14:15\nScience CentreL1");
        check("device $TAT stat name", g2.name.equals(
                "STAT 2001-C Lecture"));
        check("device science centreL1 room", g2.room.equals(
                "Science Centre L1"));
        Candidate g3 = TimetableParser.parseBlockText(
                "HATH 010-ETO1\nInleracve Tulorial\n15:30-16:15\n"
                + "Lee Sh恤u Kee Buikng LT3");
        check("device HATH interactive name", g3.name.contains(
                "Interactive Tutorial"));
        check("device han-polluted room", g3.room.equals(
                "Lee Shau Kee Building LT3"));
        Candidate g4 = TimetableParser.parseBlockText(
                "ATH 2010-E\nLeclure\nOB:30-10:15\nLady Shdw Bldg LTS");
        check("device ATH math name", g4.name.equals(
                "MATH 2010-E Lecture"));
        check("device OB:30 time", g4.startMin == 510
                && g4.endMin == 615);
        check("device LTS room", g4.room.equals("Lady Shaw Bldg LT5"));
        Candidate g5 = TimetableParser.parseBlockText(
                "MATH 1030-FTO4\nIrtteractve Tutorial\n10:30-11:15\n"
                + "Yagumo血 Intl Acad Perk LTG");
        check("device FTO4 section", g5.name.equals(
                "MATH 1030-FT04 Interactive Tutorial"));
        check("device LTG room", g5.room.equals(
                "Yasumoto Intl Acad Park LT6"));

        // Header anchors: "Monday Jan 11" two-line CUSIS header and
        // misread weekday names must anchor columns (not inferred).
        List<BlockDetector.Block> hdrBlocks = new ArrayList<>();
        hdrBlocks.add(new BlockDetector.Block(110, 300, 280, 500));
        hdrBlocks.add(new BlockDetector.Block(290, 300, 460, 500));
        hdrBlocks.add(new BlockDetector.Block(470, 300, 640, 500));
        List<OcrLine> hdrLines = new ArrayList<>();
        String[] dayHdrs = {"Monday Jan 11", "Tuesdav Jan 12",
                "Wednesday Jan 13", "Thursday Jan 14",
                "Friday Jan 15"};
        for (int i = 0; i < dayHdrs.length; i++) {
            int cx = 195 + i * 180;
            hdrLines.add(new OcrLine(dayHdrs[i], cx - 70, 200,
                    cx + 70, 235));
        }
        boolean[] hdrInf = new boolean[3];
        int[] hdrWds = TimetableParser.inferWeekdays(
                hdrBlocks, hdrLines, 1400, 1720, hdrInf);
        check("device header weekdays anchored",
                hdrWds[0] == 1 && hdrWds[1] == 2 && hdrWds[2] == 3
                        && !hdrInf[0] && !hdrInf[1] && !hdrInf[2]);

        // Merged tall block: three Tuesday MATH courses in one block
        // text must split with their own explicit times (not one
        // 14:30-18:15 span).
        List<BlockDetector.Block> tueBlocks = new ArrayList<>();
        tueBlocks.add(new BlockDetector.Block(290, 600, 460, 1400));
        List<String> tueTexts = new ArrayList<>();
        tueTexts.add("MATH 2010-E\nLecture\n14:30-15:15\n"
                + "Lee Shau Kee Building LT3\n"
                + "MATH 2010-ET01\nInteractive Tutorial\n"
                + "15:30-16:15\nLee Shau Kee Building LT3\n"
                + "MATH 1030-F\nLecture\n16:30-18:15\n"
                + "Lady Shaw Bldg LT2");
        List<Candidate> tue = TimetableParser.assemble(tueBlocks,
                tueTexts, hdrLines, 1400, 1720);
        check("device tue stack splits 3", tue.size() == 3);
        check("device tue stack times", tue.size() == 3
                && tue.get(0).startMin == 870 && tue.get(0).endMin == 915
                && tue.get(1).startMin == 930 && tue.get(1).endMin == 975
                && tue.get(2).startMin == 990
                && tue.get(2).endMin == 1095);
        check("device tue stack weekday", tue.size() == 3
                && tue.get(0).weekday == 2 && !tue.get(0).weekdayInferred);

        // Room tail "Bldg 402" must not become a phantom course.
        Candidate g6 = TimetableParser.parseBlockText(
                "ELTU 1001-AFC1\nClasswork\n08:30-10:15\n"
                + "Wu Ho Man Yuen\nBldg 402");
        check("device bldg402 stays room", g6.room.equals(
                "Wu Ho Man Yuen Bldg 402"));

        // --- WakeUp dark-mode cells: wrapped course number, wrapped
        // room words, Chinese room under an English code.
        Candidate w1 = TimetableParser.parseBlockText(
                "MAT 204\n0\nTeaching\nco\nmplex\nC201");
        check("wakeup wrapped number", w1.name.equals("MAT 2040"));
        check("wakeup wrapped room", w1.room.equals(
                "Teaching Complex C201"));
        Candidate w2 = TimetableParser.parseBlockText(
                "ENG 100\n1\nTeaching D1\n13");
        check("wakeup eng number", w2.name.equals("ENG 1001"));
        check("wakeup eng room D113", w2.room.equals("Teaching D113"));
        Candidate w3 = TimetableParser.parseBlockText(
                "DAI 1000\n张灵斌楼20\n8");
        check("wakeup chinese room", w3.room.equals("张灵斌楼208"));
        Candidate w4 = TimetableParser.parseBlockText(
                "PED 1104\nSports\ncom\nplex3\n301");
        check("wakeup sports room", w4.room.contains("Sports Complex")
                && w4.room.contains("301"));

        Candidate w5 = TimetableParser.parseBlockText("DDA\nTC302");
        check("wakeup bare subject name", w5.name.equals("DDA"));
        check("wakeup bare subject room", w5.room.equals("TC302"));
        Candidate w6 = TimetableParser.parseBlockText("MAT1001\ngC\n+");
        check("wakeup fab noise not section",
                w6.name.equals("MAT 1001"));

        // --- Split-cell fragments (on-device ML Kit tears one cell
        // into side-by-side halves; desktop detection does not).
        // Wed duplicated overlap cell -> two bare "MAT 2040" halves.
        List<BlockDetector.Block> wedFrag = new ArrayList<>();
        wedFrag.add(new BlockDetector.Block(1240, 1894, 1396, 2039));
        wedFrag.add(new BlockDetector.Block(1396, 1894, 1553, 2039));
        List<String> wedFragTexts = new ArrayList<>();
        wedFragTexts.add("MAT 2040");
        wedFragTexts.add("MAT 2040\n19:00 - 19:50");
        List<Candidate> wedMerged = TimetableParser.assemble(
                wedFrag, wedFragTexts, sisLines, 3096, 2612);
        check("wed bare-code fragments merge", wedMerged.size() == 1
                && wedMerged.get(0).weekday == 3
                && wedMerged.get(0).startMin == 1140
                && wedMerged.get(0).endMin == 1190);
        // Fri long tutorial -> code half + room/time half with a
        // misread end time; merged keeps code half's time + room.
        List<BlockDetector.Block> friFrag = new ArrayList<>();
        friFrag.add(new BlockDetector.Block(1858, 1615, 2015, 1880));
        friFrag.add(new BlockDetector.Block(2015, 1615, 2171, 1880));
        List<String> friFragTexts = new ArrayList<>();
        friFragTexts.add("MAT 1001-T39\nTutorial\n19:00 - 20:20");
        friFragTexts.add("Teaching C Building 106\n19:00 - 20:30");
        List<Candidate> friMerged = TimetableParser.assemble(
                friFrag, friFragTexts, sisLines, 3096, 2612);
        check("fri code+room fragments merge", friMerged.size() == 1
                && friMerged.get(0).weekday == 5
                && friMerged.get(0).name.contains("T39")
                && friMerged.get(0).endMin == 1220
                && friMerged.get(0).room.contains("106"));
        // Guard: two complete different courses side by side in one
        // column at the same time stay separate.
        List<String> parTexts = new ArrayList<>();
        parTexts.add("CSC 1001-T07\nTutorial\n19:00 - 19:50\n"
                + "Teaching D Building 414");
        parTexts.add("MAT 2040-T10\nTutorial\n19:00 - 19:50\n"
                + "Teaching B Building 301");
        check("parallel complete courses not merged",
                TimetableParser.assemble(wedFrag, parTexts,
                        sisLines, 3096, 2612).size() == 2);
        // Guard: Lecture then Tutorial of one code, sequential.
        List<BlockDetector.Block> seqBlocks = new ArrayList<>();
        seqBlocks.add(new BlockDetector.Block(1240, 1000, 1553, 1200));
        seqBlocks.add(new BlockDetector.Block(1240, 1210, 1553, 1410));
        List<String> seqTexts = new ArrayList<>();
        seqTexts.add("MAT 2040-L03\nLecture\n13:30 - 14:50\n"
                + "Teaching Complex C201");
        seqTexts.add("MAT 2040-T10\nTutorial\n15:30 - 16:20\n"
                + "Teaching B Building 301");
        check("lecture+tutorial sequential not merged",
                TimetableParser.assemble(seqBlocks, seqTexts,
                        sisLines, 3096, 2612).size() == 2);

        // --- Tilt: sloped header row estimates slope; flat row = 0;
        // options-panel weekday lines do not poison the estimate.
        List<OcrLine> tiltLines = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            int cx = 200 + i * 180, cy = 300 - i * 13; // slope -0.072
            tiltLines.add(new OcrLine(enHdrs[i], cx - 50, cy - 15,
                    cx + 50, cy + 15));
        }
        tiltLines.add(new OcrLine("Monday", 400, 1500, 500, 1530));
        tiltLines.add(new OcrLine("Tuesday", 700, 1505, 800, 1535));
        double tilt = TimetableParser.estimateTilt(tiltLines, 1720);
        check("tilt slope estimated", tilt < -0.05 && tilt > -0.09);
        check("flat header no tilt",
                TimetableParser.estimateTilt(sisLines, 2612) == 0);

        // --- Grid region: whole-page screenshot, table central.
        List<OcrLine> pageLines = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            int cx = 900 + i * 150;
            pageLines.add(new OcrLine(enHdrs[i], cx - 45, 600,
                    cx + 45, 632));
        }
        pageLines.add(new OcrLine("MAT 2040 - L03", 850, 800, 1050, 830));
        pageLines.add(new OcrLine("08:30 - 09:50", 860, 840, 1040, 868));
        pageLines.add(new OcrLine("CSC 1001 - L04", 850, 1500, 1050, 1530));
        int[] region = TimetableParser.gridRegion(pageLines, 2200, 2600);
        check("grid region located", region != null
                && region[0] > 300 && region[0] < 900
                && region[1] < 600 && region[3] > 1500);
        check("full-frame table no region",
                TimetableParser.gridRegion(sisLines, 3096, 2612) == null
                        || TimetableParser.gridRegion(
                                sisLines, 3096, 2612)[2] > 2000);

        // --- White-grid table: no colour blocks, text fallback wins.
        List<OcrLine> whiteLines2 = new ArrayList<>();
        String[] zw = {"周一", "周二", "周三", "周四", "周五"};
        for (int i = 0; i < 5; i++) {
            whiteLines2.add(new OcrLine(zw[i], 200 + i * 180, 100,
                    300 + i * 180, 140));
        }
        whiteLines2.add(new OcrLine("08:00", 20, 220, 90, 255));
        whiteLines2.add(new OcrLine("高等数学", 210, 210, 370, 250));
        whiteLines2.add(new OcrLine("@教学楼A101", 210, 260, 390, 295));
        whiteLines2.add(new OcrLine("大学英语", 390, 210, 550, 250));
        whiteLines2.add(new OcrLine("@外语楼305", 390, 260, 560, 295));
        whiteLines2.add(new OcrLine("数据结构", 570, 210, 730, 250));
        whiteLines2.add(new OcrLine("@实验楼402", 570, 260, 750, 295));
        whiteLines2.add(new OcrLine("大学物理", 750, 210, 910, 250));
        whiteLines2.add(new OcrLine("@南海楼201", 750, 260, 930, 295));
        List<Candidate> whiteFb = TimetableParser.assembleOrFallback(
                new ArrayList<BlockDetector.Block>(),
                new ArrayList<String>(), whiteLines2, 1100, 900);
        check("white grid fallback courses", whiteFb.size() >= 4);

        System.out.println(failures == 0 ? "ALL TESTS PASSED" : failures + " FAILURES");
        if (failures > 0) System.exit(1);
    }

    static Candidate find(List<Candidate> cs, String name) {
        for (Candidate c : cs) if (c.name.equals(name)) return c;
        return null;
    }
}
