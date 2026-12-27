package eu.codeflash.navirasocials.ui;

import eu.codeflash.navirasocials.Socials;
import eu.codeflash.navirasocials.core.Mojang;

import java.awt.AlphaComposite;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** Spielerköpfe; bis der Skin geladen ist, erscheint ein neutrales Gesicht. */
final class Heads {
	private static final int[] NEUTRAL = {
		0x2F1F0F, 0x3A2612, 0x9C6B4A, 0xB07A56, 0xFFFFFF, 0x4A3A8C, 0x7A4A35};
	private static final String FACE = "0000000001111110122222211333333134533543333663333322223333333333";
	private static final Executor LOADER = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "NaviraSOCIALS-Skins");
		t.setDaemon(true);
		return t;
	});
	private static final Map<String, BufferedImage> HEADS = new HashMap<>();
	private static final BufferedImage DEFAULT = neutral();

	private Heads() {}

	private static BufferedImage neutral() {
		BufferedImage b = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
		for (int i = 0; i < 64; i++) b.setRGB(i % 8, i / 8, 0xFF000000 | NEUTRAL[FACE.charAt(i) - '0']);
		return b;
	}

	private static final Map<String, BufferedImage> ROUNDED = new HashMap<>();

	/** Kantenglatt abgerundet und je Größe einmal vorbereitet. */
	private static BufferedImage rounded(String id, BufferedImage head, int px) {
		if (ROUNDED.size() > 400) ROUNDED.clear();
		return ROUNDED.computeIfAbsent(id + "|" + px + "|" + System.identityHashCode(head), k -> {
			BufferedImage out = new BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB);
			Graphics2D g = out.createGraphics();
			g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
			g.fill(new RoundRectangle2D.Double(0, 0, px, px, px * 0.56, px * 0.56));
			g.setComposite(AlphaComposite.SrcIn);
			g.drawImage(head, 0, 0, px, px, null);
			g.dispose();
			return out;
		});
	}

	/** Kopf mit grünem Punkt, wenn die Person online ist. behind ist die Farbe dahinter. */
	static void withDot(Canvas g, Socials mod, String id, int x, int y, int size, boolean online, int behind) {
		draw(g, mod, id, x, y, size);
		if (!online) return;
		int d = Math.max(6, size / 3);
		g.dot(x + size - d + 1, y + size - d + 1, d + 2, behind);
		g.dot(x + size - d + 2, y + size - d + 2, d, Ui.ONLINE);
	}

	static void draw(Canvas g, Socials mod, String id, int x, int y, int size) {
		BufferedImage head = HEADS.get(id);
		if (head == null) {
			head = DEFAULT;
			HEADS.put(id, DEFAULT);
			CompletableFuture.supplyAsync(() -> {
				try {
					return Mojang.head(id);
				} catch (Exception e) {
					return null;
				}
			}, LOADER).thenAcceptAsync(b -> {
				if (b == null) return;
				HEADS.put(id, b);
				if (mod.view != null) mod.view.invalidate();
			}, mod.platform::execute);
		}
		int px = g.pixels(size);
		g.image(rounded(id, head, px), x, y, size, size, false);
	}
}
