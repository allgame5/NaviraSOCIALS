package eu.codeflash.navirasocials.core;

/** locked: Die Nachricht ließ sich nicht entschlüsseln. */
public record ChatMessage(long id, String from, String to, String text, String image, String imageKey, long at, boolean locked) {
	public boolean hasImage() {
		return !locked && !image.isEmpty();
	}
}
