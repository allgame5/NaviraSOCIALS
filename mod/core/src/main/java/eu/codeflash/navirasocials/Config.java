package eu.codeflash.navirasocials;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import eu.codeflash.naviracore.NaviraCore;
import eu.codeflash.naviracore.SettingsFile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Die Einstellungen der Mod. Bis auf die Serveradresse gelten sie über NaviraCORE in jeder Instanz.
 * Die Datei in config/ bleibt als Ersatz, falls der gemeinsame Ordner nicht erreichbar ist.
 */
public final class Config {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	private transient Path file;
	private transient SettingsFile shared;
	private transient SettingsFile design;

	/** Leer = Adresse aus der Jar (gradle.properties, default_server). */
	public String server = "";
	/** Freunde sehen die Serveradresse und können nachkommen. */
	public boolean shareServer = false;
	public boolean notifications = true;
	/** Töne für Nachrichten, Anfragen und Klingeln. */
	public boolean sounds = true;
	/** Design: winter, autumn, bamboo, coral, city. */
	public String color = "winter";
	/** Größe des Fensters: small, medium, large. */
	public String windowSize = "medium";
	public boolean pushToTalk = false;
	public String microphone = "";
	public String speaker = "";
	public int volume = 100;

	public static Config load(Path file) {
		boolean before = Files.exists(file);
		Config c = read(file);
		c.file = file;
		c.shared = NaviraCore.settings("navirasocials");
		c.design = NaviraCore.design();
		boolean first = c.shared.isEmpty();
		c.adopt();
		c.color = c.design.text("theme", c.color);
		// Beim ersten Mal gelten die bisherigen Einstellungen dieser Instanz für alle.
		if (first && before) c.save();
		return c;
	}

	/** Übernimmt, was der Launcher, eine andere Mod oder eine andere Instanz geändert hat. */
	public void refresh() {
		if (shared.refresh()) adopt();
		if (design.refresh()) color = design.text("theme", color);
	}

	private void adopt() {
		notifications = shared.flag("notifications", notifications);
		sounds = shared.flag("sounds", sounds);
		shareServer = shared.flag("shareServer", shareServer);
		pushToTalk = shared.flag("pushToTalk", pushToTalk);
		windowSize = shared.text("windowSize", windowSize);
		volume = Math.max(0, Math.min(200, shared.number("volume", volume)));
		microphone = shared.text("local.microphone", microphone);
		speaker = shared.text("local.speaker", speaker);
	}

	/** Farben hatten bis 1.7 eigene Namen. */
	private static String today(String color) {
		return switch (color) {
			case "navira" -> "winter";
			case "violet", "pink" -> "coral";
			case "coral" -> "autumn";
			case "green" -> "bamboo";
			default -> color;
		};
	}

	private void share() {
		// Geräte gehören zu diesem PC, „local.“ wird nicht mit anderen abgeglichen.
		shared.put(Map.of("notifications", notifications, "sounds", sounds, "shareServer", shareServer, "pushToTalk", pushToTalk,
			"windowSize", windowSize, "volume", volume, "local.microphone", microphone, "local.speaker", speaker));
		if (!color.equals(design.text("theme", "winter"))) design.put(Map.of("theme", color));
	}

	private static Config read(Path file) {
		if (Files.exists(file)) {
			try {
				Config c = GSON.fromJson(Files.readString(file), Config.class);
				if (c != null) {
					c.volume = Math.max(0, Math.min(200, c.volume));
					// Von Hand auf null gesetzte Werte dürfen nicht zum Absturz führen.
					Config standard = new Config();
					if (c.server == null) c.server = standard.server;
					c.color = today(c.color == null ? standard.color : c.color);
					if (c.windowSize == null) c.windowSize = standard.windowSize;
					if (c.microphone == null) c.microphone = standard.microphone;
					if (c.speaker == null) c.speaker = standard.speaker;
					return c;
				}
			} catch (IOException | RuntimeException e) {
				System.err.println("[NaviraSOCIALS] Einstellungen nicht lesbar, nehme Standardwerte: " + e);
			}
		}
		return new Config();
	}

	public void save() {
		share();
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, GSON.toJson(this));
		} catch (IOException e) {
			System.err.println("[NaviraSOCIALS] Einstellungen nicht gespeichert: " + e);
		}
	}

	public String address() {
		if (server != null && !server.isBlank()) return server;
		try (java.io.InputStream in = Config.class.getResourceAsStream("/navirasocials-server.txt")) {
			return in == null ? "localhost:8080" : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
		} catch (IOException e) {
			return "localhost:8080";
		}
	}
}
