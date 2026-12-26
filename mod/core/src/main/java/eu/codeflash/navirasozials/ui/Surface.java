package eu.codeflash.navirasozials.ui;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.function.Consumer;

/** Fertig gezeichnetes Bild samt Position in GUI-Einheiten. Der Adapter lädt es nur hoch, wenn sich version ändert. */
public final class Surface {
	private static final int MAX_PIXELS = 3_600_000;
	private static long versions;

	public int x, y, width, height;
	public int pixelWidth, pixelHeight;
	/** ARGB, zeilenweise */
	public int[] pixels = new int[0];
	public long version;
	/** Um so viel wird das Bild gegenüber den GUI-Einheiten vergrößert oder verkleinert gezeigt. */
	public float zoom = 1;

	private BufferedImage image;
	private double scale;
	private int[] backdrop;
	private String backdropKey = "";
	private int[] shown;
	private int shownWidth;
	private long shownVersion;

	/** Sieht das neue Bild genauso aus wie das letzte, bleibt die Version stehen und nichts wird neu hochgeladen. */
	void settle() {
		if (pixelWidth == shownWidth && java.util.Arrays.equals(shown, pixels)) {
			version = shownVersion;
			return;
		}
		shown = pixels.clone();
		shownWidth = pixelWidth;
		shownVersion = version;
	}

	/** Wie begin, aber mit einem Hintergrund, der nur neu gezeichnet wird, wenn sich key ändert. */
	Canvas begin(int x, int y, int width, int height, double guiScale, String key, Consumer<Canvas> background) {
		String full = key + ' ' + x + ' ' + y + ' ' + width + ' ' + height + ' ' + guiScale;
		if (!full.equals(backdropKey)) {
			Canvas g = begin(x, y, width, height, guiScale);
			background.accept(g);
			g.close();
			backdrop = pixels.clone();
			backdropKey = full;
		} else {
			System.arraycopy(backdrop, 0, pixels, 0, pixels.length);
		}
		version = ++versions;
		return new Canvas(image.createGraphics(), scale, x, y);
	}

	/** Leert die Fläche für diesen Ausschnitt des Fensters. */
	Canvas begin(int x, int y, int width, int height, double guiScale) {
		this.x = x;
		this.y = y;
		this.width = width;
		this.height = height;
		// Bei sehr großen Fenstern ganzzahlig gröber zeichnen, damit es flüssig bleibt.
		int k = 1;
		while (width * height * (guiScale / k) * (guiScale / k) > MAX_PIXELS) k++;
		scale = guiScale / k;
		int w = Math.max(1, (int) Math.round(width * scale));
		int h = Math.max(1, (int) Math.round(height * scale));
		if (image == null || w != pixelWidth || h != pixelHeight) {
			image = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
			pixelWidth = w;
			pixelHeight = h;
			pixels = ((DataBufferInt) image.getRaster().getDataBuffer()).getData();
		}
		Graphics2D g = image.createGraphics();
		g.setComposite(AlphaComposite.Clear);
		g.fillRect(0, 0, w, h);
		g.setComposite(AlphaComposite.SrcOver);
		version = ++versions;
		return new Canvas(g, scale, x, y);
	}
}
