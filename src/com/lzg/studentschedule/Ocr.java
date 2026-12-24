package com.lzg.studentschedule;

import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;

import com.google.android.gms.tasks.OnFailureListener;
import com.google.android.gms.tasks.OnSuccessListener;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.util.ArrayList;
import java.util.List;

/**
 * Structure-first timetable recognition (v0.2), fully on-device:
 *   1. Whole-image OCR -> header/gutter anchors + raw text.
 *   2. BlockDetector finds the coloured course cells from pixels
 *      (one block == one course), splitting fused columns and stacked
 *      courses.
 *   3. Each block is cropped, binarised (CropPreprocess) and OCR'd
 *      separately; whole-image lines inside the block are preferred
 *      when rich enough (see TimetableParser.assemble).
 *   4. Weekday/time come from block coordinates vs. the anchors.
 * Falls back to the old text-only parser when no blocks are found.
 */
public final class Ocr {
    private Ocr() {}

    public interface Callback {
        void onProgress(String message);
        void onResult(List<TimetableParser.Candidate> candidates,
                      String rawText, int blockCount);
        void onError(String message);
    }

    private static TextRecognizer recognizer;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static synchronized TextRecognizer recognizer() {
        if (recognizer == null) {
            recognizer = TextRecognition.getClient(
                    new ChineseTextRecognizerOptions.Builder().build());
        }
        return recognizer;
    }

    public static void recognizeTimetable(final Bitmap bitmap, final Callback cb) {
        cb.onProgress("正在识别整张课表…");
        recognizer().process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener(new OnSuccessListener<Text>() {
                    @Override public void onSuccess(final Text text) {
                        new Thread(new Runnable() {
                            @Override public void run() {
                                try {
                                    pipeline(bitmap, text, cb);
                                } catch (Exception e) {
                                    fail(cb, "识别失败：" + e.getMessage());
                                }
                            }
                        }).start();
                    }
                })
                .addOnFailureListener(new OnFailureListener() {
                    @Override public void onFailure(Exception e) {
                        cb.onError(e.getMessage() == null
                                ? "识别失败，请换一张更清晰的图片试试"
                                : e.getMessage());
                    }
                });
    }

    private static void pipeline(final Bitmap bitmap, Text text, final Callback cb) {
        final List<TimetableParser.OcrLine> lines = new ArrayList<>();
        final List<TimetableParser.OcrBlock> ocrBlocks = new ArrayList<>();
        for (Text.TextBlock tb : text.getTextBlocks()) {
            TimetableParser.OcrBlock block = new TimetableParser.OcrBlock();
            for (Text.Line line : tb.getLines()) {
                Rect r = line.getBoundingBox();
                if (r == null) r = new Rect(0, 0, 0, 0);
                TimetableParser.OcrLine l = new TimetableParser.OcrLine(
                        line.getText(), r.left, r.top, r.right, r.bottom);
                block.add(l);
                lines.add(l);
            }
            if (!block.lines.isEmpty()) ocrBlocks.add(block);
        }
        final String raw = text.getText();
        final int w = bitmap.getWidth(), h = bitmap.getHeight();

        progress(cb, "正在定位课程色块…");
        int[] pixels = new int[w * h];
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
        List<BlockDetector.Block> blocks = BlockDetector.detect(pixels, w, h);
        blocks = TimetableParser.splitStacked(blocks, lines);
        // Full-screen screenshots: drop page furniture outside the
        // header-anchored grid (sidebar menu, browser toolbar).
        blocks = TimetableParser.filterToGrid(blocks, lines, w, h);

        if (blocks.isEmpty() || blocks.size() > 80) {
            final List<TimetableParser.Candidate> fallback =
                    TimetableParser.parse(ocrBlocks);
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
        final List<String> blockTexts = new ArrayList<>();
        for (int i = 0; i < blocks.size(); i++) blockTexts.add("");
        ocrBlockAt(bitmap, pixels, finalBlocks, 0, blockTexts, new Runnable() {
            @Override public void run() {
                final List<TimetableParser.Candidate> candidates =
                        TimetableParser.assemble(finalBlocks, blockTexts,
                                lines, w, h);
                MAIN.post(new Runnable() {
                    @Override public void run() {
                        cb.onResult(candidates, raw, finalBlocks.size());
                    }
                });
            }
        }, cb);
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
        int[] crop = new int[cw * ch];
        int w = bitmap.getWidth();
        for (int y = 0; y < ch; y++) {
            System.arraycopy(pixels, (b.top + y) * w + b.left, crop, y * cw, cw);
        }
        CropPreprocess.Result pre = CropPreprocess.process(crop, cw, ch);
        Bitmap cropBmp = Bitmap.createBitmap(pre.argb, pre.width, pre.height,
                Bitmap.Config.ARGB_8888);
        recognizer().process(InputImage.fromBitmap(cropBmp, 0))
                .addOnSuccessListener(new OnSuccessListener<Text>() {
                    @Override public void onSuccess(Text text) {
                        blockTexts.set(index, text.getText());
                        ocrBlockAt(bitmap, pixels, blocks, index + 1,
                                blockTexts, done, cb);
                    }
                })
                .addOnFailureListener(new OnFailureListener() {
                    @Override public void onFailure(Exception e) {
                        ocrBlockAt(bitmap, pixels, blocks, index + 1,
                                blockTexts, done, cb);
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
