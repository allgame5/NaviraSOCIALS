package eu.codeflash.navirasocials;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.IllegalFormatException;

/** Texte auf Deutsch oder Englisch, je nach Sprache in Minecraft. */
final class Texts {
	private final JsonObject de = load("de_de");
	private final JsonObject en = load("en_us");

	private static JsonObject load(String name) {
		try (InputStream in = Texts.class.getResourceAsStream("/assets/navirasocials/lang/" + name + ".json")) {
			if (in == null) return new JsonObject();
			return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
		} catch (IOException e) {
			return new JsonObject();
		}
	}

	String get(boolean german, String key, Object... args) {
		String k = "navirasocials." + key;
		JsonObject t = german ? de : en;
		if (!t.has(k)) return key;
		try {
			return String.format(t.get(k).getAsString(), args);
		} catch (IllegalFormatException e) {
			return t.get(k).getAsString();
		}
	}
}
