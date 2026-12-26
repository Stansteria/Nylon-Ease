package com.lzg.studentschedule;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Structure-first timetable block detection (pure Java, desktop-testable).
 *
 * Course cells in timetable screenshots are coloured blocks on a paler
 * background. Detection runs in up to three passes:
 *   1. Strict chroma/saturation threshold (saturated/pastel blocks).
 *   2. Relaxed chroma threshold, keeping only extra blocks that look
 *      like the strict ones and align with their grid (very pale blocks
 *      on a near-white background; on a tinted gradient background the
 *      relaxed mask floods and simply adds nothing).
 *   3. Only when almost nothing was found: deviation from the per-row
 *      background colour estimated from the left gutter strip (pale or
 *      grey blocks on a flat background), accepted only if the result
 *      forms a plausible grid.
 * Each pass erodes slightly to break JPEG bridges, takes connected
 * components (colour-aware: neighbouring pixels whose colours differ
 * sharply belong to different cells, so touching cells of different
 * colours stay separate), then splits over-wide components (several
 * columns of same-colour cells fused together) into column strips
 * using the median width of isolated blocks as the column estimate.
 *
 * One returned Block == one course cell. Weekday/time are inferred later
 * from block coordinates (see TimetableParser), text is OCR'd per block.
 */
public final class BlockDetector {
    private BlockDetector() {}

    public static final class Block {
        public int left, top, right, bottom; // right/bottom exclusive-ish
        public double fillRatio;
        public boolean fromSplit; // strip cut from a fused wide component
        public Block(int l, int t, int r, int b) {
            left = l; top = t; right = r; bottom = b;
        }
        public int width() { return right - left; }
        public int height() { return bottom - top; }
        public int cx() { return (left + right) / 2; }
        public int cy() { return (top + bottom) / 2; }
        @Override public String toString() {
            return "Block(" + left + "," + top + "-" + right + "," + bottom + ")";
        }
    }

    private static final class Comp {
        int minX, minY, maxX, maxY, area;
        // Encoded y*w+x in downscaled space, kept for splitting.
        // Primitive array: a relaxed-mask background flood can hold
        // most of the image and must not box half a million Integers.
        int[] pixels = new int[256];
        int pixelCount;
    }

    /**
     * @param argb row-major ARGB pixels, length w*h
     */
    public static List<Block> detect(int[] argb, int w, int h) {
        if (argb == null || w <= 0 || h <= 0) return new ArrayList<>();
        // Downscale by sampling so the long side is <= ~1500 px. Erosion
        // below then corresponds to a few original pixels.
        int step = 1;
        while (Math.max(w, h) / step > 1500) step++;
        int sw = (w + step - 1) / step, sh = (h + step - 1) / step;
        int[] sampled = new int[sw * sh];
        for (int y = 0; y < sh; y++) {
            int srcY = Math.min(h - 1, y * step);
            for (int x = 0; x < sw; x++) {
                sampled[y * sw + x] =
                        argb[srcY * w + Math.min(w - 1, x * step)];
            }
        }

        // Erosion breaks thin bridges between touching cells, but the
        // right amount depends on the image: two passes at downscale
        // step >= 2 erode 4+ original pixels and tear text-dense
        // narrow cells apart (the text fills the cell width, so the
        // only coloured bridges are thin strips between text lines;
        // CUHK CUSIS green cells fragmented and courses vanished),
        // while one pass can leave touching pastel cells fused
        // through their gridlines. At step >= 2 run both and keep
        // the more grid-like block set (see blockSetScore).
        List<Block> out;
        if (step >= 2) {
            List<Block> gentle = detectWithErosions(
                    sampled, sw, sh, step, w, h, 1);
            List<Block> strong = detectWithErosions(
                    sampled, sw, sh, step, w, h, 2);
            out = blockSetScore(gentle) > blockSetScore(strong)
                    ? gentle : strong;
        } else {
            out = detectWithErosions(sampled, sw, sh, step, w, h, 2);
        }

        Collections.sort(out, new Comparator<Block>() {
            @Override public int compare(Block a, Block b) {
                if (a.top != b.top) return Integer.compare(a.top, b.top);
                return Integer.compare(a.left, b.left);
            }
        });
        return out;
    }

    private static List<Block> detectWithErosions(int[] sampled, int sw,
            int sh, int step, int w, int h, int erosions) {
        // Pass 1: strict. Pastel course blocks: chroma >= ~38,
        // saturation >= ~0.2. mx >= 62 (not 90) keeps dark saturated
        // blocks (deep green/navy fills with white text).
        List<Block> strict = detectMask(
                chromaMask(sampled, 38, 5, 62), sampled, sw, sh, step, w, h,
                erosions);

        // Pass 2: relaxed chroma for very pale blocks. Only additions
        // that resemble and align with the strict grid are kept, so a
        // tinted background flooding the relaxed mask adds nothing.
        List<Block> relaxed = detectMask(
                chromaMask(sampled, 12, 22, 62), sampled, sw, sh, step, w, h,
                erosions);
        List<Block> out;
        if (strict.size() < 3 && gridLike(relaxed)) {
            out = relaxed;
        } else {
            out = mergeRelaxed(strict, relaxed);
        }

        // Pass 3: grey/pale blocks on a flat background (no chroma to
        // threshold on). Deviation from the row background colour.
        if (out.size() < 3) {
            List<Block> dev = detectMask(deviationMask(sampled, sw, sh),
                    sampled, sw, sh, step, w, h, erosions);
            if (gridLike(dev)) out = dev;
        }
        return out;
    }

    /**
     * How grid-like a block set is, for choosing between erosion
     * levels: course cells share a column width, so width outliers
     * (fragments of a torn cell, fused multi-column blobs) and
     * heavily overlapping blocks (duplicate/fragment pairs) score
     * badly. Height is not judged: a tall fused stack is legitimate
     * (splitStacked cuts it later), as is a multi-slot course.
     */
    private static double blockSetScore(List<Block> blocks) {
        if (blocks.isEmpty()) return -1;
        List<Integer> ws = new ArrayList<>();
        for (Block b : blocks) ws.add(b.width());
        int medW = median(ws);
        double score = 0;
        for (Block b : blocks) {
            double ratio = medW > 0 ? (double) b.width() / medW : 0;
            if (ratio >= 0.7 && ratio <= 1.5) score += 1;
            else if (ratio >= 0.55 && ratio <= 1.8) score += 0.2;
            else score -= 1;
            score += 0.3 * b.fillRatio;
        }
        for (int i = 0; i < blocks.size(); i++) {
            for (int j = i + 1; j < blocks.size(); j++) {
                double ov = iou(blocks.get(i), blocks.get(j));
                if (ov > 0.15) score -= 2 * ov;
            }
        }
        return score;
    }

    /** chroma >= minChroma, saturation >= 1/satDiv, max channel >= minMx. */
    private static boolean[] chromaMask(int[] sampled, int minChroma,
                                        int satDiv, int minMx) {
        boolean[] mask = new boolean[sampled.length];
        for (int i = 0; i < sampled.length; i++) {
            int px = sampled[i];
            int r = (px >> 16) & 0xFF, g = (px >> 8) & 0xFF, b = px & 0xFF;
            int mx = Math.max(r, Math.max(g, b));
            int mn = Math.min(r, Math.min(g, b));
            int chroma = mx - mn;
            mask[i] = chroma >= minChroma && mx >= minMx
                    && chroma * satDiv >= mx;
        }
        return mask;
    }

    /**
     * Pixels whose colour deviates from the background colour of their
     * row (median of the leftmost strip, vertically smoothed). Works
     * for grey blocks on white; on a strongly vignetted background it
     * floods, which the caller's grid check then rejects.
     */
    private static boolean[] deviationMask(int[] sampled, int sw, int sh) {
        int strip = Math.max(4, sw / 25);
        int[][] bg = new int[sh][3];
        int[] rs = new int[strip], gs = new int[strip], bs = new int[strip];
        for (int y = 0; y < sh; y++) {
            for (int x = 0; x < strip; x++) {
                int px = sampled[y * sw + x];
                rs[x] = (px >> 16) & 0xFF;
                gs[x] = (px >> 8) & 0xFF;
                bs[x] = px & 0xFF;
            }
            bg[y][0] = medianOf(rs);
            bg[y][1] = medianOf(gs);
            bg[y][2] = medianOf(bs);
        }
        int win = Math.max(5, sh / 60) | 1;
        int[][] smooth = new int[sh][3];
        for (int y = 0; y < sh; y++) {
            int lo = Math.max(0, y - win / 2), hi = Math.min(sh - 1, y + win / 2);
            for (int c = 0; c < 3; c++) {
                int sum = 0;
                for (int yy = lo; yy <= hi; yy++) sum += bg[yy][c];
                smooth[y][c] = sum / (hi - lo + 1);
            }
        }
        boolean[] mask = new boolean[sw * sh];
        for (int y = 0; y < sh; y++) {
            for (int x = 0; x < sw; x++) {
                int px = sampled[y * sw + x];
                int dr = ((px >> 16) & 0xFF) - smooth[y][0];
                int dg = ((px >> 8) & 0xFF) - smooth[y][1];
                int db = (px & 0xFF) - smooth[y][2];
                mask[y * sw + x] = dr * dr + dg * dg + db * db > 19 * 19;
            }
        }
        return mask;
    }

    private static int medianOf(int[] v) {
        int[] copy = Arrays.copyOf(v, v.length);
        Arrays.sort(copy);
        return copy[copy.length / 2];
    }

    /**
     * Strict blocks plus relaxed blocks that plausibly belong to their
     * grid. A relaxed block also replaces strict fragments mostly
     * inside it (a borderline-colour cell whose strict mask broke into
     * pieces around the text).
     */
    private static List<Block> mergeRelaxed(List<Block> strict,
                                            List<Block> relaxed) {
        List<Block> out = new ArrayList<>(strict);
        if (strict.isEmpty()) return out;
        List<Integer> ws = new ArrayList<>(), hs = new ArrayList<>();
        int gridLeft = Integer.MAX_VALUE, gridRight = Integer.MIN_VALUE;
        int gridTop = Integer.MAX_VALUE, gridBottom = Integer.MIN_VALUE;
        for (Block b : strict) {
            ws.add(b.width()); hs.add(b.height());
            gridLeft = Math.min(gridLeft, b.left);
            gridRight = Math.max(gridRight, b.right);
            gridTop = Math.min(gridTop, b.top);
            gridBottom = Math.max(gridBottom, b.bottom);
        }
        int medW = median(ws), medH = median(hs);
        // Relaxed blocks that directly share a column/row centre with a
        // strict block anchor their column/row as part of the grid. A
        // whole pale column (e.g. Tue/Thu pastel cells on a dark
        // background, chroma below the strict threshold) may contain
        // no strict block at all, yet its afternoon cells share a row
        // with strict cells; the morning cells in that column then
        // align through their column peers instead of being dropped.
        List<Block> anchors = new ArrayList<>();
        for (Block r : relaxed) {
            if (r.width() < 0.65 * medW || r.width() > 1.5 * medW) continue;
            if (r.height() < 0.45 * medH || r.height() > 2.4 * medH) continue;
            for (Block s : strict) {
                if (Math.abs(r.cx() - s.cx()) <= 0.5 * medW
                        || Math.abs(r.cy() - s.cy()) <= 0.5 * medH) {
                    anchors.add(r);
                    break;
                }
            }
        }
        for (Block r : relaxed) {
            if (r.width() < 0.65 * medW || r.width() > 1.5 * medW) continue;
            if (r.height() < 0.45 * medH || r.height() > 2.4 * medH) continue;
            // Must lie in/near the strict grid (rejects tinted sidebar
            // selections, nav bars and other page furniture that the
            // relaxed mask picks up). Slack covers a pale edge
            // column/row beyond an empty one.
            if (r.left < gridLeft - 2.6 * medW
                    || r.right > gridRight + 2.6 * medW
                    || r.top < gridTop - 2.6 * medH
                    || r.bottom > gridBottom + 2.6 * medH) continue;
            // Short strips cut from a wide tinted bar (sidebar
            // selection, nav bar) are furniture, not fused courses.
            if (r.fromSplit && r.height() < 0.8 * medH) continue;
            boolean aligned = false;
            double maxIou = 0;
            List<Block> fragments = new ArrayList<>();
            for (Block s : strict) {
                maxIou = Math.max(maxIou, iou(r, s));
                if (Math.abs(r.cx() - s.cx()) <= 0.5 * medW
                        || Math.abs(r.cy() - s.cy()) <= 0.5 * medH) {
                    aligned = true;
                }
                int ix = Math.max(0, Math.min(r.right, s.right)
                        - Math.max(r.left, s.left));
                int iy = Math.max(0, Math.min(r.bottom, s.bottom)
                        - Math.max(r.top, s.top));
                if ((double) ix * iy >= 0.75 * s.width() * s.height()
                        && s.width() * s.height() < r.width() * r.height()) {
                    fragments.add(s);
                }
            }
            if (!aligned) {
                for (Block a : anchors) {
                    if (a != r && (Math.abs(r.cx() - a.cx()) <= 0.5 * medW
                            || Math.abs(r.cy() - a.cy()) <= 0.5 * medH)) {
                        aligned = true;
                        break;
                    }
                }
            }
            // A relaxed block that duplicates one strict block adds
            // nothing. But one that covers two or more strict
            // fragments is repairing a cell the strict mask tore
            // apart, even if it mostly overlaps the largest fragment.
            if (!aligned || (maxIou > 0.7 && fragments.size() < 2)) {
                continue;
            }
            if (!fragments.isEmpty() && r.height() < 0.8 * medH) continue;
            // A relaxed blob swallowing several strict blocks and much
            // taller than a course is a fused stack, not a fragment
            // repair; the strict blocks are better.
            if (fragments.size() >= 2 && r.height() > 1.5 * medH) continue;
            out.removeAll(fragments);
            out.add(r);
            if (out.size() > strict.size() + 12) break;
        }
        return out;
    }

    /** Plausible course grid: enough blocks, similar widths, 2+ columns
     *  or 3+ rows. Guards the relaxed/deviation passes against floods. */
    private static boolean gridLike(List<Block> blocks) {
        if (blocks.size() < 4) return false;
        List<Integer> ws = new ArrayList<>();
        for (Block b : blocks) ws.add(b.width());
        int medW = median(ws);
        int similar = 0;
        for (Block b : blocks) {
            if (b.width() >= 0.6 * medW && b.width() <= 1.6 * medW) similar++;
        }
        if (similar < blocks.size() * 0.7) return false;
        return distinctCentres(blocks, true, 0.6 * medW) >= 2
                || distinctCentres(blocks, false, 0.6 * medW) >= 3;
    }

    private static int distinctCentres(List<Block> blocks, boolean xAxis,
                                       double minGap) {
        List<Integer> centres = new ArrayList<>();
        for (Block b : blocks) centres.add(xAxis ? b.cx() : b.cy());
        Collections.sort(centres);
        int n = 0, last = Integer.MIN_VALUE / 2;
        for (int c : centres) {
            if (c - last > minGap) { n++; last = c; }
        }
        return n;
    }

    private static List<Block> detectMask(boolean[] mask, int[] sampled,
                                          int sw, int sh, int step,
                                          int w, int h, int erosions) {
        for (int i = 0; i < erosions; i++) mask = erode(mask, sw, sh);

        List<Comp> comps = components(mask, sampled, sw, sh);

        // Initial size filtering (in original-image fractions). Very
        // wide/tall solid components are kept aside: they may be fused
        // columns / stacked rows, splittable once a typical block width
        // is known from isolated blocks.
        List<Comp> kept = new ArrayList<>();
        List<Comp> fused = new ArrayList<>();
        for (Comp c : comps) {
            double bw = (c.maxX - c.minX + 1) * (double) step / w;
            double bh = (c.maxY - c.minY + 1) * (double) step / h;
            double fill = (double) c.area
                    / ((c.maxX - c.minX + 1) * (double) (c.maxY - c.minY + 1));
            if (fill < 0.30) continue;
            if (c.area * step * step < 0.0012 * w * h) continue;
            // bh floor 0.018 (not 0.030): in a whole-page screenshot
            // the grid is a fraction of the page, so a 50-minute cell
            // can be under 3% of the image height (tablet SIS page).
            if (bw >= 0.040 && bw <= 0.45 && bh >= 0.018 && bh <= 0.55) {
                kept.add(c);
            } else if (fill >= 0.55 && bw > 0.45 && bw <= 0.98
                    && bh >= 0.030 && bh <= 0.45) {
                fused.add(c); // fused columns, split below if possible
            } else if (fill >= 0.55 && bw >= 0.040 && bw <= 0.30
                    && bh > 0.55 && bh <= 0.85) {
                kept.add(c); // tall stack; splitStacked may split by text
            }
        }
        if (kept.isEmpty()) return new ArrayList<>();

        // Typical (single-column) block width = median of non-wide comps.
        List<Integer> widths = new ArrayList<>();
        for (Comp c : kept) {
            int bw = (c.maxX - c.minX + 1) * step;
            if (bw <= 0.22 * w) widths.add(bw);
        }
        if (!widths.isEmpty()) {
            // Guard against wide header bars being split into fake
            // cells: a fused course row is about as tall as a course.
            List<Integer> heights = new ArrayList<>();
            for (Comp c : kept) heights.add((c.maxY - c.minY + 1) * step);
            int medH = median(heights);
            for (Comp c : fused) {
                int chPx = (c.maxY - c.minY + 1) * step;
                if (chPx >= 0.45 * medH && chPx >= 0.05 * h) kept.add(c);
            }
        }
        int typicalW = widths.isEmpty() ? (int) (0.12 * w) : median(widths);
        typicalW = Math.max(typicalW, (int) (0.04 * w));

        int grow = erosions * step + 2; // undo erosion on the bbox
        List<Block> out = new ArrayList<>();
        for (Comp c : kept) {
            int bw = (c.maxX - c.minX + 1) * step;
            if (bw > 1.45 * typicalW) {
                // Fused columns: split into vertical strips and take the
                // component's pixel bbox inside each strip.
                int n = Math.max(2, Math.round((float) bw / typicalW));
                double stripW = (c.maxX - c.minX + 1) / (double) n;
                for (int s = 0; s < n; s++) {
                    int sx0 = c.minX + (int) Math.round(s * stripW);
                    int sx1 = c.minX + (int) Math.round((s + 1) * stripW) - 1;
                    Block b = stripBlock(c, sx0, sx1, sw, step, grow, w, h);
                    if (b != null) out.add(b);
                }
            } else {
                out.add(toBlock(c, step, grow, w, h));
            }
        }

        // Drop near-duplicates (IoU > 0.7), keep the larger.
        Collections.sort(out, new Comparator<Block>() {
            @Override public int compare(Block a, Block b) {
                return Integer.compare(b.width() * b.height(),
                        a.width() * a.height());
            }
        });
        List<Block> dedup = new ArrayList<>();
        for (Block b : out) {
            boolean dup = false;
            for (Block d : dedup) {
                if (iou(b, d) > 0.7) { dup = true; break; }
                // Fragment mostly inside a larger block is redundant.
                int ix = Math.max(0, Math.min(b.right, d.right)
                        - Math.max(b.left, d.left));
                int iy = Math.max(0, Math.min(b.bottom, d.bottom)
                        - Math.max(b.top, d.top));
                if ((double) ix * iy >= 0.85 * b.width() * b.height()) {
                    dup = true; break;
                }
            }
            if (!dup) dedup.add(b);
        }
        return dedup;
    }

    private static Block stripBlock(Comp c, int sx0, int sx1, int sw,
                                    int step, int grow, int w, int h) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, area = 0;
        for (int i = 0; i < c.pixelCount; i++) {
            int p = c.pixels[i];
            int x = p % sw, y = p / sw;
            if (x < sx0 || x > sx1) continue;
            area++;
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
        }
        if (area == 0) return null;
        double bh = (maxY - minY + 1) * (double) step / h;
        double bw = (maxX - minX + 1) * (double) step / w;
        if (bh < 0.030 || bw < 0.030) return null;
        Block b = new Block(
                clamp(minX * step - grow, 0, w - 1),
                clamp(minY * step - grow, 0, h - 1),
                clamp((maxX + 1) * step + grow, 1, w),
                clamp((maxY + 1) * step + grow, 1, h));
        b.fillRatio = (double) area / ((maxX - minX + 1) * (double) (maxY - minY + 1));
        b.fromSplit = true;
        return b;
    }

    private static Block toBlock(Comp c, int step, int grow, int w, int h) {
        Block b = new Block(
                clamp(c.minX * step - grow, 0, w - 1),
                clamp(c.minY * step - grow, 0, h - 1),
                clamp((c.maxX + 1) * step + grow, 1, w),
                clamp((c.maxY + 1) * step + grow, 1, h));
        b.fillRatio = (double) c.area
                / ((c.maxX - c.minX + 1) * (double) (c.maxY - c.minY + 1));
        return b;
    }

    private static boolean[] erode(boolean[] m, int w, int h) {
        boolean[] out = new boolean[m.length];
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (!m[y * w + x]) continue;
                if (x > 0 && !m[y * w + x - 1]) continue;
                if (x < w - 1 && !m[y * w + x + 1]) continue;
                if (y > 0 && !m[(y - 1) * w + x]) continue;
                if (y < h - 1 && !m[(y + 1) * w + x]) continue;
                out[y * w + x] = true;
            }
        }
        return out;
    }

    /**
     * Connected components, colour-aware: a neighbour joins only if its
     * colour is close to the current pixel's, so two touching cells of
     * different colours (no gap, no gridline) stay separate while a
     * gradient-filled cell (small step-to-step change) stays whole.
     */
    private static List<Comp> components(boolean[] mask, int[] sampled,
                                         int w, int h) {
        int[] label = new int[w * h];
        List<Comp> comps = new ArrayList<>();
        int[] stack = new int[4096];
        for (int i = 0; i < mask.length; i++) {
            if (!mask[i] || label[i] != 0) continue;
            Comp c = new Comp();
            c.minX = c.maxX = i % w;
            c.minY = c.maxY = i / w;
            int sp = 0;
            stack[sp++] = i;
            label[i] = 1;
            while (sp > 0) {
                int p = stack[--sp];
                int x = p % w, y = p / w;
                c.area++;
                if (c.pixelCount == c.pixels.length) {
                    c.pixels = Arrays.copyOf(c.pixels, c.pixelCount * 2);
                }
                c.pixels[c.pixelCount++] = p;
                if (x < c.minX) c.minX = x;
                if (x > c.maxX) c.maxX = x;
                if (y < c.minY) c.minY = y;
                if (y > c.maxY) c.maxY = y;
                if (x > 0 && mask[p - 1] && label[p - 1] == 0
                        && colourClose(sampled[p], sampled[p - 1])) {
                    label[p - 1] = 1;
                    if (sp == stack.length) stack = Arrays.copyOf(stack, sp * 2);
                    stack[sp++] = p - 1;
                }
                if (x < w - 1 && mask[p + 1] && label[p + 1] == 0
                        && colourClose(sampled[p], sampled[p + 1])) {
                    label[p + 1] = 1;
                    if (sp == stack.length) stack = Arrays.copyOf(stack, sp * 2);
                    stack[sp++] = p + 1;
                }
                if (y > 0 && mask[p - w] && label[p - w] == 0
                        && colourClose(sampled[p], sampled[p - w])) {
                    label[p - w] = 1;
                    if (sp == stack.length) stack = Arrays.copyOf(stack, sp * 2);
                    stack[sp++] = p - w;
                }
                if (y < h - 1 && mask[p + w] && label[p + w] == 0
                        && colourClose(sampled[p], sampled[p + w])) {
                    label[p + w] = 1;
                    if (sp == stack.length) stack = Arrays.copyOf(stack, sp * 2);
                    stack[sp++] = p + w;
                }
            }
            // Only keep pixel lists for comps big enough to matter;
            // tiny noise comps are dropped by the caller anyway.
            if (c.area < 200) { c.pixels = new int[0]; c.pixelCount = 0; }
            comps.add(c);
        }
        return comps;
    }

    private static boolean colourClose(int a, int b) {
        int dr = ((a >> 16) & 0xFF) - ((b >> 16) & 0xFF);
        int dg = ((a >> 8) & 0xFF) - ((b >> 8) & 0xFF);
        int db = (a & 0xFF) - (b & 0xFF);
        return dr * dr + dg * dg + db * db <= 48 * 48;
    }

    private static double iou(Block a, Block b) {
        int ix = Math.max(0, Math.min(a.right, b.right) - Math.max(a.left, b.left));
        int iy = Math.max(0, Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top));
        double inter = (double) ix * iy;
        double union = (double) a.width() * a.height()
                + (double) b.width() * b.height() - inter;
        return union <= 0 ? 0 : inter / union;
    }

    private static int median(List<Integer> v) {
        Collections.sort(v);
        return v.get(v.size() / 2);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
