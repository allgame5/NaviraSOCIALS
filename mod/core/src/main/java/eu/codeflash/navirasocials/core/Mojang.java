package eu.codeflash.navirasocials.core;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Base64;
import javax.imageio.ImageIO;

/** Direkte Anfragen an Mojang, damit wir von keiner Minecraft-Version abhängen. */
public final class Mojang {
	private static final String SESSION = "https://sessionserver.mojang.com/session/minecraft/";
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();

	private Mojang() {}

	/** Dieselbe Anfrage, die Minecraft beim Betreten eines Servers stellt. Der Token geht nur an Mojang. */
	public static void join(String accessToken, String playerId, String serverId) throws IOException, InterruptedException {
		JsonObject o = new JsonObject();
		o.addProperty("accessToken", accessToken);
		o.addProperty("selectedProfile", playerId.replace("-", ""));
		o.addProperty("serverId", serverId);
		HttpResponse<Void> r = HTTP.send(HttpRequest.newBuilder(URI.create(SESSION + "join")).timeout(Duration.ofSeconds(10))
			.header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(o.toString())).build(),
			HttpResponse.BodyHandlers.discarding());
		if (r.statusCode() != 204) throw new IOException("Mojang: " + r.statusCode());
	}

	/** Kopf des Skins mit der zweiten Ebene, 8×8; null, wenn es keinen gibt. */
	public static BufferedImage head(String playerId) throws IOException, InterruptedException {
		String id = playerId.replace("-", "");
		if (!id.matches("[0-9a-f]{32}")) return null;
		HttpResponse<String> r = HTTP.send(get(SESSION + "profile/" + id), HttpResponse.BodyHandlers.ofString());
		if (r.statusCode() != 200) return null;
		for (JsonElement e : JsonParser.parseString(r.body()).getAsJsonObject().getAsJsonArray("properties")) {
			JsonObject p = e.getAsJsonObject();
			if (!p.get("name").getAsString().equals("textures")) continue;
			String json = new String(Base64.getDecoder().decode(p.get("value").getAsString()), StandardCharsets.UTF_8);
			JsonObject skin = JsonParser.parseString(json).getAsJsonObject().getAsJsonObject("textures").getAsJsonObject("SKIN");
			if (skin == null) return null;
			URI url = URI.create(skin.get("url").getAsString().replaceFirst("^http:", "https:"));
			if (!"textures.minecraft.net".equals(url.getHost())) return null;
			HttpResponse<byte[]> img = HTTP.send(get(url.toString()), HttpResponse.BodyHandlers.ofByteArray());
			return img.statusCode() == 200 ? cut(ImageIO.read(new ByteArrayInputStream(img.body()))) : null;
		}
		return null;
	}

	private static HttpRequest get(String url) {
		return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(10)).GET().build();
	}

	private static BufferedImage cut(BufferedImage skin) {
		if (skin == null || skin.getWidth() < 64 || skin.getHeight() < 32) return null;
		BufferedImage out = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = out.createGraphics();
		g.drawImage(skin, 0, 0, 8, 8, 8, 8, 16, 16, null);
		g.drawImage(skin, 0, 0, 8, 8, 40, 8, 48, 16, null);
		g.dispose();
		return out;
	}
}
