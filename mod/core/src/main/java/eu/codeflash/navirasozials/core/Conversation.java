package eu.codeflash.navirasozials.core;

import java.util.ArrayList;
import java.util.List;

public final class Conversation {
	public final List<ChatMessage> messages = new ArrayList<>();
	/** Kennungen aus dem verschlüsselten Teil, damit keine Nachricht doppelt untergeschoben werden kann. */
	final java.util.Set<String> seen = new java.util.HashSet<>();
	long oldest = Long.MAX_VALUE;
	public boolean loaded;
	public boolean loading;
	public boolean more;
}
