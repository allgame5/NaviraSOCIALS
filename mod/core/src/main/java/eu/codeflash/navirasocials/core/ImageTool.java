package eu.codeflash.navirasocials.core;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Iterator;

/** Bilder verkleinern und prüfen. Durch das Neu-Speichern fallen Metadaten wie der Aufnahmeort weg. */
public final class ImageTool {
	private static final int MAX_SIDE = 1600;
	private static final long MAX_PIXELS = 50_000_000L;
	private static final long MAX_FILE = 40L << 20;

	private ImageTool() {}

	static {
		ImageIO.setUseCache(false);
	}

	public static byte[] prepare(Path file, long maxBytes) throws IOException {
		if (Files.size(file) > MAX_FILE) throw new IOException("too_large");
		return prepare(Files.readAllBytes(file), maxBytes);
	}

	public static byte[] prepare(byte[] raw, long maxBytes) throws IOException {
		BufferedImage img = decode(raw);
		int side = MAX_SIDE;
		float quality = 0.88f;
		while (true) {
			byte[] out = jpeg(scale(img, side), quality);
			if (out.length <= maxBytes) return out;
			if (side < 300) throw new IOException("too_large");
			side = side * 3 / 4;
			quality = Math.max(0.6f, quality - 0.08f);
		}
	}

	/** Empfangenes Bild zum Anzeigen, höchstens max Pixel lang. */
	public static BufferedImage view(byte[] raw, int max) throws IOException {
		return scale(decode(raw), max);
	}

	private static BufferedImage decode(byte[] raw) throws IOException {
		try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(raw))) {
			Iterator<ImageReader> it = ImageIO.getImageReaders(in);
			if (!it.hasNext()) throw new IOException("not_an_image");
			ImageReader r = it.next();
			try {
				r.setInput(in, true, true);
				// Größe vor dem Entpacken prüfen: winzige Dateien können riesige Bilder enthalten.
				if ((long) r.getWidth(0) * r.getHeight(0) > MAX_PIXELS) throw new IOException("too_large");
				return r.read(0);
			} catch (RuntimeException e) {
				throw new IOException("not_an_image", e);
			} finally {
				r.dispose();
			}
		}
	}

	private static BufferedImage scale(BufferedImage src, int max) {
		double f = Math.min(1, max / (double) Math.max(src.getWidth(), src.getHeight()));
		int tw = Math.max(1, (int) Math.round(src.getWidth() * f));
		int th = Math.max(1, (int) Math.round(src.getHeight() * f));
		BufferedImage cur = src;
		// In Halbschritten verkleinern, sonst flimmern feine Details.
		do {
			int w = Math.max(tw, cur.getWidth() / 2);
			int h = Math.max(th, cur.getHeight() / 2);
			BufferedImage next = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
			Graphics2D g = next.createGraphics();
			g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
			g.setColor(Color.WHITE);
			g.fillRect(0, 0, w, h);
			g.drawImage(cur, 0, 0, w, h, null);
			g.dispose();
			cur = next;
		} while (cur.getWidth() != tw || cur.getHeight() != th);
		return cur;
	}

	private static byte[] jpeg(BufferedImage img, float quality) throws IOException {
		ImageWriter w = ImageIO.getImageWritersByFormatName("jpeg").next();
		ByteArrayOutputStream bytes = new ByteArrayOutputStream();
		try (ImageOutputStream out = ImageIO.createImageOutputStream(bytes)) {
			w.setOutput(out);
			ImageWriteParam p = w.getDefaultWriteParam();
			p.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			p.setCompressionQuality(quality);
			w.write(null, new IIOImage(img, null, null), p);
		} finally {
			w.dispose();
		}
		return bytes.toByteArray();
	}
}
