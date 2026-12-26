package eu.codeflash.navirasozials.mc;

import com.mojang.blaze3d.platform.InputConstants;
import eu.codeflash.navirasozials.Platform;
import eu.codeflash.navirasozials.Sozials;
import eu.codeflash.navirasozials.ui.Surface;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
//#if MC >= 260000
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
//#else
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
//#endif
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConnectScreen;
//#if MC < 12106
import net.minecraft.client.gui.screens.GenericMessageScreen;
//#endif
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
//#if MC >= 12106
import net.minecraft.client.multiplayer.ClientLevel;
//#endif
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;

import java.nio.file.Path;

/** Verbindet den versionsunabhängigen Kern mit dieser Minecraft-Version. */
public final class SozialsClient implements ClientModInitializer, Platform {
	private static final boolean SELF_TEST = Boolean.getBoolean("navirasozials.selftest");

	private final Minecraft mc = Minecraft.getInstance();
	private Sozials sozials;
	private final Picture overlay = new Picture();

	//#if MC >= 12109
	private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(Picture.id("main"));
	//#else
	private static final String CATEGORY = "key.categories.navirasozials";
	//#endif
	KeyMapping openKey;
	private KeyMapping muteKey;
	KeyMapping talkKey;
	private int testTicks;
	private int testStep;
	private int overlayDrawn;

	@Override
	public void onInitializeClient() {
		openKey = key("open", InputConstants.KEY_O);
		muteKey = key("mute", InputConstants.KEY_N);
		talkKey = key("talk", InputConstants.KEY_B);

		ClientLifecycleEvents.CLIENT_STARTED.register(client -> {
			sozials = new Sozials(this);
			sozials.start();
		});
		ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
			if (sozials != null) sozials.stop();
		});
		ClientTickEvents.END_CLIENT_TICK.register(client -> tick());

		//#if MC >= 260400
		HudElementRegistry.addLast(Picture.id("overlay"), g -> hud(g));
		//#elif MC >= 260000
		HudElementRegistry.addLast(Picture.id("overlay"), (g, delta) -> hud(g));
		//#else
		HudRenderCallback.EVENT.register((g, delta) -> hud(g));
		//#endif

		ScreenEvents.AFTER_INIT.register((client, screen, w, h) -> {
			if (screen instanceof SozialsScreen) return;
			if (screen instanceof TitleScreen || screen instanceof PauseScreen) {
				Button button = Button.builder(Component.literal("Sozials"), b -> open()).bounds(6, 6, 60, 20).build();
				//#if MC >= 260000
				Screens.getWidgets(screen).add(button);
				//#else
				Screens.getButtons(screen).add(button);
				//#endif
			}
			//#if MC >= 260400
			ScreenEvents.afterExtract(screen).register((s, g) -> overlay(g, g.mouseX(), g.mouseY()));
			//#elif MC >= 260000
			ScreenEvents.afterExtract(screen).register((s, g, mx, my, delta) -> overlay(g, mx, my));
			//#else
			ScreenEvents.afterRender(screen).register((s, g, mx, my, delta) -> overlay(g, mx, my));
			//#endif
			//#if MC >= 12109
			ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> sozials == null || !sozials.overlay.click(event.x(), event.y()));
			//#else
			ScreenMouseEvents.allowMouseClick(screen).register((s, mx, my, b) -> sozials == null || !sozials.overlay.click(mx, my));
			//#endif
		});
	}

	private static KeyMapping key(String name, int code) {
		KeyMapping k = new KeyMapping("key.navirasozials." + name, code, CATEGORY);
		//#if MC >= 260000
		return KeyMappingHelper.registerKeyMapping(k);
		//#else
		return KeyBindingHelper.registerKeyBinding(k);
		//#endif
	}

	private void open() {
		if (sozials != null) sozials.open();
	}

	private void tick() {
		if (sozials == null) return;
		while (openKey.consumeClick()) open();
		while (muteKey.consumeClick()) sozials.toggleMute();
		sozials.tick(screen() instanceof SozialsScreen s ? s.talkHeld : talkKey.isDown());
		if (SELF_TEST) selfTest();
	}

	/** Nur für den automatischen Test: Fenster öffnen, bedienen, schließen und das Spiel beenden. */
	private void selfTest() {
		testTicks++;
		SozialsScreen s = screen() instanceof SozialsScreen x ? x : null;
		switch (testStep) {
			case 0 -> { // Das Hauptmenü muss wirklich zu sehen sein, nicht nur der Ladebildschirm.
				if (screen() == null || overlayDrawn < 5) {
					if (testTicks % 100 == 0) sozials.overlay.toast("Test", "Hinweis über dem Hauptmenü");
					if (testTicks == 1) sozials.overlay.toast("Test", "Hinweis über dem Hauptmenü");
					break;
				}
				open();
				next();
			}
			case 1 -> {
				if (s == null || s.drawn < 5) break;
				sozials.view.click(mc.getWindow().getGuiScaledWidth() / 2.0, 20);
				sozials.view.typed("ä😀");
				next();
			}
			case 2 -> {
				if (testTicks < 160 || s == null || s.drawn < 20) break;
				closeScreen();
				next();
			}
			case 3 -> finish(s == null);
			default -> { }
		}
		if (testTicks > 2400) finish(false);
	}

	private void next() {
		testStep++;
		testTicks = 0;
	}

	private void finish(boolean ok) {
		System.out.println(ok ? "NAVIRASOZIALS_SELFTEST_OK" : "NAVIRASOZIALS_SELFTEST_FAILED bei Schritt " + testStep + ", " + screen());
		testStep = 9;
		testTicks = -100000;
		mc.stop();
	}

	Sozials sozials() {
		return sozials;
	}

	// ---------------------------------------------------------------- Zeichnen

	//#if MC >= 260000
	private void hud(net.minecraft.client.gui.GuiGraphicsExtractor g) {
	//#else
	private void hud(net.minecraft.client.gui.GuiGraphics g) {
	//#endif
		if (screen() == null) overlay(g, -1, -1);
	}

	//#if MC >= 260000
	private void overlay(net.minecraft.client.gui.GuiGraphicsExtractor g, int mx, int my) {
	//#else
	private void overlay(net.minecraft.client.gui.GuiGraphics g, int mx, int my) {
	//#endif
		if (sozials == null) return;
		Surface s = sozials.overlay.frame(mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScale(), mx, my);
		if (s == null) return;
		overlay.draw(g, s);
		overlayDrawn++;
	}

	// ---------------------------------------------------------------- Platform

	Screen screen() {
		//#if MC >= 260200
		return mc.gui.screen();
		//#else
		return mc.screen;
		//#endif
	}

	private void show(Screen s) {
		//#if MC >= 260200
		mc.gui.setScreen(s);
		//#else
		mc.setScreen(s);
		//#endif
	}

	@Override
	public String playerName() {
		return mc.getUser().getName();
	}

	@Override
	public String playerId() {
		return mc.getUser().getProfileId().toString();
	}

	@Override
	public String accessToken() {
		return mc.getUser().getAccessToken();
	}

	@Override
	public void execute(Runnable task) {
		mc.execute(task);
	}

	@Override
	public Path gameDir() {
		return mc.gameDirectory.toPath();
	}

	@Override
	public Path configDir() {
		return FabricLoader.getInstance().getConfigDir();
	}

	@Override
	public boolean german() {
		return mc.getLanguageManager().getSelected().startsWith("de");
	}

	@Override
	public String activity() {
		return mc.level == null ? "menu" : mc.hasSingleplayerServer() ? "singleplayer" : "multiplayer";
	}

	@Override
	public String serverAddress() {
		ServerData d = mc.getCurrentServer();
		return mc.level == null || mc.hasSingleplayerServer() || d == null || d.isLan() || d.isRealm() ? "" : d.ip;
	}

	@Override
	public void openScreen() {
		Screen current = screen();
		if (!(current instanceof SozialsScreen)) show(new SozialsScreen(this, current));
	}

	@Override
	public void closeScreen() {
		if (screen() instanceof SozialsScreen s) show(s.parent);
	}

	@Override
	public void join(String address) {
		if (!ServerAddress.isValidAddress(address)) return;
		if (mc.level != null) {
			// Dieselben Schritte wie „Speichern und zurück“ im Pausemenü.
			//#if MC >= 12109
			mc.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE);
			//#elif MC >= 12106
			mc.level.disconnect(ClientLevel.DEFAULT_QUIT_MESSAGE);
			mc.disconnectWithSavingScreen();
			//#else
			mc.level.disconnect();
			mc.disconnect(new GenericMessageScreen(Component.translatable("menu.savingLevel")));
			//#endif
		}
		TitleScreen title = new TitleScreen();
		show(title);
		ConnectScreen.startConnecting(title, mc, ServerAddress.parseString(address),
			new ServerData(address, address, ServerData.Type.OTHER), false, null);
	}

	@Override
	public String clipboard() {
		return mc.keyboardHandler.getClipboard();
	}

	@Override
	public void setClipboard(String text) {
		mc.keyboardHandler.setClipboard(text);
	}

	@Override
	public String keyName(String key) {
		// Mit Zahl aufgerufen, weil es die Fassung ohne in 26.4 nicht mehr gibt.
		return (key.equals("talk") ? talkKey : openKey).getTranslatedKeyMessage().getString(100);
	}
}
