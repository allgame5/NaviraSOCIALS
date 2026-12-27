package eu.codeflash.navirasocials;

import eu.codeflash.navirasocials.core.Call;
import eu.codeflash.navirasocials.core.ChatMessage;
import eu.codeflash.navirasocials.core.Friend;
import eu.codeflash.navirasocials.core.Identity;
import eu.codeflash.navirasocials.core.Mojang;
import eu.codeflash.navirasocials.core.SocialClient;
import eu.codeflash.navirasocials.ui.Overlay;
import eu.codeflash.navirasocials.ui.SocialView;
import eu.codeflash.navirasocials.voice.Chime;
import eu.codeflash.navirasocials.voice.VoiceEngine;

import java.nio.file.Files;
import java.nio.file.Path;

/** Die Mod ohne Minecraft: verbindet Oberfläche, Netzwerk und Ton. */
public final class Socials implements SocialClient.Listener {
	private final Texts texts = new Texts();
	public final Platform platform;
	public final Config config;
	public final SocialClient client;
	public final VoiceEngine voice;
	public final Overlay overlay = new Overlay(this);
	/** Das offene Fenster oder null. */
	public SocialView view;
	public volatile boolean muted;
	private volatile boolean talkKeyDown;
	private int ticks;

	public Socials(Platform platform) {
		if (System.getProperty("java.awt.headless") == null) System.setProperty("java.awt.headless", "true");
		this.platform = platform;
		config = Config.load(platform.configDir().resolve("navirasocials.json"));
		client = new SocialClient(platform::execute, new Identity() {
			@Override
			public String name() {
				return platform.playerName();
			}

			@Override
			public String id() {
				return platform.playerId();
			}

			@Override
			public void joinMojang(String serverId) throws Exception {
				Mojang.join(platform.accessToken(), platform.playerId(), serverId);
			}
		}, this, keyFolder());
		voice = new VoiceEngine(client::sendVoice, () -> !muted && (!config.pushToTalk || talkKeyDown),
			() -> config.volume / 100.0, what -> platform.execute(() -> overlay.toast(tr("title.voice"), tr("error." + what))));
	}

	/** Vor der Umbenennung hieß der Ordner .navirasozials. Wer ihn hat, behält seinen Schlüssel und seinen Verlauf. */
	private static Path keyFolder() {
		Path home = Path.of(System.getProperty("user.home"));
		Path now = home.resolve(".navirasocials");
		Path before = home.resolve(".navirasozials");
		return !Files.exists(now) && Files.exists(before) ? before : now;
	}

	public String tr(String key, Object... args) {
		return texts.get(platform.german(), key, args);
	}

	public void start() {
		client.connect(config.address());
	}

	public void stop() {
		voice.stop();
		client.shutdown();
	}

	/** 20-mal pro Sekunde auf dem Hauptthread. */
	public void tick(boolean talkKey) {
		talkKeyDown = talkKey;
		if (ticks++ % 20 == 0) {
			client.checkAlive();
			client.setStatus(platform.activity(), config.shareServer ? platform.serverAddress() : "");
		}
		Call call = client.call;
		if (call != null && call.state != Call.State.LIVE && ticks % 40 == 0) {
			if (call.state == Call.State.INCOMING) chime(659, 784, 988);
			else chime(440);
		}
	}

	private void chime(double... tones) {
		if (config.sounds) Chime.play(config.speaker, tones);
	}

	/** Öffnet das Fenster; bei einem Call gleich den passenden Chat. */
	public void open() {
		if (view == null) view = new SocialView(this, client.call == null ? null : client.call.peer);
		platform.openScreen();
	}

	/** Vom Adapter aufzurufen, sobald der Bildschirm da ist. settings: gleich mit den Einstellungen, etwa aus Mod Menu. */
	public void shown(boolean settings) {
		if (view == null) view = new SocialView(this, null);
		if (settings) view.showSettings();
	}

	/** Vom Adapter aufzurufen, wenn der Bildschirm verschwindet. */
	public void closed() {
		if (view != null) view.dispose();
		view = null;
	}

	public void toggleMute() {
		if (client.call == null) return;
		muted = !muted;
		chime(muted ? 392 : 587);
	}

	// ---------------------------------------------------------------- Ereignisse vom Server

	@Override
	public void onNotice(String code, String name) {
		overlay.toast(tr("title.friends"), tr("notice." + code, name));
		if (!code.equals("sent")) chime(587, 880);
	}

	@Override
	public void onError(String code, String arg) {
		overlay.toast(tr("title.error"), tr("error." + code, arg));
	}

	@Override
	public void onMessage(Friend from, ChatMessage m) {
		if (view != null && view.isShowing(from.id)) {
			client.markRead(from);
			return;
		}
		if (!config.notifications) return;
		overlay.toast(from, m.locked() ? tr("message.locked") : m.text().isEmpty() ? tr("message.image") : m.text().replace('\n', ' '));
		chime(880);
	}

	@Override
	public void onCall(Call call, String reason) {
		if (call != null && call.state == Call.State.LIVE) {
			muted = false;
			voice.start(config.microphone, config.speaker);
		} else if (call == null) {
			voice.stop();
			overlay.toast(tr("title.voice"), tr("call." + reason));
		}
	}

	@Override
	public void onVoice(byte[] packet) {
		voice.receive(packet);
	}
}
