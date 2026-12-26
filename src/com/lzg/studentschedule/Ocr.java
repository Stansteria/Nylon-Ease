package com.lzg.studentschedule;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;

import com.google.android.gms.tasks.OnFailureListener;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;

import java.util.ArrayList;
import java.util.List;

/**
 * Structure-first timetable recognition (v0.2), fully on-device:
 *   1. Whole-image OCR -> header/gutter anchors + raw text.
 *   2. BlockDetector finds the coloured course cells from pixels
 *      (one block == one course), splitting fused columns and stacked
 *      courses.
 *   3. Each block is cropped and OCR'd separately in several
 *      preprocessing variants; the cleanest read wins
 *      (TimetableParser.pickBestBlockText).
 *   4. Weekday/time come from block coordinates vs. the anchors.
 * Falls back to the old text-only parser when no blocks are found.
 *
 * Dual recognizers (v0.18): the Chinese ML Kit model garbles English
 * timetables (injects Han characters into words, glues cells into
 * one token — seen on the user's CUSIS screenshot), while the Latin
 * model cannot read Chinese course names. Both run, whole-image
 * lines are merged by overlap keeping the cleaner read, and per-block
 * reads from both compete in the parser's scoring.
 */
public final class Ocr {
    private Ocr() {}

    public interface Callback {
        void onProgress(String message);
        void onResult(List<TimetableParser.Candidate> candidates,
                      String rawText, int blockCount);
        void onError(String message);
    }

    private static TextRecognizer chineseRecognizer;
    private static TextRecognizer latinRecognizer;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static synchronized TextRecognizer chinese() {
        if (chineseRecognizer == null) {
            chineseRecognizer = TextRecognition.getClient(
                    new ChineseTextRecognizerOptions.Builder().build());
        }
        return chineseRecognizer;
    }

    private static synchronized TextRecognizer latin() {
        if (latinRecognizer == null) {
            latinRecognizer = TextRecognition.getClient(
                    new TextRecognizerOptions.Builder().build());
        }
        return latinRecognizer;
    }

    public static void recognizeTimetable(final Bitmap bitmap,
                                          final Callback cb) {
        cb.onProgress("正在识别整张课表…");
        // Small/low-resolution images: ML Kit's detector reads them
        // far better upscaled; line coordinates are scaled back.
        final double coordScale =
                Math.max(bitmap.getWidth(), bitmap.getHeight()) < 1400
                        ? 2.0 : 1.0;
        Bitmap wholeBmp = coordScale == 1.0 ? bitmap
                : Bitmap.createScaledBitmap(bitmap,
                        bitmap.getWidth() * 2, bitmap.getHeight() * 2,
                        true);
        final InputImage image = InputImage.fromBitmap(wholeBmp, 0);
        chinese().process(image)
                .addOnSuccessListener(new OnSuccessListener<Text>() {
                    @Override public void onSuccess(final Text zhText) {
                        latin().process(image)
                                .addOnSuccessListener(
                                        new OnSuccessListener<Text>() {
                                    @Override public void onSuccess(
                                            Text enText) {
                                        startPipeline(bitmap, zhText,
                                                enText, cb, coordScale);
                                    }
                                })
                                .addOnFailureListener(
                                        new OnFailureListener() {
                                    @Override public void onFailure(
                                            Exception e) {
                                        startPipeline(bitmap, zhText,
                                                null, cb, coordScale);
                                    }
                                });
                    }
                })
                .addOnFailureListener(new OnFailureListener() {
                    @Override public void onFailure(Exception e) {
                        latin().process(image)
                                .addOnSuccessListener(
                                        new OnSuccessListener<Text>() {
                                    @Override public void onSuccess(
                                            Text enText) {
                                        startPipeline(bitmap, null,
                                                enText, cb, coordScale);
                                    }
                                })
                                .addOnFailureListener(
                                        new OnFailureListener() {
                                    @Override public void onFailure(
                                            Exception e2) {
                                        cb.onError("识别失败，请换一张更清晰"
                                                + "的图片试试");
                                    }
                                });
                    }
                });
    }

    private static void startPipeline(final Bitmap bitmap,
                                      final Text zhText,
                                      final Text enText,
                                      final Callback cb,
                                      final double coordScale) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    pipeline(bitmap, zhText, enText, cb, coordScale);
                } catch (Exception e) {
                    fail(cb, "识别失败：" + e.getMessage());
                }
            }
        }).start();
    }

    private static List<TimetableParser.OcrLine> linesOf(Text text) {
        List<TimetableParser.OcrLine> lines = new ArrayList<>();
        if (text == null) return lines;
        for (Text.TextBlock tb : text.getTextBlocks()) {
            for (Text.Line line : tb.getLines()) {
                Rect r = line.getBoundingBox();
                if (r == null) r = new Rect(0, 0, 0, 0);
                lines.add(new TimetableParser.OcrLine(
                        line.getText(), r.left, r.top, r.right, r.bottom));
            }
        }
        return lines;
    }

    /** Cleaner-read score for one line (garbage / mixed script). */
    private static int lineScore(String t) {
        int latin = 0, cjk = 0, garbage = 0;
        for (int i = 0; i < t.length(); i++) {
            char ch = t.charAt(i);
            if ((ch >= 'A' && ch <= 'Z') || (ch >= 'a' && ch <= 'z')
                    || (ch >= '0' && ch <= '9')) latin++;
            else if (ch >= '\u4e00' && ch <= '\u9fa5') cjk++;
            else if ("@-:/() '.".indexOf(ch) < 0
                    && !Character.isWhitespace(ch)) garbage++;
        }
        int score = latin + cjk * 2 - garbage * 4;
        // Han characters inside a mostly-Latin line (or vice versa)
        // are the Chinese model's signature garble on English cells.
        if (latin >= 4 && cjk > 0 && cjk <= latin) score -= cjk * 6;
        return score;
    }

    /** Merge two recognizers' lines; overlapping lines keep cleaner. */
    private static List<TimetableParser.OcrLine> mergeLines(
            List<TimetableParser.OcrLine> a,
            List<TimetableParser.OcrLine> b) {
        List<TimetableParser.OcrLine> out = new ArrayList<>(a);
        for (TimetableParser.OcrLine cand : b) {
            int match = -1;
            double bestIou = 0;
            for (int i = 0; i < out.size(); i++) {
                TimetableParser.OcrLine o = out.get(i);
                int ix = Math.min(o.right, cand.right)
                        - Math.max(o.left, cand.left);
                int iy = Math.min(o.bottom, cand.bottom)
                        - Math.max(o.top, cand.top);
                if (ix <= 0 || iy <= 0) continue;
                double inter = (double) ix * iy;
                double union = (double) (o.right - o.left)
                        * (o.bottom - o.top)
                        + (double) (cand.right - cand.left)
                        * (cand.bottom - cand.top) - inter;
                double iou = union > 0 ? inter / union : 0;
                if (iou > bestIou) { bestIou = iou; match = i; }
            }
            if (match >= 0 && bestIou > 0.35) {
                if (lineScore(cand.text)
                        > lineScore(out.get(match).text)) {
                    out.set(match, cand);
                }
            } else {
                out.add(cand);
            }
        }
        return out;
    }

    private static void pipeline(final Bitmap bitmap, Text zhText,
                                 Text enText, final Callback cb,
                                 double coordScale) {
        List<TimetableParser.OcrLine> lines = mergeLines(
                linesOf(zhText), linesOf(enText));
        if (coordScale != 1.0) {
            List<TimetableParser.OcrLine> scaled = new ArrayList<>();
            for (TimetableParser.OcrLine l : lines) {
                scaled.add(new TimetableParser.OcrLine(l.text,
                        (int) (l.left / coordScale),
                        (int) (l.top / coordScale),
                        (int) (l.right / coordScale),
                        (int) (l.bottom / coordScale)));
            }
            lines = scaled;
        }
        // Whole-page screenshot: the grid is a small central region
        // and whole-image OCR reads its small text poorly. Crop the
        // located region, upscale, re-OCR, map lines back.
        int[] region = TimetableParser.gridRegion(lines,
                bitmap.getWidth(), bitmap.getHeight());
        if (region != null) {
            progress(cb, "正在放大课表区域重新识别…");
            try {
                lines = reOcrRegion(bitmap, lines, region);
            } catch (Exception ignored) {
                // Keep the whole-image lines on any failure.
            }
        }
        final List<TimetableParser.OcrBlock> ocrBlocks = new ArrayList<>();
        for (TimetableParser.OcrLine l : lines) {
            TimetableParser.OcrBlock block =
                    new TimetableParser.OcrBlock();
            block.add(l);
            ocrBlocks.add(block);
        }
        final String raw = (zhText != null ? zhText.getText() : "")
                + (enText != null ? "\n" + enText.getText() : "");
        final int w = bitmap.getWidth(), h = bitmap.getHeight();

        progress(cb, "正在定位课程色块…");
        int[] pixels = new int[w * h];
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
        List<BlockDetector.Block> blocks = BlockDetector.detect(pixels, w, h);
        blocks = TimetableParser.splitStacked(blocks, lines);
        // Full-screen screenshots: drop page furniture outside the
        // header-anchored grid (sidebar menu, browser toolbar).
        blocks = TimetableParser.filterToGrid(blocks, lines, w, h);

        if (blocks.size() > 80) {
            List<TimetableParser.OcrBlock> fbBlocks = new ArrayList<>();
            for (TimetableParser.OcrLine l : lines) {
                TimetableParser.OcrBlock b =
                        new TimetableParser.OcrBlock();
                b.add(l);
                fbBlocks.add(b);
            }
            final List<TimetableParser.Candidate> fallback =
                    TimetableParser.parse(fbBlocks);
            for (TimetableParser.Candidate c : fallback) {
                c.weekdayInferred = true;
                c.timeInferred = true;
                c.confidence = Math.min(c.confidence, 55);
            }
            MAIN.post(new Runnable() {
                @Override public void run() { cb.onResult(fallback, raw, 0); }
            });
            return;
        }

        final List<BlockDetector.Block> finalBlocks = blocks;
        final List<TimetableParser.OcrLine> finalLines = lines;
        final List<String> blockTexts = new ArrayList<>();
        for (int i = 0; i < blocks.size(); i++) blockTexts.add("");
        ocrBlockAt(bitmap, pixels, finalBlocks, 0, blockTexts, new Runnable() {
            @Override public void run() {
                final List<TimetableParser.Candidate> candidates =
                        TimetableParser.assembleOrFallback(finalBlocks, blockTexts,
                                finalLines, w, h);
                MAIN.post(new Runnable() {
                    @Override public void run() {
                        cb.onResult(candidates, raw, finalBlocks.size());
                    }
                });
            }
        }, cb);
    }

    private static List<TimetableParser.OcrLine> reOcrRegion(
            Bitmap bitmap, List<TimetableParser.OcrLine> lines,
            int[] region) throws Exception {
        int rw = region[2] - region[0], rh = region[3] - region[1];
        double scale = Math.min(3.0, Math.max(1.4, 2200.0 / rw));
        Bitmap crop = Bitmap.createBitmap(bitmap, region[0], region[1],
                rw, rh);
        Bitmap big = Bitmap.createScaledBitmap(crop,
                (int) (rw * scale), (int) (rh * scale), true);
        InputImage img = InputImage.fromBitmap(big, 0);
        Text zh = Tasks.await(chinese().process(img));
        Text en = null;
        try {
            en = Tasks.await(latin().process(img));
        } catch (Exception ignored) {
        }
        List<TimetableParser.OcrLine> regionLines = new ArrayList<>();
        for (TimetableParser.OcrLine l : mergeLines(linesOf(zh),
                linesOf(en))) {
            regionLines.add(new TimetableParser.OcrLine(l.text,
                    region[0] + (int) (l.left / scale),
                    region[1] + (int) (l.top / scale),
                    region[0] + (int) (l.right / scale),
                    region[1] + (int) (l.bottom / scale)));
        }
        if (regionLines.size() < 8) return lines;
        List<TimetableParser.OcrLine> out = new ArrayList<>();
        for (TimetableParser.OcrLine l : lines) {
            boolean inside = l.cx() >= region[0] && l.cx() <= region[2]
                    && l.cy() >= region[1] && l.cy() <= region[3];
            if (!inside) out.add(l);
        }
        out.addAll(regionLines);
        return out;
    }

    private static void ocrBlockAt(final Bitmap bitmap, final int[] pixels,
                                   final List<BlockDetector.Block> blocks,
                                   final int index,
                                   final List<String> blockTexts,
                                   final Runnable done, final Callback cb) {
        if (index >= blocks.size()) { done.run(); return; }
        progress(cb, "正在逐门识别课程（" + (index + 1) + "/"
                + blocks.size() + "）…");
        BlockDetector.Block b = blocks.get(index);
        int cw = Math.max(1, b.width()), ch = Math.max(1, b.height());
        final int[] crop = new int[cw * ch];
        int w = bitmap.getWidth();
        for (int y = 0; y < ch; y++) {
            System.arraycopy(pixels, (b.top + y) * w + b.left, crop, y * cw, cw);
        }
        // Every preprocessing variant x both recognizers; the parser
        // picks/merges the cleanest read. Latin variants 0-1 only
        // (variant 2 luminance rarely helps English cells).
        final List<String> variantTexts = new ArrayList<>();
        ocrVariant(crop, cw, ch, 0, variantTexts, new Runnable() {
            @Override public void run() {
                blockTexts.set(index,
                        TimetableParser.pickBestBlockText(variantTexts));
                ocrBlockAt(bitmap, pixels, blocks, index + 1,
                        blockTexts, done, cb);
            }
        });
    }

    // Steps 0..2: Chinese recognizer variants 0-2;
    // steps 3..4: Latin recognizer variants 0-1.
    private static void ocrVariant(final int[] crop, final int cw,
                                   final int ch, final int step,
                                   final List<String> out,
                                   final Runnable done) {
        if (step >= CropPreprocess.VARIANTS + 2) { done.run(); return; }
        int variant = step < CropPreprocess.VARIANTS
                ? step : step - CropPreprocess.VARIANTS;
        TextRecognizer recognizer = step < CropPreprocess.VARIANTS
                ? chinese() : latin();
        CropPreprocess.Result pre =
                CropPreprocess.processVariant(crop, cw, ch, variant);
        Bitmap cropBmp = Bitmap.createBitmap(pre.argb, pre.width, pre.height,
                Bitmap.Config.ARGB_8888);
        recognizer.process(InputImage.fromBitmap(cropBmp, 0))
                .addOnSuccessListener(new OnSuccessListener<Text>() {
                    @Override public void onSuccess(Text text) {
                        out.add(text.getText());
                        ocrVariant(crop, cw, ch, step + 1, out, done);
                    }
                })
                .addOnFailureListener(new OnFailureListener() {
                    @Override public void onFailure(Exception e) {
                        out.add("");
                        ocrVariant(crop, cw, ch, step + 1, out, done);
                    }
                });
    }

    private static void progress(final Callback cb, final String msg) {
        MAIN.post(new Runnable() {
            @Override public void run() { cb.onProgress(msg); }
        });
    }

    private static void fail(final Callback cb, final String msg) {
        MAIN.post(new Runnable() {
            @Override public void run() { cb.onError(msg); }
        });
    }
}
