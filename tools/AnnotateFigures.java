import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.GeneralPath;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import javax.imageio.ImageIO;

/**
 * Draws the pointer marks on the manual's screenshots.
 *
 * A screenshot of the reader, printed inside the reader, shows you what the
 * page looks like and nothing about WHERE to put your finger. "Tap the right
 * edge" beside a picture of a whole page leaves the reader to guess which
 * part of it the sentence means. So the place the prose names is ringed, in
 * what looks like pen, over the shot.
 *
 * RUN IT FROM THE RAW SHOT, NEVER FROM THE PUBLISHED ONE. The raws live in
 * tools/figures-raw/ beside this file and the published figures are written
 * from them, so running it twice is the same as running it once, and a
 * re-taken screenshot is annotated by dropping the new file in and running
 * this again:
 *
 *     java tools/AnnotateFigures.java
 *
 * Marks are listed in tools/figure-marks.txt, in fractions of the image, so
 * they survive a shot taken at a different size.
 *
 * Why Java and not a Python script: this repo already needs a JDK to build,
 * and ImageIO plus Graphics2D are in it. One toolchain, not two.
 */
public final class AnnotateFigures {

    /** Where the untouched screenshots live. */
    private static final Path RAW = Path.of("tools/figures-raw");
    /** The book's own figure folder — what the app loads. */
    private static final Path OUT =
            Path.of("app/src/main/assets/demo/how-zhuzha-works/figures");
    private static final Path SPEC = Path.of("tools/figure-marks.txt");

    /**
     * Stroke width as a fraction of the image's width, so a mark on a 1264px
     * shot and a mark on a crop of it read as the same pen.
     */
    private static final double PEN = 0.0045;

    public static void main(String[] args) throws IOException {
        // Or the AWT event thread keeps the JVM alive: every figure is
        // written correctly and the command never returns, which reads as a
        // failure that is not one. Same trap as FlattenShot.java.
        System.setProperty("java.awt.headless", "true");
        List<String> lines = Files.readAllLines(SPEC, StandardCharsets.UTF_8);
        Set<String> marked = new HashSet<>();
        int drawn = 0;
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] parts = line.split("\\|");
            if (parts.length != 3) throw new IOException("bad spec line: " + line);
            String file = parts[0].trim();
            marked.add(file);
            String shape = parts[1].trim();
            String[] box = parts[2].trim().split("\\s+");
            if (box.length != 4) throw new IOException("bad box in: " + line);

            BufferedImage src = ImageIO.read(RAW.resolve(file).toFile());
            if (src == null) throw new IOException("cannot read " + RAW.resolve(file));
            BufferedImage img = new BufferedImage(
                    src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = img.createGraphics();
            g.drawImage(src, 0, 0, null);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON);
            double x1 = Double.parseDouble(box[0]) * src.getWidth();
            double y1 = Double.parseDouble(box[1]) * src.getHeight();
            double x2 = Double.parseDouble(box[2]) * src.getWidth();
            double y2 = Double.parseDouble(box[3]) * src.getHeight();

            // THE MARK IS WHATEVER THE SHOT IS NOT.
            //
            // The first ring went round "Ask about this", which sits on the
            // selection chip — a black pill. Black ink on a black pill is an
            // invisible mark with a stray scribble above it where it crossed
            // onto the page. So the ink is picked from what it will be drawn
            // over: dark ground, white pen. Decided from the box's own mean,
            // which means a mark has to sit INSIDE one ground or the other —
            // half a ring on a chip and half on the page would lose a half
            // whichever colour it chose.
            g.setColor(meanIsDark(src, x1, y1, x2, y2) ? Color.WHITE : Color.BLACK);
            g.setStroke(new BasicStroke(
                    (float) (src.getWidth() * PEN),
                    BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));

            switch (shape) {
                case "ring" -> g.draw(ring(x1, y1, x2, y2));
                case "band" -> g.draw(band(x1, y1, x2, y2));
                default -> throw new IOException("unknown shape: " + shape);
            }
            g.dispose();
            ImageIO.write(img, "png", OUT.resolve(file).toFile());
            System.out.println("marked " + file + " (" + shape + ")");
            drawn++;
        }
        System.out.println(drawn + " figures marked");

        // AND THE ONES WITH NO MARK, WHICH IS THE HALF THIS TOOL USED TO DROP.
        //
        // The loop above is driven by the SPEC, so a raw that nobody ringed
        // never reached the book at all and had to be copied across by hand.
        // That is a quiet way to ship a figure slot pointing at nothing, and
        // an empty slot is not a blank space - it prints its BRIEF, and the
        // next "Draw N figures" run fills a screenshot slot with a cartoon.
        // A mark is a thing some figures want, not the price of being
        // published, so every raw is published and the marked ones are merely
        // marked on the way.
        //
        // Re-encoded rather than byte-copied, through the same TYPE_INT_RGB
        // the marked ones go through, so an unmarked figure is not quietly a
        // different format from its neighbour. The format follows the
        // EXTENSION: this repo has already been bitten once by a file whose
        // name disagreed with its bytes.
        int copied = 0;
        List<Path> raws;
        try (var entries = Files.list(RAW)) {
            raws = entries.sorted().toList();
        }
        for (Path src : raws) {
            String name = src.getFileName().toString();
            if (marked.contains(name) || Files.isDirectory(src)) continue;
            String format = formatOf(name);
            if (format == null) {
                System.out.println("SKIPPED (not an image): " + name);
                continue;
            }
            BufferedImage in = ImageIO.read(src.toFile());
            if (in == null) throw new IOException("cannot read " + src);
            BufferedImage flat = new BufferedImage(
                    in.getWidth(), in.getHeight(), BufferedImage.TYPE_INT_RGB);
            Graphics2D g = flat.createGraphics();
            g.drawImage(in, 0, 0, null);
            g.dispose();
            ImageIO.write(flat, format, OUT.resolve(name).toFile());
            System.out.println("copied " + name + " (no mark)");
            copied++;
        }
        System.out.println(copied + " figures copied unmarked");
        System.out.println((drawn + copied) + " of " + raws.size() + " raws published");
    }

    /** The ImageIO format a file's own extension promises, or null. */
    private static String formatOf(String name) {
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        if (lower.endsWith(".png")) return "png";
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) return "jpg";
        return null;
    }

    /** Is the ground under the mark darker than halfway? */
    private static boolean meanIsDark(
            BufferedImage img, double x1, double y1, double x2, double y2) {
        int left = (int) Math.max(0, Math.min(x1, x2));
        int top = (int) Math.max(0, Math.min(y1, y2));
        int right = (int) Math.min(img.getWidth() - 1, Math.max(x1, x2));
        int bottom = (int) Math.min(img.getHeight() - 1, Math.max(y1, y2));
        long sum = 0;
        long n = 0;
        for (int y = top; y <= bottom; y += 2) {
            for (int x = left; x <= right; x += 2) {
                int rgb = img.getRGB(x, y);
                int r = (rgb >> 16) & 0xff;
                int g = (rgb >> 8) & 0xff;
                int b = rgb & 0xff;
                sum += (r * 299 + g * 587 + b * 114) / 1000;
                n++;
            }
        }
        return n > 0 && sum / n < 128;
    }

    /**
     * A loop drawn round something, the way a person rings a word on paper.
     *
     * Not an ellipse: a true ellipse reads as UI, which is the one thing this
     * mark must not look like — it would be taken for part of the screen it
     * is drawn over. The radius wobbles, and the loop OVERSHOOTS its start by
     * a fifth of a turn, which is what a hand does when it comes back round
     * and does not stop exactly where it began.
     */
    private static GeneralPath ring(double x1, double y1, double x2, double y2) {
        double cx = (x1 + x2) / 2;
        double cy = (y1 + y2) / 2;
        double rx = (x2 - x1) / 2;
        double ry = (y2 - y1) / 2;
        GeneralPath p = new GeneralPath();
        int steps = 220;
        double turn = Math.PI * 2 * 1.2;
        for (int i = 0; i <= steps; i++) {
            double t = -Math.PI * 0.55 + turn * i / steps;
            // Two slow waves rather than noise: noise looks like a bad render,
            // a wave looks like a wrist.
            double w = 1 + 0.035 * Math.sin(3 * t + 0.7) + 0.02 * Math.sin(5 * t);
            // The overshoot runs slightly wide of the first pass so the two
            // ends do not sit on top of each other.
            double drift = 1 + 0.03 * Math.max(0, (i / (double) steps) - 0.8) * 5;
            double x = cx + rx * w * drift * Math.cos(t);
            double y = cy + ry * w * drift * Math.sin(t);
            if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
        }
        return p;
    }

    /**
     * A tall loop round a STRIP of the screen — the page-turn band, which is
     * a quarter of the width running the whole height. A ring would say "this
     * spot"; the band says "all of this edge", which is what the page does.
     */
    private static GeneralPath band(double x1, double y1, double x2, double y2) {
        GeneralPath p = new GeneralPath();
        double r = Math.min(x2 - x1, y2 - y1) * 0.12;
        // Each edge is walked with the same slow wave as the ring, so the two
        // marks look drawn by one hand.
        p.moveTo(x1 + r, y1);
        wobbleTo(p, x1 + r, y1, x2 - r, y1, 1);
        p.quadTo(x2, y1, x2, y1 + r);
        wobbleTo(p, x2, y1 + r, x2, y2 - r, -1);
        p.quadTo(x2, y2, x2 - r, y2);
        wobbleTo(p, x2 - r, y2, x1 + r, y2, -1);
        p.quadTo(x1, y2, x1, y2 - r);
        wobbleTo(p, x1, y2 - r, x1, y1 + r, 1);
        p.quadTo(x1, y1, x1 + r, y1);
        return p;
    }

    /** One edge, bowed slightly out and back, so no side is dead straight. */
    private static void wobbleTo(
            GeneralPath p, double ax, double ay, double bx, double by, int side) {
        double dx = bx - ax;
        double dy = by - ay;
        double len = Math.hypot(dx, dy);
        int steps = Math.max(8, (int) (len / 40));
        for (int i = 1; i <= steps; i++) {
            double t = i / (double) steps;
            double bow = Math.sin(Math.PI * t) * len * 0.012 * side;
            // Perpendicular to the edge.
            double nx = -dy / len;
            double ny = dx / len;
            p.lineTo(ax + dx * t + nx * bow, ay + dy * t + ny * bow);
        }
    }

    private AnnotateFigures() {
    }
}
