import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import javax.imageio.ImageIO;

/**
 * Strips the alpha channel from a screenshot so Play will accept it.
 *
 * `adb exec-out screencap -p` and the device's own power+volume capture both
 * write RGBA, and Play rejects a PNG with an alpha channel — see
 * docs/play/screenshots.md. The alpha is fully opaque everywhere, so painting
 * onto white loses nothing but the channel.
 *
 * That doc gave the recipe as four lines of Python using Pillow, which is the
 * obvious way and does not run on this machine: there is no PIL in the system
 * Python and installing one for four lines is a second toolchain to keep. The
 * repo already needs a JDK to build, and ImageIO is in it — the same argument
 * AnnotateFigures.java is written from.
 *
 *     java tools/FlattenShot.java <in.png> <out.png>
 *
 * Writing over the input is allowed; it is read fully before the write opens.
 */
public final class FlattenShot {

    public static void main(String[] args) throws IOException {
        // Without this the AWT toolkit starts an event thread and the JVM
        // never exits — the file is written, the command hangs, and it looks
        // like a failure when it is not. Cost two minutes once.
        System.setProperty("java.awt.headless", "true");
        if (args.length != 2) {
            System.err.println("usage: java tools/FlattenShot.java <in.png> <out.png>");
            System.exit(2);
        }
        Path in = Path.of(args[0]);
        Path out = Path.of(args[1]);
        BufferedImage src = ImageIO.read(in.toFile());
        if (src == null) throw new IOException("not an image: " + in);

        BufferedImage flat =
                new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB);
        Graphics2D g = flat.createGraphics();
        // White, not black. A capture's alpha is opaque throughout so nothing
        // shows through — but if a future one is not, a page of this app is
        // white and showing black through it would be the surprising answer.
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, flat.getWidth(), flat.getHeight());
        g.drawImage(src, 0, 0, null);
        g.dispose();

        Files.createDirectories(out.toAbsolutePath().getParent());
        ImageIO.write(flat, "png", out.toFile());

        // PNG colour type lives at byte 25 of the header: 2 is RGB, 6 is RGBA.
        // Checked rather than assumed, because this is the one thing the file
        // exists to guarantee.
        byte[] head = new byte[33];
        try (var s = Files.newInputStream(out)) {
            if (s.read(head) < 26) throw new IOException("short write: " + out);
        }
        int colourType = head[25] & 0xFF;
        if (colourType != 2) throw new IOException("wrote colour type " + colourType + ", wanted 2");
        System.out.printf(
                "%s  %dx%d  colour type %d  %d bytes%n",
                out, flat.getWidth(), flat.getHeight(), colourType, Files.size(out));
    }
}
