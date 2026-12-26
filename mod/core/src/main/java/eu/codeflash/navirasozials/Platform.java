package eu.codeflash.navirasozials;

import java.nio.file.Path;

/** Alles, was NaviraSOZIALS von Minecraft braucht. Pro Spielversion gibt es dafür einen kleinen Adapter. */
public interface Platform {
	String playerName();

	/** UUID des Accounts mit Bindestrichen. */
	String playerId();

	String accessToken();

	/** Führt etwas auf dem Hauptthread des Spiels aus. */
	void execute(Runnable task);

	Path gameDir();

	Path configDir();

	boolean german();

	/** menu, singleplayer oder multiplayer */
	String activity();

	/** Adresse des aktuellen Servers; leer, wenn man dort nicht nachkommen kann. */
	String serverAddress();

	void openScreen();

	void closeScreen();

	/** Verlässt die Welt und verbindet zu diesem Server. */
	void join(String address);

	String clipboard();

	void setClipboard(String text);

	/** Anzeigename der Taste. Tasten: open, mute, talk. */
	String keyName(String key);

	/** Name der anderen Funktion, die dieselbe Taste nutzt; sonst leer. */
	String keyConflict(String key);

	boolean keyIsDefault(String key);

	void resetKey(String key);
}
