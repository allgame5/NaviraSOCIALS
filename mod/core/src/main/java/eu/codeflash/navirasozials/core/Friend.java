package eu.codeflash.navirasozials.core;

/** Freund bzw. Person in einer Anfrage- oder Blockierliste. */
public final class Friend {
	public final String id;
	public String name;
	public boolean online;
	public String activity = "none";
	public String server = "";
	public long lastSeen;
	public int unread;
	/** Öffentlicher Schlüssel laut Server. */
	public String key = "";
	/** Bis wann „schreibt …“ angezeigt wird (Millisekunden). */
	public long typingUntil;

	public Friend(String id, String name) {
		this.id = id;
		this.name = name;
	}
}
