package eu.codeflash.navirasozials.mc;

import com.mojang.blaze3d.platform.InputConstants;
import eu.codeflash.navirasozials.Sozials;
import eu.codeflash.navirasozials.ui.Key;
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
final class SozialsScreen extends Screen {
	private final SozialsClient client;
	final Screen parent;
	private final Picture picture = new Picture();
	/** Unsichtbar. Sagt Minecraft, wann getippt wird, damit das System Texteingaben liefert. */
	private EditBox typing;
	boolean talkHeld;
	int drawn;

	SozialsScreen(SozialsClient client, Screen parent) {
		super(Component.literal("NaviraSOZIALS"));
		this.client = client;
		this.parent = parent;
	}

	private Sozials sozials() {
		return client.sozials();
	}

	@Override
	protected void init() {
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
		sozials().closed();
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
		if (sozials().view == null) return;
		boolean wanted = sozials().view.typing();
		if (wanted != typing.isFocused()) setFocused(wanted ? typing : null);
		picture.draw(g, sozials().view.frame(width, height, Minecraft.getInstance().getWindow().getGuiScale(), mx, my));
		drawn++;
	}

	// ---------------------------------------------------------------- Eingaben

	private boolean click(double x, double y, int button) {
		if (button == InputConstants.MOUSE_BUTTON_LEFT && sozials().view != null) sozials().view.click(x, y);
		return true;
	}

	private boolean key(int key, int modifiers, boolean isOpenKey, boolean isTalkKey) {
		if (sozials().view == null) return false;
		if (!sozials().view.typing()) {
			if (isTalkKey) talkHeld = true;
			if (isOpenKey) {
				client.closeScreen();
				return true;
			}
		}
		sozials().view.key(translate(key), (modifiers & InputConstants.MOD_CONTROL) != 0);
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
		return click(event.x(), event.y(), event.button());
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		return key(event.key(), event.modifiers(), client.openKey.matches(event), client.talkKey.matches(event));
	}

	@Override
	public boolean keyReleased(KeyEvent event) {
		if (client.talkKey.matches(event)) talkHeld = false;
		return true;
	}

	@Override
	public boolean charTyped(CharacterEvent event) {
		if (sozials().view != null) sozials().view.typed(Character.toString(event.codepoint()));
		return true;
	}
	//#else
	private char high;

	@Override
	public boolean mouseClicked(double x, double y, int button) {
		return click(x, y, button);
	}

	@Override
	public boolean keyPressed(int key, int scan, int modifiers) {
		return key(key, modifiers, client.openKey.matches(key, scan), client.talkKey.matches(key, scan));
	}

	@Override
	public boolean keyReleased(int key, int scan, int modifiers) {
		if (client.talkKey.matches(key, scan)) talkHeld = false;
		return true;
	}

	/** Emojis kommen hier in zwei Hälften an. */
	@Override
	public boolean charTyped(char c, int modifiers) {
		if (sozials().view == null) return true;
		if (Character.isHighSurrogate(c)) {
			high = c;
		} else if (Character.isLowSurrogate(c)) {
			if (high != 0) sozials().view.typed(new String(new char[] {high, c}));
			high = 0;
		} else {
			sozials().view.typed(String.valueOf(c));
		}
		return true;
	}
	//#endif

	@Override
	public boolean mouseScrolled(double x, double y, double dx, double dy) {
		if (sozials().view != null) sozials().view.scroll(x, y, dy);
		return true;
	}

	@Override
	public void onFilesDrop(List<Path> files) {
		if (sozials().view != null) sozials().view.filesDropped(files);
	}
}
