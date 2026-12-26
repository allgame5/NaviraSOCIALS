package eu.codeflash.navirasozials.ui;

import eu.codeflash.navirasozials.Sozials;
import eu.codeflash.navirasozials.core.ImageTool;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/** Bilder im Chat. Es bleiben höchstens {@link #MAX} im Speicher. */
final class ImageCache {
	private static final int MAX = 20;
	private static final int THUMB = 640;

	static final class Entry {
		/** Verkleinert für den Chat. */
		BufferedImage thumb;
		boolean failed;
		private long failedAt;
		byte[] data;

		boolean ready() {
			return thumb != null;
		}
	}

	private final Map<String, Entry> cache = new LinkedHashMap<>(16, 0.75f, true);

	Entry get(Sozials mod, String id, String key) {
		Entry e = cache.get(id);
		// Fehlgeschlagene Bilder, etwa nach einem Verbindungsabriss, später noch einmal versuchen.
		if (e != null && !(e.failed && System.currentTimeMillis() - e.failedAt > 10_000)) return e;
		Entry fresh = new Entry();
		cache.put(id, fresh);
		Iterator<Entry> it = cache.values().iterator();
		while (cache.size() > MAX && it.hasNext()) {
			it.next();
			it.remove();
		}
		load(mod, fresh, mod.client.downloadImage(id, key));
		return fresh;
	}

	/** Vorschau eines Bildes, das noch nicht gesendet wurde. */
	static Entry preview(Sozials mod, byte[] data) {
		Entry e = new Entry();
		load(mod, e, CompletableFuture.completedFuture(data));
		return e;
	}

	private static void load(Sozials mod, Entry e, CompletableFuture<byte[]> source) {
		source.thenApplyAsync(raw -> {
			try {
				BufferedImage t = ImageTool.view(raw, THUMB);
				e.data = raw;
				return t;
			} catch (IOException ex) {
				throw new UncheckedIOException(ex);
			}
		}).whenCompleteAsync((img, error) -> {
			if (error != null) {
				e.failed = true;
				e.failedAt = System.currentTimeMillis();
			} else e.thumb = img;
			if (mod.view != null) mod.view.invalidate();
		}, mod.platform::execute);
	}
}
