import com.lzg.studentschedule.BlockDetector;
import com.lzg.studentschedule.CropPreprocess;
import com.lzg.studentschedule.TimetableParser;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * Desktop end-to-end fixture test for the structure-first recognition:
 *   detect   <image> <wholeLines.tsv> <outDir>
 *     -> blocks.txt + preprocessed block crops crop-N.png in outDir
 *   assemble <image> <wholeLines.tsv> <outDir>
 *     -> reads blocks.txt + crop-N.txt (OCR output), prints candidates TSV
 * OCR itself is done by test/ocr_fixtures.py (RapidOCR) between phases,
 * mirroring the on-device ML Kit calls.
 */
public class FixtureTest {
    public static void main(String[] args) throws Exception {
        String mode = args[0];
        BufferedImage img = ImageIO.read(new File(args[1]));
        int w = img.getWidth(), h = img.getHeight();
        List<TimetableParser.OcrLine> lines = readLines(Paths.get(args[2]));
        Path outDir = Paths.get(args[3]);
        Files.createDirectories(outDir);

        if (mode.equals("detect")) {
            int[] px = img.getRGB(0, 0, w, h, null, 0, w);
            List<BlockDetector.Block> blocks = BlockDetector.detect(px, w, h);
            blocks = TimetableParser.splitStacked(blocks, lines);
            blocks = TimetableParser.filterToGrid(blocks, lines, w, h);
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < blocks.size(); i++) {
                BlockDetector.Block b = blocks.get(i);
                sb.append(b.left).append(' ').append(b.top).append(' ')
                        .append(b.right).append(' ').append(b.bottom).append('\n');
                int cw = Math.max(1, b.width()), ch = Math.max(1, b.height());
                int[] crop = new int[cw * ch];
                for (int y = 0; y < ch; y++) {
                    System.arraycopy(px, (b.top + y) * w + b.left, crop, y * cw, cw);
                }
                CropPreprocess.Result pre = CropPreprocess.process(crop, cw, ch);
                BufferedImage out = new BufferedImage(pre.width, pre.height,
                        BufferedImage.TYPE_INT_ARGB);
                out.setRGB(0, 0, pre.width, pre.height, pre.argb, 0, pre.width);
                ImageIO.write(out, "png", outDir.resolve("crop-" + i + ".png").toFile());
            }
            Files.write(outDir.resolve("blocks.txt"),
                    sb.toString().getBytes(StandardCharsets.UTF_8));
            System.out.println("blocks=" + blocks.size());
        } else if (mode.equals("assemble")) {
            List<BlockDetector.Block> blocks = new ArrayList<>();
            for (String ln : Files.readAllLines(outDir.resolve("blocks.txt"),
                    StandardCharsets.UTF_8)) {
                if (ln.trim().isEmpty()) continue;
                String[] p = ln.trim().split("\\s+");
                blocks.add(new BlockDetector.Block(
                        Integer.parseInt(p[0]), Integer.parseInt(p[1]),
                        Integer.parseInt(p[2]), Integer.parseInt(p[3])));
            }
            List<String> texts = new ArrayList<>();
            for (int i = 0; i < blocks.size(); i++) {
                Path t = outDir.resolve("crop-" + i + ".txt");
                texts.add(Files.exists(t)
                        ? new String(Files.readAllBytes(t), StandardCharsets.UTF_8)
                        : "");
            }
            List<TimetableParser.Candidate> cands =
                    TimetableParser.assembleOrFallback(blocks, texts, lines, w, h);
            for (TimetableParser.Candidate c : cands) {
                System.out.printf("%s\t%d\t%s\t%s\t%s\t%s\twdInf=%b\ttimeInf=%b\tconf=%d%n",
                        c.name, c.weekday, fmt(c.startMin), fmt(c.endMin),
                        c.room, c.weeks, c.weekdayInferred, c.timeInferred,
                        c.confidence);
            }
        } else if (mode.equals("fallback")) {
            // Text-only fallback (no colour blocks): one OCR block per
            // line, the worst-case grouping; parser regroups by proximity.
            List<TimetableParser.OcrBlock> ocrBlocks = new ArrayList<>();
            for (TimetableParser.OcrLine l : lines) {
                TimetableParser.OcrBlock b = new TimetableParser.OcrBlock();
                b.add(l);
                ocrBlocks.add(b);
            }
            for (TimetableParser.Candidate c :
                    TimetableParser.parse(ocrBlocks)) {
                System.out.printf("%s\t%d\t%s\t%s\t%s\t%s\twdInf=%b\ttimeInf=%b\tconf=%d%n",
                        c.name, c.weekday, fmt(c.startMin), fmt(c.endMin),
                        c.room, c.weeks, c.weekdayInferred, c.timeInferred,
                        c.confidence);
            }
        } else {
            throw new IllegalArgumentException(mode);
        }
    }

    private static String fmt(int mins) {
        return String.format("%02d:%02d", mins / 60, mins % 60);
    }

    private static List<TimetableParser.OcrLine> readLines(Path p) throws Exception {
        List<TimetableParser.OcrLine> out = new ArrayList<>();
        if (!Files.exists(p)) return out;
        for (String ln : Files.readAllLines(p, StandardCharsets.UTF_8)) {
            String[] parts = ln.split("\t", -1);
            if (parts.length < 5) continue;
            out.add(new TimetableParser.OcrLine(parts[0],
                    Integer.parseInt(parts[1]), Integer.parseInt(parts[2]),
                    Integer.parseInt(parts[3]), Integer.parseInt(parts[4])));
        }
        return out;
    }
}
