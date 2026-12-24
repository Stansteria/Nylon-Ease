package com.lzg.studentschedule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
* Heuristic parser that turns OCR output (text blocks/lines with bounding
* boxes) into course candidates. Pure Java (no Android deps) so it can be
* unit-tested on the desktop JVM.
*
* Strategy:
* 1. Locate weekday headers （周一..周日 / 星期一..） and remember their x
* centres, so a course cell can inherit its weekday from its column.
* 2. Locate time labels in the left gutter (08:00, 8:00-9:40, 第1节...)
* and remember their y centres, so a cell can inherit its time row.
* 3. Treat each remaining OCR block as a candidate cell: pull out time
* range / section numbers, room, teacher and week info with regexes;
* whatever meaningful text is left becomes the course name.
* 4. Fall back to line-by-line parsing when blocks yield nothing.
* Uncertain fields are left empty/default for the user to fix in preview.
*/
public final class TimetableParser {
private TimetableParser() {}

public static final class OcrLine {
public final String text;
public final int left, top, right, bottom;
public OcrLine(String text, int left, int top, int right, int bottom) {
this.text = text == null? "": text;
this.left = left; this.top = top; this.right = right; this.bottom = bottom;
}
public int cx() { return (left + right) / 2;}
public int cy() { return (top + bottom) / 2;}
}

public static final class OcrBlock {
public final List<OcrLine> lines = new ArrayList<>();
public int left = Integer.MAX_VALUE, top = Integer.MAX_VALUE;
public int right = Integer.MIN_VALUE, bottom = Integer.MIN_VALUE;
public void add(OcrLine l) {
lines.add(l);
left = Math.min(left, l.left); top = Math.min(top, l.top);
right = Math.max(right, l.right); bottom = Math.max(bottom, l.bottom);
}
public int cx() { return (left + right) / 2;}
public int cy() { return (top + bottom) / 2;}
public String joined() {
StringBuilder sb = new StringBuilder();
for (OcrLine l: lines) {
if (sb.length() > 0) sb.append('\n');
sb.append(l.text.trim());
}
return sb.toString();
}
}

public static final class Candidate {
public String name = "";
public int weekday; // 1..7, 0 = unknown
public int startMin = -1;
public int endMin = -1;
public String room = "";
public String teacher = "";
public String weeks = "";
public String raw = "";
public boolean weekdayInferred; // weekday guessed from column position
public boolean timeInferred;    // time guessed from row position
public int confidence = 100;    // rough 0..100, for preview warnings
}

/** Default university period start times (index 0 = 第1节）. */
static final int[][] PERIODS = {
{8 * 60, 8 * 60 + 45}, {8 * 60 + 55, 9 * 60 + 40},
{10 * 60, 10 * 60 + 45}, {10 * 60 + 55, 11 * 60 + 40},
{14 * 60, 14 * 60 + 45}, {14 * 60 + 55, 15 * 60 + 40},
{16 * 60, 16 * 60 + 45}, {16 * 60 + 55, 17 * 60 + 40},
{19 * 60, 19 * 60 + 45}, {19 * 60 + 55, 20 * 60 + 40},
{20 * 60 + 50, 21 * 60 + 35}, {21 * 60 + 45, 22 * 60 + 30},
};

private static final String WD_CHARS = "一二三四五六日天";
private static final Pattern WEEKDAY_PAT =
Pattern.compile("(?:周|星期|礼拜)([一二三四五六日天])");
private static final Pattern TIME_RANGE = Pattern.compile(
"(\\d{1,2})[:：](\\d{2})\\s*[-~—–至]\\s*(\\d{1,2})[:：](\\d{2})");
private static final Pattern TIME_ONE = Pattern.compile("(\\d{1,2})[:：](\\d{2})");
private static final Pattern SECTION_RANGE = Pattern.compile(
"第?\\s*(\\d{1,2})\\s*[-~—–至]\\s*(\\d{1,2})\\s*节");
private static final Pattern SECTION_ONE = Pattern.compile("第\\s*(\\d{1,2})\\s*节");
private static final Pattern WEEKS_PAT = Pattern.compile(
"(\\d{1,2}\\s*[-~—–]\\s*\\d{1,2}\\s*周[单双]?|第\\s*\\d{1,2}\\s*[-~—–]\\s*\\d{1,2}\\s*周|单周|双周)");
private static final Pattern ROOM_PAT = Pattern.compile(
"([\\u4e00-\\u9fa5A-Za-z]{0,6}(?:教学楼|实验楼|综合楼|主楼|楼|教室|机房|实验室|体育馆|操场)"
+ "\\s*[A-Za-z]?\\d{0,4}|[A-Za-z]\\d{3,4}(?:教室|室)?|\\d{3,4}\\s*(?:教室|室))");
private static final Pattern TEACHER_PAT = Pattern.compile(
"(?:教师|老师|任课)[:：\\s]*([\\u4e00-\\u9fa5]{2,4})");
private static final Pattern NOISE = Pattern.compile(
"^(.*课程表|课表|第\\d+周.*|星期|周次|节次|时间|上午|下午|晚上|备注|学年|学期|.*学年第.*学期.*)$");

public static List<Candidate> parse(List<OcrBlock> blocks) {
List<OcrLine> allLines = new ArrayList<>();
for (OcrBlock b: blocks) allLines.addAll(b.lines);
// If OCR returned (almost) one block per line, regroup lines into
// cell-like blocks by proximity (white/grey web tables where colour
// block detection found nothing).
if (blocks.size() >= 6 && allLines.size() < blocks.size() * 1.5) {
blocks = regroupLines(allLines);
}

// 1) Weekday column headers (周一 / 星期一 / 一 / Mon / 周一 12/23 ...).
int[] wdX = new int[8];
boolean[] wdFound = new boolean[8];
for (OcrLine l: allLines) {
int wd = headerWeekday(l.text);
if (wd >= 1 &&!wdFound[wd]) { wdFound[wd] = true; wdX[wd] = l.cx();}
}

// 2) Time gutter labels (leftmost lines that are just a time/section).
List<int[]> gutter = new ArrayList<>(); // {cy, startMin, endMin}
int imageLeft = Integer.MAX_VALUE, imageRight = Integer.MIN_VALUE;
for (OcrLine l: allLines) {
imageLeft = Math.min(imageLeft, l.left);
imageRight = Math.max(imageRight, l.right);
}
int gutterLimit = imageLeft + Math.max(80, (imageRight - imageLeft) / 6);
for (OcrLine l: allLines) {
String t = l.text.trim();
if (l.cx() > gutterLimit) continue;
int[] se = extractTime(t);
if (se!= null && t.length() <= 14) gutter.add(new int[]{l.cy(), se[0], se[1]});
}

// 3) Blocks as cells.
List<Candidate> out = new ArrayList<>();
List<OcrBlock> cellBlocks = new ArrayList<>();
for (OcrBlock b: blocks) {
String text = b.joined();
if (text.trim().isEmpty()) continue;
if (isHeaderBlock(b)) continue;
Candidate c = parseCell(text);
if (c == null) continue;
if (c.weekday == 0) c.weekday = nearestWeekday(b.cx(), wdX, wdFound);
out.add(c);
cellBlocks.add(b);
}
// Times from gutter anchors via the same inference as the block
// pipeline (handles start/end label pairs); nearest-label fallback.
if (!out.isEmpty()) {
List<BlockDetector.Block> boxes = new ArrayList<>();
int imgW = 0, imgH = 0;
for (OcrLine l: allLines) {
imgW = Math.max(imgW, l.right);
imgH = Math.max(imgH, l.bottom);
}
for (OcrBlock b: cellBlocks) {
boxes.add(new BlockDetector.Block(b.left, b.top, b.right, b.bottom));
}
boolean[] tInf = new boolean[out.size()];
int[][] times = inferTimes(boxes, allLines,
Math.max(1, imgW), Math.max(1, imgH), tInf);
for (int i = 0; i < out.size(); i++) {
Candidate c = out.get(i);
if (c.startMin >= 0) continue;
if (times[i]!= null) {
c.startMin = times[i][0];
if (c.endMin < 0) c.endMin = times[i][1];
c.timeInferred = true;
} else {
OcrBlock b = cellBlocks.get(i);
int[] g = nearestGutter(b.cy(), b.bottom - b.top, gutter);
if (g!= null) { c.startMin = g[0]; if (c.endMin < 0) c.endMin = g[1];}
}
}
}

// 4) Fallback: line by line.
if (out.isEmpty()) {
for (OcrLine l: allLines) {
if (NOISE.matcher(l.text.trim()).matches()) continue;
Candidate c = parseCell(l.text);
if (c == null) continue;
if (c.weekday == 0) c.weekday = nearestWeekday(l.cx(), wdX, wdFound);
out.add(c);
}
}

// Fill defaults + de-duplicate identical candidates.
List<Candidate> dedup = new ArrayList<>();
for (Candidate c: out) {
if (c.weekday == 0) c.weekday = 1;
if (c.startMin < 0) c.startMin = 8 * 60;
if (c.endMin <= c.startMin) c.endMin = c.startMin + 100;
Candidate dup = null;
for (Candidate d: dedup) {
if (sameCourse(d, c)) { dup = d; break;}
}
if (dup == null) dedup.add(c);
else if (candidateScore(c) > candidateScore(dup)) {
dedup.set(dedup.indexOf(dup), c);
}
}
return dedup;
}

private static List<OcrBlock> regroupLines(List<OcrLine> lines) {
List<OcrLine> sorted = new ArrayList<>(lines);
Collections.sort(sorted, new Comparator<OcrLine>() {
@Override public int compare(OcrLine x, OcrLine y) {
return x.cy()!= y.cy()? Integer.compare(x.cy(), y.cy())
: Integer.compare(x.cx(), y.cx());
}
});
List<OcrBlock> groups = new ArrayList<>();
for (OcrLine l: sorted) {
if (l.text.trim().isEmpty()) continue;
OcrBlock best = null;
int bestGap = Integer.MAX_VALUE;
for (OcrBlock g: groups) {
if (g.lines.size() >= 8) continue;
// Header/title lines must not chain-merge into the first course cell.
boolean gHeader = false;
for (OcrLine gl: g.lines) {
if (headerWeekday(gl.text) >= 1
|| NOISE.matcher(gl.text.trim()).matches()) gHeader = true;
}
boolean lHeader = headerWeekday(l.text) >= 1
|| NOISE.matcher(l.text.trim()).matches()
|| l.text.trim().matches("\\d{1,2}([/月.-]\\d{1,2}日?)?");
if (gHeader &&!lHeader) continue;
int overlap = Math.min(l.right, g.right) - Math.max(l.left, g.left);
int minW = Math.min(l.right - l.left, g.right - g.left);
if (overlap < 0.3 * Math.max(1, minW)) continue;
int gap = l.top - g.bottom;
int lineH = Math.max(1, l.bottom - l.top);
if (gap < -lineH || gap > 1.6 * lineH) continue;
if (gap < bestGap) { bestGap = gap; best = g; }
}
if (best == null) {
best = new OcrBlock();
groups.add(best);
}
best.add(l);
}
return groups;
}

private static boolean isHeaderBlock(OcrBlock b) {
// Only when every line is header/noise/date-like, so a course cell
// that merely mentions a weekday is not dropped.
for (OcrLine l: b.lines) {
String t = l.text.trim();
if (t.isEmpty()) continue;
if (headerWeekday(t) >= 1) continue;
if (NOISE.matcher(t).matches()) continue;
if (t.matches("\\d{1,2}([/月.-]\\d{1,2}日?)?")) continue;
return false;
}
return true;
}

private static int nearestWeekday(int cx, int[] wdX, boolean[] wdFound) {
int best = 0, bestDist = Integer.MAX_VALUE;
for (int wd = 1; wd <= 7; wd++) {
if (!wdFound[wd]) continue;
int d = Math.abs(wdX[wd] - cx);
if (d < bestDist) { bestDist = d; best = wd;}
}
return best;
}

private static int[] nearestGutter(int cy, int cellHeight, List<int[]> gutter) {
int[] best = null;
int bestDist = Integer.MAX_VALUE;
for (int[] g: gutter) {
int d = Math.abs(g[0] - cy);
if (d < bestDist) { bestDist = d; best = g;}
}
if (best == null) return null;
// Only inherit when the row label is roughly aligned with the cell.
if (bestDist > Math.max(120, cellHeight)) return null;
return new int[]{best[1], best[2]};
}

static int weekdayIndex(char ch) {
int i = WD_CHARS.indexOf(ch);
if (i < 0) return 0;
return i >= 6? 7: i + 1; // 日/天 -> 7
}

/** Returns {startMin, endMin} or null. */
static int[] extractTime(String t) {
Matcher m = TIME_RANGE.matcher(t);
if (m.find()) {
int s = Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2));
int e = Integer.parseInt(m.group(3)) * 60 + Integer.parseInt(m.group(4));
if (s < 24 * 60 && e > s && e <= 24 * 60) return new int[]{s, e};
}
m = SECTION_RANGE.matcher(t);
if (m.find()) {
int a = Integer.parseInt(m.group(1)), b = Integer.parseInt(m.group(2));
if (a >= 1 && b >= a && b <= PERIODS.length) {
return new int[]{PERIODS[a - 1][0], PERIODS[b - 1][1]};
}
}
m = SECTION_ONE.matcher(t);
if (m.find()) {
int a = Integer.parseInt(m.group(1));
if (a >= 1 && a <= PERIODS.length) {
return new int[]{PERIODS[a - 1][0], PERIODS[a - 1][1]};
}
}
m = TIME_ONE.matcher(t);
if (m.find()) {
int s = Integer.parseInt(m.group(1)) * 60 + Integer.parseInt(m.group(2));
if (s < 24 * 60) return new int[]{s, s + 100};
}
return null;
}

/** Parse one cell's text into a candidate, or null if no course name. */
static Candidate parseCell(String text) {
Candidate c = new Candidate();
c.raw = text;
String work = text;

Matcher wm = WEEKDAY_PAT.matcher(work);
if (wm.find()) c.weekday = weekdayIndex(wm.group(1).charAt(0));

int[] se = extractTime(work);
if (se!= null) { c.startMin = se[0]; c.endMin = se[1];}

Matcher wk = WEEKS_PAT.matcher(work);
if (wk.find()) c.weeks = wk.group(1).replaceAll("\\s", "");

Matcher tm = TEACHER_PAT.matcher(work);
if (tm.find()) c.teacher = tm.group(1);

Matcher rm = ROOM_PAT.matcher(work);
if (rm.find()) c.room = rm.group(1).replaceAll("\\s", "");

// Strip structured fragments; the longest remaining chunk is the name.
work = TIME_RANGE.matcher(work).replaceAll(" ");
work = SECTION_RANGE.matcher(work).replaceAll(" ");
work = SECTION_ONE.matcher(work).replaceAll(" ");
work = TIME_ONE.matcher(work).replaceAll(" ");
work = WEEKS_PAT.matcher(work).replaceAll(" ");
work = WEEKDAY_PAT.matcher(work).replaceAll(" ");
work = TEACHER_PAT.matcher(work).replaceAll(" ");
if (!c.room.isEmpty()) work = work.replace(c.room, " ");
work = work.replaceAll("[\\[\\]()（）{}<>《》|/\\\\:：;；,，.。·\\-—_]+", " ");

String best = "";
for (String part: work.split("\\s+")) {
String p = part.trim();
if (p.length() < 2) continue;
if (NOISE.matcher(p).matches()) continue;
if (p.matches("\\d+")) continue;
// Prefer chunks containing Chinese characters (course names).
int score = p.length() + (p.matches(".*[\\u4e00-\\u9fa5].*")? 10: 0);
int bestScore = best.length()
+ (best.matches(".*[\\u4e00-\\u9fa5].*")? 10: 0);
if (score > bestScore) best = p;
}
if (best.isEmpty()) return null;
c.name = best;
return c;
}

    // =====================================================================
    // Structure-first pipeline (v0.2): coloured blocks are detected from
    // pixels (BlockDetector), each block is OCR'd on its own, weekday and
    // time come from block coordinates vs. header/gutter OCR anchors.
    // =====================================================================

    // Letters may contain OCR-confused 0/1 (EC0N for ECON); normalised
    // back in parseBlockText. Must contain at least one real letter,
    // checked there, so room codes like "B312" do not match.
    private static final Pattern CODE_PAT = Pattern.compile(
            "^([A-Z]{2,5}|[A-Z][A-Z0-9]{1,3}[A-Z])\\s?(\\d{3,4})"
                    + "\\s*[-–—]?\\s*"
                    + "([A-Z]{2,3}[0-9]{1,2}(?![0-9A-Z])"
                    + "|[A-Z][0-9]{1,2}(?![0-9])|[A-Z](?![0-9]))?");
    private static final Pattern TYPE_PAT = Pattern.compile(
            "(?i)\\b(Interactive\\s+Tutorial|Lecture|Tutorial|Classwork|"
                    + "Exercise|Laboratory|Lab|Seminar|Interactive)\\b");
    private static final Pattern AT_PAT = Pattern.compile("[@＠]");

    /**
     * Split a block that contains several stacked courses (same column,
     * touching cells, typical of web timetables) using whole-image OCR
     * lines: a new course starts at a line that begins with a course
     * code (e.g. "MATH 2010 - ET01") or an explicit time range whose
     * preceding lines already formed a course. Returns possibly more
     * blocks than given.
     */
    public static List<BlockDetector.Block> splitStacked(
            List<BlockDetector.Block> blocks, List<OcrLine> lines) {
        blocks = mergeEmptyFragments(blocks, lines);
        List<BlockDetector.Block> out = new ArrayList<>();
        for (BlockDetector.Block b : blocks) {
            List<OcrLine> inside = new ArrayList<>();
            for (OcrLine l : lines) {
                if (l.cx() >= b.left && l.cx() <= b.right
                        && l.cy() >= b.top && l.cy() <= b.bottom
                        && !l.text.trim().isEmpty()) inside.add(l);
            }
            Collections.sort(inside, new Comparator<OcrLine>() {
                @Override public int compare(OcrLine x, OcrLine y) {
                    return Integer.compare(x.cy(), y.cy());
                }
            });
            List<Integer> starts = new ArrayList<>(); // y of each course start line
            for (int i = 0; i < inside.size(); i++) {
                String t = inside.get(i).text.trim();
                if (CODE_PAT.matcher(t).find()) {
                    starts.add(inside.get(i).top);
                } else if (i > 0 && isStackedStart(inside, i)) {
                    starts.add(inside.get(i).top);
                }
            }
            // A single start at the block's first line is just the
            // block's own course; split only on later starts.
            int laterStarts = 0;
            for (int y : starts) {
                if (!inside.isEmpty() && y > inside.get(0).top) laterStarts++;
            }
            if (laterStarts == 0) { out.add(b); continue; }
            if (starts.isEmpty() || starts.get(0) > inside.get(0).top) {
                starts.add(0, inside.get(0).top);
            }
            // Boundary between stacked courses: midpoint of the gap
            // between the previous course's last line and the next start.
            List<Integer> cuts = new ArrayList<>();
            for (int i = 1; i < starts.size(); i++) {
                int prevBottom = b.top;
                for (OcrLine l : inside) {
                    if (l.top < starts.get(i)) prevBottom = Math.max(prevBottom, l.bottom);
                }
                cuts.add((prevBottom + starts.get(i)) / 2);
            }
            int prev = b.top;
            for (int cut : cuts) {
                out.add(new BlockDetector.Block(b.left, prev, b.right, cut));
                prev = cut;
            }
            out.add(new BlockDetector.Block(b.left, prev, b.right, b.bottom));
        }
        return out;
    }

    /**
     * A tall course cell crossed by a pale hour gridline can be
     * detected as two stacked fragments, the text-bearing part plus an
     * empty tail (e.g. a 19:00-20:20 tutorial in a web timetable).
     * Merge a fragment that contains no course content (no course
     * code, time range, "@place" or Chinese name line) into a touching
     * same-column neighbour that does. Two guards keep a real course
     * whose text whole-image OCR simply missed (white text on pastel)
     * from being swallowed: the fragment must be clearly shorter
     * than its host, and the host must carry an explicit time range
     * (web-timetable style), so the merged cell's identity is already
     * pinned by its own text.
     */
    private static List<BlockDetector.Block> mergeEmptyFragments(
            List<BlockDetector.Block> blocks, List<OcrLine> lines) {
        List<BlockDetector.Block> out = new ArrayList<>(blocks);
        boolean changed = true;
        while (changed) {
            changed = false;
            for (int i = 0; i < out.size() && !changed; i++) {
                for (int j = 0; j < out.size(); j++) {
                    if (i == j) continue;
                    BlockDetector.Block empty = out.get(i);
                    BlockDetector.Block host = out.get(j);
                    if (blockHasCourseContent(empty, lines)
                            || !blockHasCourseContent(host, lines)
                            || !blockHasExplicitTime(host, lines)
                            || empty.height() >= 0.85 * host.height()) {
                        continue;
                    }
                    int overlapX = Math.min(empty.right, host.right)
                            - Math.max(empty.left, host.left);
                    if (overlapX < 0.7 * Math.min(empty.width(),
                            host.width())) continue;
                    int gap = Math.max(empty.top, host.top)
                            - Math.min(empty.bottom, host.bottom);
                    if (gap > 0.3 * empty.height() + 12) continue;
                    out.set(j, new BlockDetector.Block(
                            Math.min(empty.left, host.left),
                            Math.min(empty.top, host.top),
                            Math.max(empty.right, host.right),
                            Math.max(empty.bottom, host.bottom)));
                    out.remove(i);
                    changed = true;
                    break;
                }
            }
        }
        return out;
    }

    private static boolean blockHasExplicitTime(
            BlockDetector.Block b, List<OcrLine> lines) {
        for (OcrLine l : lines) {
            if (l.cx() >= b.left && l.cx() <= b.right
                    && l.cy() >= b.top && l.cy() <= b.bottom
                    && TIME_RANGE.matcher(l.text).find()) return true;
        }
        return false;
    }

    private static boolean blockHasCourseContent(
            BlockDetector.Block b, List<OcrLine> lines) {
        for (OcrLine l : lines) {
            if (l.cx() < b.left || l.cx() > b.right
                    || l.cy() < b.top || l.cy() > b.bottom) continue;
            String t = l.text.trim();
            if (t.isEmpty()) continue;
            Matcher code = CODE_PAT.matcher(t);
            if (code.find() && code.group(1).matches(".*[A-Z].*")) {
                return true;
            }
            if (TIME_RANGE.matcher(t).find() || AT_PAT.matcher(t).find()
                    || SECTION_RANGE.matcher(t).find()
                    || SECTION_ONE.matcher(t).find()) return true;
            int cjk = 0;
            for (int k = 0; k < t.length(); k++) {
                char ch = t.charAt(k);
                if (ch >= '\u4e00' && ch <= '\u9fa5') cjk++;
            }
            if (cjk >= 3) return true;
        }
        return false;
    }

    /**
     * Chinese stacked-course start: a name-like line right after an
     * "@place" (or place-like) line, itself followed by an "@place"
     * line or ending the block. Teacher/week/tag lines after the place
     * do not count.
     */
    private static boolean isStackedStart(List<OcrLine> inside, int i) {
        String prev = inside.get(i - 1).text.trim();
        String t = inside.get(i).text.trim();
        // Chinese name lines only; English stacks split on course
        // codes, and type words ("Lecture") after a code line that
        // looks room-like must not start a phantom course.
        if (!t.matches(".*[\\u4e00-\\u9fa5].*")) return false;
        if (CODE_PAT.matcher(prev).find()) return false;
        if (!AT_PAT.matcher(prev).find() && !looksLikeRoom(prev)) return false;
        if (t.length() < 3) return false;
        if (AT_PAT.matcher(t).find() || looksLikeRoom(t)) return false;
        if (TIME_RANGE.matcher(t).find() || WEEKS_PAT.matcher(t).find()) {
            return false;
        }
        if (t.endsWith("老师") || t.endsWith("教师")) return false;
        if (t.equals("非本周") || t.equals("单周") || t.equals("双周")) {
            return false;
        }
        // Require a following place/time line: a lone last line is
        // more often a cropped room fragment ("未排地") than a course.
        if (i + 1 >= inside.size()) return false;
        String next = inside.get(i + 1).text.trim();
        return AT_PAT.matcher(next).find() || looksLikeRoom(next)
                || TIME_RANGE.matcher(next).find();
    }

    /** Parse the OCR text of a single course block. */
    public static Candidate parseBlockText(String text) {
        Candidate c = new Candidate();
        c.raw = text == null ? "" : text;
        if (text == null) return c;
        List<String> lines = new ArrayList<>();
        for (String ln : text.split("\n")) {
            String t = ln.trim();
            if (!t.isEmpty()) lines.add(t);
        }
        String joined = joinLines(lines);

        // Week tags anywhere in the block.
        for (String tag : new String[]{"非本周", "单周", "双周"}) {
            if (joined.contains(tag)) {
                c.weeks = tag;
                joined = joined.replace(tag, " ");
                lines = removeTag(lines, tag);
                break;
            }
        }
        Matcher wk = WEEKS_PAT.matcher(joined);
        if (c.weeks.isEmpty() && wk.find()) c.weeks = wk.group(1).replaceAll("\\s", "");

        // Teacher ("教师：张伟" / "张伟老师") is metadata, not name/room.
        Matcher teach = TEACHER_PAT.matcher(joined);
        if (teach.find()) c.teacher = teach.group(1);
        List<String> cleaned = new ArrayList<>();
        for (String t : lines) {
            String u = t;
            Matcher tm2 = TEACHER_PAT.matcher(u);
            if (tm2.find()) u = tm2.replaceAll(" ").trim();
            if (u.endsWith("老师") && u.length() <= 6 && u.length() >= 4) {
                if (c.teacher.isEmpty()) {
                    c.teacher = u.substring(0, u.length() - 2);
                }
                continue;
            }
            u = WEEKS_PAT.matcher(u).replaceAll(" ").trim();
            if (!u.isEmpty()) cleaned.add(u);
        }
        lines = cleaned;

        // Explicit time range inside the block wins over row inference.
        Matcher tm = TIME_RANGE.matcher(joined);
        if (tm.find()) {
            int s = Integer.parseInt(tm.group(1)) * 60 + Integer.parseInt(tm.group(2));
            int e = Integer.parseInt(tm.group(3)) * 60 + Integer.parseInt(tm.group(4));
            if (s < 24 * 60 && e > s && e <= 24 * 60) {
                c.startMin = s; c.endMin = e;
            }
        }

        // English course-code style: CODE 1234 - SEC / Type / time / place.
        // The code line is usually first, but crop OCR may put a stray
        // line above it; search the first few lines.
        int codeLine = -1;
        Matcher code = null;
        for (int i = 0; i < Math.min(3, lines.size()); i++) {
            Matcher m = CODE_PAT.matcher(lines.get(i));
            if (m.find() && m.group(1).matches(".*[A-Z].*")) {
                code = m; codeLine = i; break;
            }
        }
        if (code != null) {
            StringBuilder name = new StringBuilder();
            name.append(code.group(1).replace('0', 'O').replace('1', 'I'))
                    .append(' ').append(code.group(2));
            String sec = code.group(3);
            if (sec != null && !sec.isEmpty()) name.append('-').append(sec);
            List<String> rest = new ArrayList<>();
            int startLine = codeLine + 1;
            if ((sec == null || sec.isEmpty()) && lines.size() > startLine
                    && lines.get(startLine).trim()
                            .matches("[A-Z]{1,3}[0-9]{0,2}")) {
                name.append('-').append(lines.get(startLine).trim());
                startLine++;
            }
            for (int i = startLine; i < lines.size(); i++) {
                String t = lines.get(i);
                if (TIME_RANGE.matcher(t).find()) continue;
                Matcher ty = TYPE_PAT.matcher(t);
                if (ty.find() && t.length() <= 24) {
                    name.append(' ').append(capitalise(ty.group(1)));
                    String leftover = ty.replaceAll("").trim();
                    if (leftover.length() > 1) rest.add(leftover);
                    continue;
                }
                rest.add(t);
            }
            c.name = name.toString().trim();
            c.room = normaliseEnglishRoom(joinSpace(rest));
            return c;
        }

        // Chinese style: name lines, then "@place" lines.
        int atIdx = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (AT_PAT.matcher(lines.get(i)).find()) { atIdx = i; break; }
        }
        if (atIdx >= 0) {
            List<String> nameLines = new ArrayList<>(lines.subList(0, atIdx));
            // The "@" may share a line with the tail of the name.
            String atLine = lines.get(atIdx);
            int atPos = Math.max(atLine.indexOf('@'), atLine.indexOf('＠'));
            String beforeAt = atLine.substring(0, atPos).trim();
            if (!beforeAt.isEmpty()) nameLines.add(beforeAt);
            List<String> roomLines = new ArrayList<>();
            roomLines.add(atLine.substring(atPos + 1).trim());
            for (int i = atIdx + 1; i < lines.size(); i++) roomLines.add(lines.get(i));
            c.name = cleanName(joinNoSpace(nameLines));
            c.room = cleanRoom(joinNoSpace(roomLines));
            return c;
        }

        // No "@": trailing line(s) that look like a place become the room.
        List<String> nameLines = new ArrayList<>(lines);
        List<String> roomLines = new ArrayList<>();
        while (nameLines.size() > 1) {
            String last = nameLines.get(nameLines.size() - 1);
            if (looksLikeRoom(last)) {
                roomLines.add(0, last);
                nameLines.remove(nameLines.size() - 1);
            } else break;
        }
        // Strip a bare time-range line from the name.
        List<String> filtered = new ArrayList<>();
        for (String t : nameLines) {
            if (TIME_RANGE.matcher(t).matches()) continue;
            filtered.add(t);
        }
        c.name = cleanName(joinNoSpace(filtered));
        c.room = cleanRoom(joinNoSpace(roomLines));
        if (c.name.isEmpty() && !lines.isEmpty()) {
            c.name = cleanName(joinNoSpace(lines));
            c.confidence = 40;
        }
        return c;
    }

    /**
     * Whole-image OCR often glues an English room into one token
     * ("TeachingDBuilding208", "TeachingComplexC201"); restore the
     * word boundaries so the preview shows a readable place.
     */
    private static String normaliseEnglishRoom(String s) {
        // "Int'l" (Yasumoto Int'l Acad Park) is read as Inti / Int1 /
        // IntI; the canonical room spelling is "Intl".
        s = s.replaceAll("(?i)\\bInt['’]?[i1l]\\b", "Intl");
        // Glued camel-case words: "LeeShauKee" -> "Lee Shau Kee",
        // "AcadParkLT6" -> "Acad Park LT6", "ManYuen" -> "Man Yuen".
        s = s.replaceAll("([a-z])([A-Z])", "$1 $2");
        s = s.replaceAll("(?i)(Teaching|Sports)(Complex|Building)",
                "$1 $2");
        s = s.replaceAll("(?i)(Teaching)\\s*([A-Z])\\s*(Building)",
                "$1 $2 $3");
        s = s.replaceAll("(?i)(Complex|Building|Centre|Center|Bldg|Park|Hall)"
                + "([A-Z]?\\d)", "$1 $2");
        return s.replaceAll("\\s+", " ").trim();
    }

    private static boolean looksLikeRoom(String t) {
        return t.matches(".*(校区|国际|教学楼|实验楼|综合楼|教室|机房|实验室|"
                + "体育馆|操场|田径场|排球场|篮球场|未排|地点|楼|馆|场).*")
                || t.matches("[A-Za-z]\\d{0,2}[-–—]?[A-Za-z]?\\d{2,4}")
                || t.matches(".*[A-Za-z]\\d{3,4}$");
    }

    private static String cleanName(String s) {
        if (s.matches(".*[\\u4e00-\\u9fa5].*")) {
            s = s.replaceAll("\\s+", "");
        } else {
            s = s.replaceAll("\\s+", " ").trim();
        }
        s = s.replace('（', '(').replace('）', ')').replace('：', ':');
        // Common OCR confusions in course names.
        s = s.replaceAll("微积分11", "微积分II").replaceAll("微积分lI", "微积分II");
        s = s.replaceAll("\\(I-(\\d)\\)", "(I-$1)");
        s = s.replace("(1-", "(I-");
        if (s.contains("(") && !s.contains(")")) s = s + ")";
        s = s.replaceAll("([\\u4e00-\\u9fa5])\\(", "$1(");
        return s.trim();
    }

    private static String cleanRoom(String s) {
        s = s.replaceAll("\\s+", "");
        s = s.replace("@", "").replace("＠", "");
        s = s.replaceAll("([场馆])0$", "$1");
        s = s.replace('—', '-').replace('–', '-').replace('－', '-');
        return s.trim();
    }

    private static List<String> removeTag(List<String> lines, String tag) {
        List<String> out = new ArrayList<>();
        for (String t : lines) {
            String u = t.replace(tag, "").trim();
            if (!u.isEmpty()) out.add(u);
        }
        return out;
    }

    private static String joinLines(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String t : lines) { if (sb.length() > 0) sb.append('\n'); sb.append(t); }
        return sb.toString();
    }

    private static String joinNoSpace(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String t : lines) sb.append(t.trim());
        return sb.toString();
    }

    private static String joinSpace(List<String> lines) {
        StringBuilder sb = new StringBuilder();
        for (String t : lines) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(t.trim());
        }
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    private static String capitalise(String s) {
        // Title-case each word: "Interactive Tutorial", not
        // "Interactive tutorial".
        StringBuilder sb = new StringBuilder();
        for (String w : s.trim().toLowerCase().split("\\s+")) {
            if (w.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(w.charAt(0)))
                    .append(w.substring(1));
        }
        return sb.toString();
    }

    // ---------- weekday inference from header anchors / clustering ----------

    /** Weekday header row fit: column centre x = a*weekday + b. */
    private static final class HeaderFit {
        double a, b;
        int rowY, found, below;
        final int[] hx = new int[8];
        final boolean[] hFound = new boolean[8];
    }

    /**
     * Locate the weekday header row among all OCR lines and fit the
     * column pitch. Full-screen screenshots carry weekday labels that
     * are not headers (a "Display Options" panel listing Monday..
     * Sunday in checkboxes below the grid, a hamburger icon read as
     * "三" in the browser toolbar), so rows are scored by distinct
     * weekdays first and by how many blocks lie below the row second:
     * the real header sits above the whole grid. Returns null when no
     * weekday label exists at all.
     */
    private static HeaderFit findHeaderFit(
            List<BlockDetector.Block> blocks, List<OcrLine> lines,
            int imgW, int imgH) {
        List<OcrLine> candLines = new ArrayList<>();
        List<Integer> candWd = new ArrayList<>();
        for (OcrLine l : lines) {
            if (l.cy() < imgH * 0.010) continue;
            int wd = headerWeekday(l.text);
            if (wd >= 1) { candLines.add(l); candWd.add(wd); }
        }
        if (candLines.isEmpty()) return null;
        int bestRowY = -1, bestCount = -1, bestBelow = -1;
        for (int i = 0; i < candLines.size(); i++) {
            int rowY = candLines.get(i).cy();
            boolean[] seen = new boolean[8];
            int cnt = 0;
            for (int j = 0; j < candLines.size(); j++) {
                if (Math.abs(candLines.get(j).cy() - rowY)
                        <= imgH * 0.02 && !seen[candWd.get(j)]) {
                    seen[candWd.get(j)] = true; cnt++;
                }
            }
            int below = 0;
            for (BlockDetector.Block blk : blocks) {
                if (blk.top > rowY) below++;
            }
            if (cnt > bestCount
                    || (cnt == bestCount && below > bestBelow)
                    || (cnt == bestCount && below == bestBelow
                            && (bestRowY < 0 || rowY < bestRowY))) {
                bestCount = cnt; bestBelow = below; bestRowY = rowY;
            }
        }
        HeaderFit fit = new HeaderFit();
        fit.rowY = bestRowY;
        fit.below = bestBelow;
        for (int i = 0; i < candLines.size(); i++) {
            OcrLine l = candLines.get(i);
            int wd = candWd.get(i);
            if (Math.abs(l.cy() - bestRowY) <= imgH * 0.02
                    && !fit.hFound[wd]) {
                fit.hFound[wd] = true; fit.hx[wd] = l.cx();
            }
        }
        for (int wd = 1; wd <= 7; wd++) if (fit.hFound[wd]) fit.found++;
        if (fit.found >= 2) {
            // Least-squares fit (tolerates a missing header). With
            // >= 4 anchors, drop one gross outlier (misread weekday)
            // if doing so much improves the fit.
            double[] ab = fitWeekdayLine(fit.hx, fit.hFound);
            if (fit.found >= 4) {
                double baseRms = fitResidual(fit.hx, fit.hFound, ab, -1);
                int worstWd = -1;
                double worstRes = 0;
                for (int wd = 1; wd <= 7; wd++) if (fit.hFound[wd]) {
                    double r = Math.abs(fit.hx[wd] - (ab[0] * wd + ab[1]));
                    if (r > worstRes) { worstRes = r; worstWd = wd; }
                }
                if (worstWd > 0 && worstRes > 0.35 * ab[0]) {
                    double[] refit = fitWeekdayLine(fit.hx, fit.hFound,
                            worstWd);
                    if (fitResidual(fit.hx, fit.hFound, refit, worstWd)
                            < 0.5 * baseRms) {
                        fit.hFound[worstWd] = false;
                        fit.found--;
                        ab = refit;
                    }
                }
            }
            fit.a = ab[0]; fit.b = ab[1];
        }
        return fit;
    }

    private static boolean headerFitPlausible(HeaderFit fit,
            List<BlockDetector.Block> blocks, int imgW) {
        if (fit == null || fit.found < 2) return false;
        // Pitch sane, Monday/Sunday centres on-screen, and the row
        // above at least half the blocks. (Not "Sunday centre near
        // the rightmost block": a Mon-Thu-only timetable under a
        // Mon-Sun header is perfectly normal.)
        double a = fit.a, b = fit.b;
        return a >= imgW * 0.05 && a <= imgW * 0.32
                && b + a >= -0.5 * a && b + 7 * a <= imgW + 0.5 * a
                && fit.below * 2 >= blocks.size();
    }

    /**
     * Drop detected blocks that cannot be course cells once the
     * header row is known: page furniture in a full-screen screenshot
     * (browser toolbar above the header, a highlighted sidebar menu
     * item left of the Monday column, a wide short options bar).
     * No-op without a trustworthy header fit (>= 3 anchors), and
     * never drops half or more of the blocks.
     */
    public static List<BlockDetector.Block> filterToGrid(
            List<BlockDetector.Block> blocks, List<OcrLine> lines,
            int imgW, int imgH) {
        if (blocks.size() < 3) return blocks;
        HeaderFit fit = findHeaderFit(blocks, lines, imgW, imgH);
        if (fit == null || fit.found < 3
                || !headerFitPlausible(fit, blocks, imgW)) {
            return blocks;
        }
        List<Integer> hs = new ArrayList<>();
        for (BlockDetector.Block blk : blocks) hs.add(blk.height());
        int medH = medianInt(hs);
        List<BlockDetector.Block> out = new ArrayList<>();
        for (BlockDetector.Block blk : blocks) {
            if (blk.cy() <= fit.rowY) continue; // browser toolbar etc.
            double wd = (blk.cx() - fit.b) / fit.a;
            if (wd < 0.45 || wd > 7.55) continue; // sidebar / off-grid
            // Wide short bar spanning several columns: options/nav
            // furniture, not a (tall) fused course row.
            if (blk.width() > 2.2 * fit.a && blk.height() < 0.6 * medH) {
                continue;
            }
            out.add(blk);
        }
        if (out.size() < Math.max(3, (blocks.size() + 1) / 2)) {
            return blocks;
        }
        return out;
    }

    /** Returns weekday 1..7 per block; sets inferred[] flags. */
    public static int[] inferWeekdays(List<BlockDetector.Block> blocks,
                                      List<OcrLine> lines, int imgW, int imgH,
                                      boolean[] inferred) {
        int n = blocks.size();
        int[] out = new int[n];
        if (n == 0) return out;
        HeaderFit fit = findHeaderFit(blocks, lines, imgW, imgH);
        int found = fit == null ? 0 : fit.found;
        int[] hx = fit == null ? new int[8] : fit.hx;
        boolean[] hFound = fit == null ? new boolean[8] : fit.hFound;

        if (found >= 2 && headerFitPlausible(fit, blocks, imgW)) {
            double a = fit.a, b = fit.b;
            for (int i = 0; i < n; i++) {
                int wd = (int) Math.round((blocks.get(i).cx() - b) / a);
                wd = Math.max(1, Math.min(7, wd));
                out[i] = wd;
                inferred[i] = !hFound[wd];
            }
            return out;
        }
        if (found == 1 && singleAnchorPlausible(blocks, hx, hFound, imgW)) {
            // One anchor: pitch from typical block width.
            int anchorWd = 1;
            for (int wd = 1; wd <= 7; wd++) if (hFound[wd]) anchorWd = wd;
            List<Integer> ws = new ArrayList<>();
            for (BlockDetector.Block blk : blocks) ws.add(blk.width());
            double pitch = Math.max(imgW * 0.05, medianInt(ws) * 1.08);
            for (int i = 0; i < n; i++) {
                int wd = anchorWd + (int) Math.round(
                        (blocks.get(i).cx() - hx[anchorWd]) / pitch);
                out[i] = Math.max(1, Math.min(7, wd));
                inferred[i] = out[i] != anchorWd;
            }
            return out;
        }

        // No usable header: cluster block centres into columns and map
        // left-to-right starting at Monday (preview marks these
        // inferred). Gaps between clusters much wider than a block
        // probably contain an empty weekday column, so quantise the
        // cluster spacing by the typical block width instead of just
        // counting clusters (Mon/Wed/Fri-only tables).
        List<Integer> centres = clusterCentres(blocks);
        List<Integer> ws = new ArrayList<>();
        for (BlockDetector.Block blk : blocks) ws.add(blk.width());
        int typicalW = Math.max(1, medianInt(ws));
        int[] colWd = new int[centres.size()];
        for (int k = 0; k < centres.size(); k++) {
            if (k == 0) {
                colWd[k] = 1;
            } else {
                int diff = centres.get(k) - centres.get(k - 1);
                int steps = 1;
                if (diff > 1.55 * typicalW) {
                    steps = Math.max(1, (int) Math.round(
                            diff / (typicalW * 1.10)));
                }
                colWd[k] = colWd[k - 1] + steps;
            }
        }
        for (int i = 0; i < n; i++) {
            int best = 0, bestD = Integer.MAX_VALUE;
            for (int k = 0; k < centres.size(); k++) {
                int d = Math.abs(centres.get(k) - blocks.get(i).cx());
                if (d < bestD) { bestD = d; best = k; }
            }
            out[i] = Math.min(7, colWd[best]);
            inferred[i] = true;
        }
        return out;
    }

    /**
     * A lone weekday anchor is trusted only if it sits above the grid
     * columns; a hamburger-menu icon OCR'd as "三" in a browser toolbar
     * must not poison weekday inference (fall through to clustering).
     */
    private static boolean singleAnchorPlausible(
            List<BlockDetector.Block> blocks, int[] hx, boolean[] hFound,
            int imgW) {
        int anchorWd = -1;
        for (int wd = 1; wd <= 7; wd++) if (hFound[wd]) anchorWd = wd;
        if (anchorWd < 0) return false;
        int gridLeft = Integer.MAX_VALUE, gridRight = Integer.MIN_VALUE;
        List<Integer> ws = new ArrayList<>();
        for (BlockDetector.Block b : blocks) {
            gridLeft = Math.min(gridLeft, b.left);
            gridRight = Math.max(gridRight, b.right);
            ws.add(b.width());
        }
        double pitch = Math.max(imgW * 0.05, medianInt(ws) * 1.08);
        return hx[anchorWd] >= gridLeft - pitch
                && hx[anchorWd] <= gridRight + pitch;
    }

    private static double[] fitWeekdayLine(int[] hx, boolean[] hFound) {
        return fitWeekdayLine(hx, hFound, -1);
    }

    private static double[] fitWeekdayLine(int[] hx, boolean[] hFound,
                                           int skipWd) {
        double sx = 0, sy = 0, sxx = 0, sxy = 0;
        int cnt = 0;
        for (int wd = 1; wd <= 7; wd++) if (hFound[wd] && wd != skipWd) {
            sx += wd; sy += hx[wd]; sxx += wd * wd; sxy += wd * hx[wd];
            cnt++;
        }
        double denom = cnt * sxx - sx * sx;
        double a = denom == 0 ? 100 : (cnt * sxy - sx * sy) / denom;
        double b = cnt == 0 ? 0 : (sy - a * sx) / cnt;
        return new double[]{a, b};
    }

    private static double fitResidual(int[] hx, boolean[] hFound,
                                      double[] fit, int skipWd) {
        double sum = 0;
        int cnt = 0;
        for (int wd = 1; wd <= 7; wd++) if (hFound[wd] && wd != skipWd) {
            double r = hx[wd] - (fit[0] * wd + fit[1]);
            sum += r * r;
            cnt++;
        }
        return cnt == 0 ? 0 : Math.sqrt(sum / cnt);
    }

    private static List<Integer> clusterCentres(List<BlockDetector.Block> blocks) {
        List<Integer> xs = new ArrayList<>();
        int typicalW = 0;
        for (BlockDetector.Block b : blocks) {
            xs.add(b.cx());
            typicalW += b.width();
        }
        typicalW = blocks.isEmpty() ? 100 : typicalW / blocks.size();
        xs.sort(null);
        List<List<Integer>> clusters = new ArrayList<>();
        for (int x : xs) {
            if (!clusters.isEmpty()) {
                List<Integer> last = clusters.get(clusters.size() - 1);
                int mean = 0;
                for (int v : last) mean += v;
                mean /= last.size();
                if (Math.abs(x - mean) <= typicalW * 0.55) { last.add(x); continue; }
            }
            List<Integer> c = new ArrayList<>();
            c.add(x);
            clusters.add(c);
        }
        // More than 7 clusters: merge closest neighbours.
        while (clusters.size() > 7) {
            int bestK = 0, bestD = Integer.MAX_VALUE;
            for (int k = 0; k + 1 < clusters.size(); k++) {
                int d = meanOf(clusters.get(k + 1)) - meanOf(clusters.get(k));
                if (d < bestD) { bestD = d; bestK = k; }
            }
            clusters.get(bestK).addAll(clusters.get(bestK + 1));
            clusters.remove(bestK + 1);
        }
        List<Integer> out = new ArrayList<>();
        for (List<Integer> c : clusters) out.add(meanOf(c));
        return out;
    }

    private static int meanOf(List<Integer> v) {
        int s = 0;
        for (int x : v) s += x;
        return v.isEmpty() ? 0 : s / v.size();
    }

    private static int headerWeekday(String text) {
        String t = text.trim().replaceAll("\\s", "");
        if (t.length() == 1 && WD_CHARS.indexOf(t.charAt(0)) >= 0) {
            return weekdayIndex(t.charAt(0));
        }
        Matcher m = WEEKDAY_PAT.matcher(t);
        // "周一", "星期一", also with a date suffix: "周一12/23",
        // "周一(12月23日)". Must start with the weekday label.
        if (m.find() && m.start() == 0 && t.length() <= 12) {
            return weekdayIndex(m.group(1).charAt(0));
        }
        String low = t.toLowerCase();
        String[] en = {"mon", "tue", "wed", "thu", "fri", "sat", "sun"};
        for (int i = 0; i < en.length; i++) {
            if (low.startsWith(en[i]) && t.length() <= 9) return i + 1;
        }
        return 0;
    }

    // ---------- time inference from left-gutter anchors ----------

    /**
     * Returns {startMin, endMin} per block from gutter time anchors
     * (piecewise-linear y->minutes, snapped to anchor times), or null
     * entries when no usable anchors exist. Sets inferred[] flags.
     */
    public static int[][] inferTimes(List<BlockDetector.Block> blocks,
                                     List<OcrLine> lines, int imgW, int imgH,
                                     boolean[] inferred) {
        int n = blocks.size();
        int[][] out = new int[n][];
        if (n == 0) return out;
        int gridLeft = Integer.MAX_VALUE;
        int gridTop = Integer.MAX_VALUE;
        for (BlockDetector.Block b : blocks) {
            gridLeft = Math.min(gridLeft, b.left);
            gridTop = Math.min(gridTop, b.top);
        }

        List<int[]> anchors = new ArrayList<>(); // {y, minutes}
        List<int[]> sectionAnchors = new ArrayList<>(); // {y, start, end}
        for (OcrLine l : lines) {
            if (l.right > gridLeft + imgW * 0.02) continue; // must be in gutter
            // The status-bar clock of a full-screen screenshot sits in
            // the top-left corner and reads as a gutter time; real
            // gutter labels are never far above the first course row.
            if (l.cy() < gridTop - imgH * 0.10) continue;
            String t = l.text.trim();
            // Section-only gutter: "1-2节" / "第1节" (no clock times).
            if (t.length() <= 8) {
                Matcher sm = SECTION_RANGE.matcher(t);
                if (sm.find()) {
                    int a = Integer.parseInt(sm.group(1));
                    int b = Integer.parseInt(sm.group(2));
                    if (a >= 1 && b >= a && b <= PERIODS.length) {
                        sectionAnchors.add(new int[]{l.cy(),
                                PERIODS[a - 1][0], PERIODS[b - 1][1]});
                        continue;
                    }
                }
                Matcher so = SECTION_ONE.matcher(t);
                if (so.find()) {
                    int a = Integer.parseInt(so.group(1));
                    if (a >= 1 && a <= PERIODS.length) {
                        sectionAnchors.add(new int[]{l.cy(),
                                PERIODS[a - 1][0], PERIODS[a - 1][1]});
                        continue;
                    }
                }
            }
            // Range label centred in the row: "08:00-09:40".
            Matcher rm = TIME_RANGE.matcher(t);
            if (rm.find() && t.length() <= 14) {
                int st = Integer.parseInt(rm.group(1)) * 60
                        + Integer.parseInt(rm.group(2));
                int en = Integer.parseInt(rm.group(3)) * 60
                        + Integer.parseInt(rm.group(4));
                if (st >= 5 * 60 && en > st && en <= 23 * 60 + 59) {
                    anchors.add(new int[]{l.cy() - 1, st});
                    anchors.add(new int[]{l.cy() + 1, en});
                    continue;
                }
            }
            Matcher m = TIME_ONE.matcher(t);
            boolean timeFound = m.find();
            if ((!timeFound || t.length() > 8)
                    && t.matches("\\d{1,2}[. ]\\d{2}")) {
                // OCR read the colon as '.' or space: "08.30".
                String[] parts = t.split("[. ]");
                int mins = Integer.parseInt(parts[0]) * 60
                        + Integer.parseInt(parts[1]);
                if (mins >= 5 * 60 && mins <= 23 * 60) {
                    anchors.add(new int[]{l.cy(), mins});
                }
                continue;
            }
            if (!timeFound || t.length() > 8) continue;
            int mins = Integer.parseInt(m.group(1)) * 60
                    + Integer.parseInt(m.group(2));
            if (mins >= 5 * 60 && mins <= 23 * 60) {
                anchors.add(new int[]{l.cy(), mins});
            }
        }
        Collections.sort(anchors, new Comparator<int[]>() {
            @Override public int compare(int[] x, int[] y) {
                return Integer.compare(x[0], y[0]);
            }
        });
        // Keep the longest strictly increasing (y, minutes)
        // subsequence. A greedy first-wins pass lets one stray anchor
        // (status-bar clock, sidebar time) evict every real gutter
        // label below it; the longest chain is the real gutter.
        List<int[]> clean = longestIncreasingAnchors(anchors);
        if (clean.size() < 3) {
            if (sectionAnchors.size() >= 3) {
                return inferFromSections(blocks, sectionAnchors, inferred);
            }
            for (int i = 0; i < n; i++) inferred[i] = true;
            return out;
        }

        // Period structure from anchor pairs (start,end,start,end,...):
        // class duration + break, used for bottom-cropped blocks.
        int classDur = 45, breakDur = 10;
        boolean breaksObserved = false;
        double pitchY = 0;
        if (clean.size() >= 4) {
            List<Integer> durs = new ArrayList<>(), breaks = new ArrayList<>();
            List<Integer> pitches = new ArrayList<>();
            for (int i = 0; i + 1 < clean.size(); i += 2) {
                int d = clean.get(i + 1)[1] - clean.get(i)[1];
                if (d >= 25 && d <= 70) durs.add(d);
                if (i + 2 < clean.size()) {
                    int br = clean.get(i + 2)[1] - clean.get(i + 1)[1];
                    if (br >= 0 && br <= 40) breaks.add(br);
                    pitches.add(clean.get(i + 2)[0] - clean.get(i)[0]);
                }
            }
            if (!durs.isEmpty()) classDur = medianInt(durs);
            if (!breaks.isEmpty()) {
                breakDur = medianInt(breaks);
                breaksObserved = true;
            }
            if (!pitches.isEmpty()) pitchY = medianInt(pitches);
        }

        // Period-pair mode: gutter anchors come in (start,end) pairs
        // with real breaks between periods. Block tops/bottoms align
        // with period row edges, which sit at fixed offsets from the
        // start/end labels (labels are stacked under the section
        // number), so assign whole periods instead of interpolating.
        boolean periodMode = clean.size() >= 4 && pitchY > 0
                && breaksObserved && breakDur >= 3
                && classDur >= 25 && classDur <= 70;
        if (periodMode) {
            int pairs = clean.size() / 2;
            for (int i = 0; i < n; i++) {
                BlockDetector.Block b = blocks.get(i);
                int first = 0, bestD = Integer.MAX_VALUE;
                for (int k = 0; k < pairs; k++) {
                    int rowTop = (int) (clean.get(2 * k)[0] - 0.48 * pitchY);
                    int d = Math.abs(b.top - rowTop);
                    if (d < bestD) { bestD = d; first = k; }
                }
                int periods = Math.max(1,
                        (int) Math.round(b.height() / pitchY));
                int lastByBottom = first;
                bestD = Integer.MAX_VALUE;
                for (int k = first; k < pairs; k++) {
                    int rowBottom = (int) (clean.get(2 * k + 1)[0] + 0.27 * pitchY);
                    int d = Math.abs(b.bottom - rowBottom);
                    if (d < bestD) { bestD = d; lastByBottom = k; }
                }
                int last = Math.max(first + periods - 1, lastByBottom);
                int start = clean.get(2 * first)[1];
                int end = last < pairs
                        ? clean.get(2 * last + 1)[1]
                        : start + (last - first + 1) * classDur
                                + (last - first) * breakDur;
                out[i] = new int[]{start, end};
                inferred[i] = true;
            }
            return out;
        }

        // Median anchor spacing, for nearest-anchor start assignment.
        List<Integer> spacings = new ArrayList<>();
        for (int i = 0; i + 1 < clean.size(); i++) {
            spacings.add(clean.get(i + 1)[0] - clean.get(i)[0]);
        }
        int anchorSpacing = spacings.isEmpty() ? 0 : medianInt(spacings);
        List<Integer> blockHs = new ArrayList<>();
        for (BlockDetector.Block blk : blocks) blockHs.add(blk.height());
        int medianBlockH = blockHs.isEmpty() ? 0 : medianInt(blockHs);
        for (int i = 0; i < n; i++) {
            BlockDetector.Block b = blocks.get(i);
            int start = snapToAnchor(mapY(clean, b.top), clean, 20);
            // A start label near the block's top edge is a stronger
            // signal than linear interpolation (which lunch gaps and
            // missing labels distort).
            int probe = b.top + (int) (0.15 * b.height());
            int[] nearest = null;
            int nearestD = Integer.MAX_VALUE;
            for (int[] a : clean) {
                int d = Math.abs(a[0] - probe);
                if (d < nearestD) { nearestD = d; nearest = a; }
            }
            if (nearest != null && anchorSpacing > 0
                    && nearestD <= 0.4 * anchorSpacing) {
                start = nearest[1];
            }
            int end = snapToAnchor(mapY(clean, b.bottom), clean, 12);
            boolean croppedBottom = b.bottom > imgH * 0.90
                    && pitchY > 0 && end - start < classDur + breakDur;
            // Interpolation across lunch gaps / missing labels can
            // stretch a normal block to 3+ hours; a block of typical
            // height is almost always a ~100-minute double period.
            if (end - start > 112 && b.height() <= 1.35 * medianBlockH) {
                end = start + 100;
            }
            if (croppedBottom || end <= start) {
                int periods = pitchY > 0
                        ? Math.max(1, (int) Math.round(b.height() / pitchY)) : 2;
                end = start + periods * classDur + (periods - 1) * breakDur;
            }
            if (end <= start) end = start + 2 * classDur + breakDur;
            out[i] = new int[]{start, end};
            inferred[i] = true; // row-inferred unless block text overrides
        }
        return out;
    }

    /** Longest subsequence with strictly increasing minutes. */
    private static List<int[]> longestIncreasingAnchors(
            List<int[]> anchors) {
        int n = anchors.size();
        List<int[]> out = new ArrayList<>();
        if (n == 0) return out;
        int[] len = new int[n];
        int[] parent = new int[n];
        int best = 0;
        for (int i = 0; i < n; i++) {
            len[i] = 1;
            parent[i] = -1;
            for (int j = 0; j < i; j++) {
                if (anchors.get(j)[1] < anchors.get(i)[1]
                        && anchors.get(j)[0] < anchors.get(i)[0]
                        && len[j] + 1 > len[i]) {
                    len[i] = len[j] + 1;
                    parent[i] = j;
                }
            }
            if (len[i] > len[best]) best = i;
        }
        List<int[]> rev = new ArrayList<>();
        for (int i = best; i >= 0; i = parent[i]) rev.add(anchors.get(i));
        for (int i = rev.size() - 1; i >= 0; i--) out.add(rev.get(i));
        return out;
    }

    /**
     * Section-only gutter ("1-2节" per row): assign each block to the
     * nearest section row(s); clock times come from the default period
     * table, so results are marked inferred.
     */
    private static int[][] inferFromSections(
            List<BlockDetector.Block> blocks, List<int[]> sections,
            boolean[] inferred) {
        Collections.sort(sections, new Comparator<int[]>() {
            @Override public int compare(int[] x, int[] y) {
                return Integer.compare(x[0], y[0]);
            }
        });
        List<int[]> clean = new ArrayList<>();
        for (int[] a : sections) {
            if (!clean.isEmpty()
                    && a[1] <= clean.get(clean.size() - 1)[1]) continue;
            clean.add(a);
        }
        int[][] out = new int[blocks.size()][];
        if (clean.size() < 2) {
            for (int i = 0; i < blocks.size(); i++) inferred[i] = true;
            return out;
        }
        List<Integer> pitches = new ArrayList<>();
        for (int i = 0; i + 1 < clean.size(); i++) {
            pitches.add(clean.get(i + 1)[0] - clean.get(i)[0]);
        }
        int pitch = Math.max(1, medianInt(pitches));
        int classDur = clean.get(0)[2] - clean.get(0)[1];
        int breakDur = clean.size() > 1
                ? Math.max(0, clean.get(1)[1] - clean.get(0)[2]) : 10;
        for (int i = 0; i < blocks.size(); i++) {
            BlockDetector.Block b = blocks.get(i);
            int probe = b.top + (int) (0.35 * pitch);
            int first = 0, bestD = Integer.MAX_VALUE;
            for (int k = 0; k < clean.size(); k++) {
                int d = Math.abs(clean.get(k)[0] - probe);
                if (d < bestD) { bestD = d; first = k; }
            }
            int periods = Math.max(1, (int) Math.round(
                    (double) b.height() / pitch));
            int last = first + periods - 1;
            int start = clean.get(first)[1];
            int end = last < clean.size() ? clean.get(last)[2]
                    : start + periods * classDur + (periods - 1) * breakDur;
            out[i] = new int[]{start, end};
            inferred[i] = true;
        }
        return out;
    }

    private static int mapY(List<int[]> anchors, int y) {
        int m = anchors.size();
        if (y <= anchors.get(0)[0]) {
            double slope = slope(anchors.get(0), anchors.get(1));
            return (int) Math.round(anchors.get(0)[1] + (y - anchors.get(0)[0]) * slope);
        }
        if (y >= anchors.get(m - 1)[0]) {
            double slope = slope(anchors.get(m - 2), anchors.get(m - 1));
            return (int) Math.round(anchors.get(m - 1)[1]
                    + (y - anchors.get(m - 1)[0]) * slope);
        }
        for (int i = 0; i + 1 < m; i++) {
            int[] a = anchors.get(i), b = anchors.get(i + 1);
            if (y >= a[0] && y <= b[0]) {
                double f = (double) (y - a[0]) / Math.max(1, b[0] - a[0]);
                return (int) Math.round(a[1] + f * (b[1] - a[1]));
            }
        }
        return anchors.get(m - 1)[1];
    }

    private static double slope(int[] a, int[] b) {
        double s = (double) (b[1] - a[1]) / Math.max(1, b[0] - a[0]);
        return Math.max(0.05, Math.min(2.0, s));
    }

    private static int snapToAnchor(int mins, List<int[]> anchors, int tol) {
        int best = mins, bestD = Integer.MAX_VALUE;
        for (int[] a : anchors) {
            int d = Math.abs(a[1] - mins);
            if (d < bestD) { bestD = d; best = a[1]; }
        }
        return bestD <= tol ? best : (int) (Math.round(mins / 5.0) * 5);
    }

    private static int medianInt(List<Integer> v) {
        v.sort(null);
        return v.get(v.size() / 2);
    }

    /**
     * Whole-image OCR sometimes merges the code lines of two adjacent
     * cells into one line ("MATH2010-L01CS2101-L01"). If a line holds
     * two course codes, keep only the segment whose estimated centre
     * falls inside this block.
     */
    private static String splitMergedCode(OcrLine l, BlockDetector.Block blk) {
        String t = l.text.trim();
        Pattern anyCode = Pattern.compile(
                "([A-Z]{2,5}|[A-Z][A-Z0-9]{1,3}[A-Z])\\s?(\\d{3,4})"
                        + "\\s*[-–—]?\\s*"
                        + "([A-Z]{2,3}[0-9]{1,2}(?![0-9A-Z])"
                        + "|[A-Z][0-9]{1,2}(?![0-9])|[A-Z](?![0-9]))?");
        Matcher m = anyCode.matcher(t);
        List<Integer> starts = new ArrayList<>();
        List<String> segs = new ArrayList<>();
        while (m.find()) {
            if (!m.group(1).matches(".*[A-Z].*")) continue;
            starts.add(m.start());
            segs.add(m.group());
        }
        if (segs.size() < 2) return t;
        int lineW = Math.max(1, l.right - l.left);
        String best = segs.get(0);
        int bestD = Integer.MAX_VALUE;
        for (int i = 0; i < segs.size(); i++) {
            int segCx = l.left + (int) ((starts.get(i)
                    + segs.get(i).length() / 2.0) / Math.max(1, t.length())
                    * lineW);
            int d = Math.abs(segCx - blk.cx());
            if (d < bestD) { bestD = d; best = segs.get(i); }
        }
        return best;
    }

    /**
     * Split block text holding several English-code courses into one
     * segment per course (segment starts at its code line; any stray
     * lines above the first code stay with the first course).
     */
    private static List<String> splitCodeSegments(String text) {
        List<String> lines = new ArrayList<>();
        for (String ln : text.split("\n")) {
            String t = ln.trim();
            if (!t.isEmpty()) lines.add(t);
        }
        List<Integer> starts = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Matcher m = CODE_PAT.matcher(lines.get(i));
            if (m.find() && m.group(1).matches(".*[A-Z].*")) {
                starts.add(i);
            }
        }
        List<String> out = new ArrayList<>();
        if (starts.size() < 2) {
            out.add(text);
            return out;
        }
        for (int k = 0; k < starts.size(); k++) {
            int from = k == 0 ? 0 : starts.get(k);
            int to = k + 1 < starts.size() ? starts.get(k + 1)
                    : lines.size();
            StringBuilder sb = new StringBuilder();
            for (int i = from; i < to; i++) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(lines.get(i));
            }
            out.add(sb.toString());
        }
        return out;
    }

    /** Normalised identity for de-duplication: code/name without
     *  spacing, punctuation or the Lecture/Tutorial type word, so the
     *  same course read slightly differently in two cells still
     *  counts as one. */
    private static String dedupKey(Candidate c) {
        String k = c.name.toUpperCase()
                .replaceAll("[^A-Z0-9\\u4e00-\\u9fa5]", "");
        for (String type : new String[]{"LECTURE", "TUTORIAL",
                "LABORATORY", "SEMINAR", "CLASSWORK", "EXERCISE", "LAB"}) {
            if (k.endsWith(type) && k.length() > type.length()) {
                k = k.substring(0, k.length() - type.length());
                break;
            }
        }
        return k;
    }

    private static boolean sameCourse(Candidate a, Candidate b) {
        return a.weekday == b.weekday
                && Math.abs(a.startMin - b.startMin) <= 5
                && !dedupKey(a).isEmpty()
                && dedupKey(a).equals(dedupKey(b));
    }

    private static int candidateScore(Candidate c) {
        return c.confidence
                + (c.room.isEmpty() ? 0 : 10 + Math.min(10, c.room.length()))
                + (c.endMin > c.startMin ? 5 : 0);
    }

    // ---------- assemble candidates from blocks + per-block OCR ----------

    public static List<Candidate> assemble(List<BlockDetector.Block> blocks,
                                           List<String> blockTexts,
                                           List<OcrLine> wholeLines,
                                           int imgW, int imgH) {
        List<BlockDetector.Block> gridBlocks =
                filterToGrid(blocks, wholeLines, imgW, imgH);
        if (gridBlocks.size() != blocks.size()) {
            List<String> gridTexts = new ArrayList<>();
            for (BlockDetector.Block gb : gridBlocks) {
                int idx = -1;
                for (int i = 0; i < blocks.size(); i++) {
                    if (blocks.get(i) == gb) { idx = i; break; }
                }
                gridTexts.add(idx >= 0 && idx < blockTexts.size()
                        ? blockTexts.get(idx) : "");
            }
            blocks = gridBlocks;
            blockTexts = gridTexts;
        }
        int n = blocks.size();
        boolean[] wdInf = new boolean[n];
        boolean[] timeInf = new boolean[n];
        int[] weekdays = inferWeekdays(blocks, wholeLines, imgW, imgH, wdInf);
        int[][] times = inferTimes(blocks, wholeLines, imgW, imgH, timeInf);

        List<Candidate> out = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String cropText = i < blockTexts.size() ? blockTexts.get(i) : "";
            // Whole-image OCR lines whose centre falls inside this block
            // are usually cleaner than a tight crop (no clipped first
            // line); the per-block crop OCR is the fallback/supplement.
            BlockDetector.Block blk = blocks.get(i);
            List<OcrLine> inside = new ArrayList<>();
            for (OcrLine l : wholeLines) {
                if (l.cy() < blk.top || l.cy() > blk.bottom
                        || l.text.trim().isEmpty()) continue;
                int overlap = Math.min(l.right, blk.right)
                        - Math.max(l.left, blk.left);
                boolean centreIn = l.cx() >= blk.left && l.cx() <= blk.right;
                // Also take lines that start inside the block and mostly
                // overlap it (OCR merged this cell's line with the
                // neighbouring cell's; split below).
                boolean startsIn = l.left >= blk.left - 4
                        && l.left <= blk.right
                        && overlap >= 0.35 * Math.max(1, l.right - l.left);
                if (centreIn || startsIn) {
                    inside.add(new OcrLine(splitMergedCode(l, blk),
                            l.left, l.top, l.right, l.bottom));
                }
            }
            Collections.sort(inside, new Comparator<OcrLine>() {
                @Override public int compare(OcrLine x, OcrLine y) {
                    return x.cy() != y.cy()
                            ? Integer.compare(x.cy(), y.cy())
                            : Integer.compare(x.cx(), y.cx());
                }
            });
            StringBuilder ib = new StringBuilder();
            for (OcrLine l : inside) {
                if (ib.length() > 0) ib.append('\n');
                ib.append(l.text.trim());
            }
            String insideText = ib.toString();
            String text;
            boolean insideRich = inside.size() >= 2
                    && (insideText.contains("@") || insideText.contains("＠")
                        || CODE_PAT.matcher(insideText).find()
                        || TIME_RANGE.matcher(insideText).find());
            if (insideRich) text = insideText;
            else if (cropText.trim().length() >= insideText.trim().length()) {
                text = cropText;
            } else text = insideText;
            // One detected block can still hold two stacked courses
            // (an orange "overlap" cell listing both tutorials) when
            // splitStacked had no whole-image lines to cut on; split
            // the block text at each course-code line instead.
            for (String segment : splitCodeSegments(text)) {
                Candidate c = parseBlockText(segment);
                c.weekday = weekdays[i];
                c.weekdayInferred = wdInf[i];
                boolean defaultTime = false;
                if (c.startMin < 0) {
                    if (times[i] != null) {
                        c.startMin = times[i][0];
                        c.endMin = times[i][1];
                        c.timeInferred = true;
                    } else {
                        c.startMin = 8 * 60;
                        c.endMin = 9 * 60 + 40;
                        c.timeInferred = true;
                        defaultTime = true;
                        c.confidence = Math.min(c.confidence, 50);
                    }
                }
                if (c.name.isEmpty()) {
                    c.name = "未识别课程";
                    c.confidence = Math.min(c.confidence, 30);
                }
                if (c.weekdayInferred) {
                    c.confidence = Math.min(c.confidence, 80);
                }
                if (c.timeInferred) c.confidence = Math.min(c.confidence, 85);
                // Page furniture that survived block detection (a
                // highlighted sidebar item, an empty cell fragment)
                // yields no explicit/gutter time, no room, no course
                // code and no Chinese name. A real course keeps at
                // least one of those.
                if (defaultTime && c.room.isEmpty()
                        && !c.name.matches(".*[\\u4e00-\\u9fa5].*")
                        && !CODE_PAT.matcher(c.name).find()) {
                    continue;
                }
                out.add(c);
            }
        }
        // Drop duplicates (split artifacts, and the same course
        // listed both in its own cell and inside an overlap cell),
        // keeping the better-read copy.
        List<Candidate> dedup = new ArrayList<>();
        for (Candidate c : out) {
            Candidate dup = null;
            for (Candidate d : dedup) {
                if (sameCourse(d, c)) { dup = d; break; }
            }
            if (dup == null) dedup.add(c);
            else if (candidateScore(c) > candidateScore(dup)) {
                dedup.set(dedup.indexOf(dup), c);
            }
        }
        Collections.sort(dedup, new Comparator<Candidate>() {
            @Override public int compare(Candidate x, Candidate y) {
                return x.weekday != y.weekday
                        ? Integer.compare(x.weekday, y.weekday)
                        : Integer.compare(x.startMin, y.startMin);
            }
        });
        return dedup;
    }

}
