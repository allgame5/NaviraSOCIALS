package eu.codeflash.navirasozials;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class Config {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	private transient Path file;

	/** Leer = Adresse aus der Jar (gradle.properties, default_server). */
	public String server = "";
	/** Freunde sehen die Serveradresse und können nachkommen. */
	public boolean shareServer = false;
	public boolean notifications = true;
	/** Töne für Nachrichten, Anfragen und Klingeln. */
	public boolean sounds = true;
	/** Akzentfarbe: violet, blue, pink, coral, green. */
	public String accent = "violet";
	/** Größe des Fensters: small, medium, large. */
	public String windowSize = "medium";
	public boolean pushToTalk = false;
	public String microphone = "";
	public String speaker = "";
	public int volume = 100;

	public static Config load(Path file) {
		Config c = read(file);
		c.file = file;
		return c;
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
					if (c.accent == null) c.accent = standard.accent;
					if (c.windowSize == null) c.windowSize = standard.windowSize;
					if (c.microphone == null) c.microphone = standard.microphone;
					if (c.speaker == null) c.speaker = standard.speaker;
					return c;
				}
			} catch (IOException | RuntimeException e) {
				System.err.println("[NaviraSOZIALS] Einstellungen nicht lesbar, nehme Standardwerte: " + e);
			}
		}
		return new Config();
	}

	public void save() {
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, GSON.toJson(this));
		} catch (IOException e) {
			System.err.println("[NaviraSOZIALS] Einstellungen nicht gespeichert: " + e);
		}
	}

	public String address() {
		if (server != null && !server.isBlank()) return server;
		try (java.io.InputStream in = Config.class.getResourceAsStream("/navirasozials-server.txt")) {
			return in == null ? "localhost:8080" : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).trim();
		} catch (IOException e) {
			return "localhost:8080";
		}
	}
}
