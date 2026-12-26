package eu.codeflash.navirasozials.ui;

import eu.codeflash.navirasozials.Sozials;
import eu.codeflash.navirasozials.core.Mojang;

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
		Thread t = new Thread(r, "NaviraSOZIALS-Skins");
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

	static void draw(Canvas g, Sozials mod, String id, int x, int y, int size) {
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
		g.image(head, x, y, size, size, false);
	}
}
