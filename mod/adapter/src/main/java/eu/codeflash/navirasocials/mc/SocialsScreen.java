package eu.codeflash.navirasocials.mc;

import com.mojang.blaze3d.platform.InputConstants;
import eu.codeflash.navirasocials.Socials;
import eu.codeflash.navirasocials.ui.Key;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
//#if MC >= 12109
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
//#endif
import net.minecraft.network.chat.Component;

import java.nio.file.Path;
import java.util.List;

/** Hülle um das Fenster aus dem Kern: reicht Eingaben weiter und zeigt das Bild. */
final class SocialsScreen extends Screen {
	private final SocialsClient client;
	final Screen parent;
	/** Beim ersten Öffnen gleich die Einstellungen zeigen, etwa aus Mod Menu. */
	private boolean settings;
	/** Bis die gerade belegte Taste losgelassen wird, soll sie noch nichts auslösen. */
	private boolean justBound;
	private final Picture picture = new Picture();
	/** Unsichtbar. Sagt Minecraft, wann getippt wird, damit das System Texteingaben liefert. */
	private EditBox typing;
	boolean talkHeld;
	int drawn;

	SocialsScreen(SocialsClient client, Screen parent, boolean settings) {
		super(Component.literal("NaviraSOCIALS"));
		this.client = client;
		this.parent = parent;
		this.settings = settings;
	}

	private Socials socials() {
		return client.socials();
	}

	@Override
	protected void init() {
		socials().shown(settings);
		settings = false;
		typing = new EditBox(font, -300, -300, 20, 20, Component.literal(""));
		addWidget(typing);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void onClose() {
		client.closeScreen();
	}

	@Override
	public void removed() {
		setFocused(null);
		picture.release();
		socials().closed();
		super.removed();
	}

	//#if MC >= 260400
	@Override
	public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor g) {
		super.extractRenderState(g);
		int mx = g.mouseX();
		int my = g.mouseY();
	//#elif MC >= 260000
	@Override
	public void extractRenderState(net.minecraft.client.gui.GuiGraphicsExtractor g, int mx, int my, float delta) {
		super.extractRenderState(g, mx, my, delta);
	//#else
	@Override
	public void render(net.minecraft.client.gui.GuiGraphics g, int mx, int my, float delta) {
		super.render(g, mx, my, delta);
	//#endif
		if (socials().view == null) return;
		boolean wanted = socials().view.typing();
		if (wanted != typing.isFocused()) setFocused(wanted ? typing : null);
		picture.draw(g, socials().view.frame(width, height, Minecraft.getInstance().getWindow().getGuiScale(), mx, my));
		drawn++;
	}

	// ---------------------------------------------------------------- Eingaben

	private boolean click(double x, double y, int button, boolean isOpenKey, boolean isTalkKey) {
		if (socials().view == null) return true;
		if (button == InputConstants.MOUSE_BUTTON_LEFT) {
			socials().view.click(x, y);
		} else if (!bind(InputConstants.Type.MOUSE.getOrCreate(button))) {
			if (isTalkKey) talkHeld = true;
			if (isOpenKey) client.closeScreen();
		}
		return true;
	}

	private boolean released(boolean isTalkKey) {
		if (isTalkKey) talkHeld = false;
		if (socials().view != null) socials().view.released();
		return true;
	}

	/** Belegt die Funktion, für die in den Einstellungen gerade eine Taste gesucht wird. Esc entfernt die Belegung. */
	boolean bind(InputConstants.Key key) {
		String wanted = socials().view == null ? null : socials().view.capturing();
		if (wanted == null) return false;
		boolean none = key.getType() != InputConstants.Type.MOUSE && key.getValue() == InputConstants.KEY_ESCAPE;
		client.bind(wanted, none ? InputConstants.UNKNOWN : key);
		socials().view.captured();
		return true;
	}

	private boolean key(InputConstants.Key pressed, int key, int modifiers, boolean isOpenKey, boolean isTalkKey, boolean isMuteKey) {
		if (socials().view == null) return false;
		if (justBound) return true;
		if (bind(pressed)) {
			justBound = true;
			return true;
		}
		if (!socials().view.typing()) {
			if (isTalkKey) talkHeld = true;
			if (isMuteKey) socials().toggleMute();
			if (isOpenKey) {
				client.closeScreen();
				return true;
			}
		}
		socials().view.key(translate(key), (modifiers & InputConstants.MOD_CONTROL) != 0);
		return true;
	}

	/** Bewusst mit if statt switch: Die Nummern unterscheiden sich je nach Version. */
	private static Key translate(int k) {
		if (k == InputConstants.KEY_ESCAPE) return Key.ESCAPE;
		if (k == InputConstants.KEY_RETURN || k == InputConstants.KEY_NUMPADENTER) return Key.ENTER;
		if (k == InputConstants.KEY_BACKSPACE) return Key.BACKSPACE;
		if (k == InputConstants.KEY_DELETE) return Key.DELETE;
		if (k == InputConstants.KEY_LEFT) return Key.LEFT;
		if (k == InputConstants.KEY_RIGHT) return Key.RIGHT;
		if (k == InputConstants.KEY_HOME) return Key.HOME;
		if (k == InputConstants.KEY_END) return Key.END;
		if (k == InputConstants.KEY_A) return Key.A;
		if (k == InputConstants.KEY_C) return Key.C;
		if (k == InputConstants.KEY_V) return Key.V;
		if (k == InputConstants.KEY_X) return Key.X;
		return Key.OTHER;
	}

	//#if MC >= 12109
	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		return click(event.x(), event.y(), event.button(), client.openKey.matchesMouse(event), client.talkKey.matchesMouse(event));
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		return released(client.talkKey.matchesMouse(event));
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		return key(InputConstants.getKey(event), event.key(), event.modifiers(), client.openKey.matches(event), client.talkKey.matches(event), client.muteKey.matches(event));
	}

	@Override
	public boolean keyReleased(KeyEvent event) {
		justBound = false;
		if (client.talkKey.matches(event)) talkHeld = false;
		return true;
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		if (socials().view != null) socials().view.typed(Character.toString(event.codepoint()));
		return true;
	}
	//#else
	private char high;

	@Override
	public boolean mouseClicked(double x, double y, int button) {
		return click(x, y, button, client.openKey.matchesMouse(button), client.talkKey.matchesMouse(button));
	}

	@Override
	public boolean mouseReleased(double x, double y, int button) {
		return released(client.talkKey.matchesMouse(button));
	}

	@Override
	public boolean keyPressed(int key, int scan, int modifiers) {
		return key(InputConstants.getKey(key, scan), key, modifiers, client.openKey.matches(key, scan), client.talkKey.matches(key, scan), client.muteKey.matches(key, scan));
	}

	@Override
	public boolean keyReleased(int key, int scan, int modifiers) {
		justBound = false;
		if (client.talkKey.matches(key, scan)) talkHeld = false;
		return true;
	}

	/** Emojis kommen hier in zwei Hälften an. */
	@Override
	public boolean charTyped(char c, int modifiers) {
		if (socials().view == null) return true;
		if (Character.isHighSurrogate(c)) {
			high = c;
		} else if (Character.isLowSurrogate(c)) {
			if (high != 0) socials().view.typed(new String(new char[] {high, c}));
			high = 0;
		} else {
			socials().view.typed(String.valueOf(c));
		}
		return true;
	}
	//#endif

	@Override
	public boolean mouseScrolled(double x, double y, double dx, double dy) {
		if (socials().view != null) socials().view.scroll(x, y, dy);
		return true;
	}

	@Override
	public void onFilesDrop(List<Path> files) {
		if (socials().view != null) socials().view.filesDropped(files);
	}
}
