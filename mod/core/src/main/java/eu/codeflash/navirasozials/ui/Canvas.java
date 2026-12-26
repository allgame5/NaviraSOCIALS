package eu.codeflash.navirasozials.ui;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Image;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.font.TextAttribute;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.text.AttributedString;
import java.util.ArrayDeque;
import java.util.Deque;

/** Zeichnet in GUI-Einheiten, aber mit der vollen Auflösung des Bildschirms. */
final class Canvas {
	private final Graphics2D g;
	private final Deque<Shape> clips = new ArrayDeque<>();

	Canvas(Graphics2D g, double scale, int x, int y) {
		this.g = g;
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS, RenderingHints.VALUE_FRACTIONALMETRICS_ON);
		g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
		g.scale(scale, scale);
		g.translate(-x, -y);
	}

	void fill(int x1, int y1, int x2, int y2, int argb) {
		g.setColor(new Color(argb, true));
		g.fill(new Rectangle2D.Double(x1, y1, Math.max(0, x2 - x1), Math.max(0, y2 - y1)));
	}

	void dot(double x, double y, double d, int argb) {
		g.setColor(new Color(argb, true));
		g.fill(new Ellipse2D.Double(x, y, d, d));
	}

	void round(int x, int y, int w, int h, int r, int argb) {
		g.setColor(new Color(argb, true));
		g.fill(new RoundRectangle2D.Double(x, y, w, h, 2 * r, 2 * r));
	}

	/** Verlauf von a nach b, schräg oder von oben nach unten. */
	void gradient(int x, int y, int w, int h, int r, int a, int b, boolean diagonal) {
		g.setPaint(new GradientPaint(x, y, new Color(a, true), diagonal ? x + w : x, y + h, new Color(b, true)));
		g.fill(new RoundRectangle2D.Double(x, y, w, h, 2 * r, 2 * r));
	}

	/** Sprechblase mit einzeln einstellbaren Ecken: oben links, oben rechts, unten rechts, unten links. */
	void bubble(int x, int y, int w, int h, int tl, int tr, int br, int bl, int a, int b) {
		g.setPaint(new GradientPaint(x, y, new Color(a, true), x + w, y + h, new Color(b, true)));
		double k = 0.45; // Abstand der Stützpunkte für runde Ecken
		Path2D p = new Path2D.Double();
		p.moveTo(x + tl, y);
		p.lineTo(x + w - tr, y);
		p.curveTo(x + w - tr * k, y, x + w, y + tr * k, x + w, y + tr);
		p.lineTo(x + w, y + h - br);
		p.curveTo(x + w, y + h - br * k, x + w - br * k, y + h, x + w - br, y + h);
		p.lineTo(x + bl, y + h);
		p.curveTo(x + bl * k, y + h, x, y + h - bl * k, x, y + h - bl);
		p.lineTo(x, y + tl);
		p.curveTo(x, y + tl * k, x + tl * k, y, x + tl, y);
		p.closePath();
		g.fill(p);
	}

	/** Feiner Rand innerhalb der Fläche. */
	void border(int x, int y, int w, int h, int r, int argb) {
		g.setColor(new Color(argb, true));
		g.setStroke(new BasicStroke(0.75f));
		g.draw(new RoundRectangle2D.Double(x + 0.375, y + 0.375, w - 0.75, h - 0.75, 2 * r, 2 * r));
	}

	/** Weicher Schatten rundherum. */
	void shadow(int x, int y, int w, int h, int r, int size, int strength) {
		// Viele dünne Lagen, nach außen immer schwächer, damit keine Stufen zu sehen sind.
		for (double i = size - 0.5; i > 0; i -= 0.5) {
			g.setColor(new Color(6, 3, 10, Math.max(1, (int) Math.round(strength * (1 - i / size) * 0.5))));
			g.fill(new RoundRectangle2D.Double(x - i, y - i + 1, w + 2 * i, h + 2 * i, 2 * (r + i), 2 * (r + i)));
		}
	}

	/** Alles Weitere nur innerhalb dieser runden Fläche; endet mit disableScissor. */
	void clipRound(int x, int y, int w, int h, int r) {
		clips.push(g.getClip() == null ? new Rectangle2D.Double(-1e5, -1e5, 2e5, 2e5) : g.getClip());
		g.clip(new RoundRectangle2D.Double(x, y, w, h, 2 * r, 2 * r));
	}

	void text(Font font, Font fallback, String s, float x, float baseline, int argb) {
		g.setColor(new Color(argb, true));
		if (fallback == null || font.canDisplayUpTo(s) < 0) {
			g.setFont(font);
			g.drawString(s, x, baseline);
		} else {
			g.drawString(attributed(font, fallback, s).getIterator(), x, baseline);
		}
	}

	/** Zeichen, die unserer Schrift fehlen (z. B. Emojis oder Kyrillisch), kommen aus der Systemschrift. */
	static AttributedString attributed(Font font, Font fallback, String s) {
		AttributedString a = new AttributedString(s);
		a.addAttribute(TextAttribute.FONT, font);
		for (int i = 0; i < s.length(); ) {
			int cp = s.codePointAt(i);
			int n = Character.charCount(cp);
			if (!font.canDisplay(cp)) a.addAttribute(TextAttribute.FONT, fallback, i, i + n);
			i += n;
		}
		return a;
	}

	void image(Image img, int x, int y, int w, int h, boolean smooth) {
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
			smooth ? RenderingHints.VALUE_INTERPOLATION_BILINEAR : RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
		g.drawImage(img, x, y, w, h, null);
	}

	/** Pixelgröße einer Länge, um Icons gleich in passender Größe vorzubereiten. */
	int pixels(int length) {
		AffineTransform t = g.getTransform();
		return Math.max(1, (int) Math.round(length * t.getScaleX()));
	}

	void enableScissor(int x1, int y1, int x2, int y2) {
		clips.push(g.getClip() == null ? new Rectangle2D.Double(-1e5, -1e5, 2e5, 2e5) : g.getClip());
		g.clip(new Rectangle2D.Double(x1, y1, Math.max(0, x2 - x1), Math.max(0, y2 - y1)));
	}

	void disableScissor() {
		g.setClip(clips.pop());
	}

	void close() {
		g.dispose();
	}
}
