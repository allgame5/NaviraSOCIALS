package eu.codeflash.navirasocials.core;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.reflect.TypeToken;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Der eigene geheime Schlüssel und die bekannten Schlüssel der Freunde.
 * Liegt im Benutzerordner und nicht in der Minecraft-Instanz, damit alle Versionen denselben Schlüssel nutzen.
 */
public final class Vault {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final int VERSION = 2;
	private static final int HEAD = 1 + 2 * Crypto.KEY;
	private static final int PAD = 64;

	record Opened(String uid, String text, String imageKey) {}

	/** Der eigene Schlüssel, verpackt für genau ein anderes Gerät. */
	record Handover(String key, String box) {}

	private final Path dir;
	private final PrivateKey secret;
	private final byte[] mine;
	/** Person → Schlüssel, denen vertraut wird; der letzte ist der aktuelle. */
	private final Map<String, List<String>> trusted;
	private final Map<String, byte[]> chatKeys = new HashMap<>();

	public Vault(Path dir) throws IOException {
		this.dir = dir;
		Files.createDirectories(dir);
		restrict(dir, "rwx------");
		Path file = dir.resolve("identity.json");
		try {
			if (!Files.exists(file)) create(file);
			JsonObject o = GSON.fromJson(Files.readString(file), JsonObject.class);
			secret = KeyFactory.getInstance("X25519").generatePrivate(new PKCS8EncodedKeySpec(unb64(o.get("secret").getAsString())));
			mine = unb64(o.get("public").getAsString());
			// Passen die beiden Hälften zusammen?
			KeyPair probe = Crypto.newKeyPair();
			if (!Arrays.equals(Crypto.agree(secret, Crypto.raw(probe.getPublic())), Crypto.agree(probe.getPrivate(), mine))) {
				throw new GeneralSecurityException("Schlüssel passen nicht zusammen");
			}
		} catch (GeneralSecurityException | RuntimeException e) {
			// Nicht still ersetzen: Sonst wären alle alten Nachrichten verloren.
			throw new IOException("Schlüsseldatei beschädigt: " + file, e);
		}
		trusted = loadTrusted();
	}

	private static void create(Path file) throws IOException {
		KeyPair k = Crypto.newKeyPair();
		JsonObject o = new JsonObject();
		o.addProperty("hinweis", "Geheim! Wer diese Datei hat, kann deine Nachrichten lesen.");
		o.addProperty("secret", b64(k.getPrivate().getEncoded()));
		o.addProperty("public", b64(Crypto.raw(k.getPublic())));
		Path tmp = Files.createTempFile(file.getParent(), "identity", ".tmp");
		try {
			restrict(tmp, "rw-------");
			Files.writeString(tmp, GSON.toJson(o));
			Files.move(tmp, file); // schlägt fehl, wenn ein zweites Spiel schneller war
		} catch (FileAlreadyExistsException ignored) {
			// dann gilt dessen Schlüssel
		} finally {
			Files.deleteIfExists(tmp);
		}
	}

	private static void restrict(Path p, String rights) throws IOException {
		try {
			Files.setPosixFilePermissions(p, PosixFilePermissions.fromString(rights));
		} catch (UnsupportedOperationException ignored) {
			// Windows: Der Benutzerordner ist bereits nur für den Benutzer lesbar.
		}
	}

	private Map<String, List<String>> loadTrusted() throws IOException {
		Path file = dir.resolve("trusted.json");
		if (!Files.exists(file)) return new HashMap<>();
		try {
			Map<String, List<String>> m = GSON.fromJson(Files.readString(file), new TypeToken<Map<String, List<String>>>() {}.getType());
			return m == null ? new HashMap<>() : new HashMap<>(m);
		} catch (RuntimeException e) {
			throw new IOException("Schlüsseldatei beschädigt: " + file, e);
		}
	}

	private void saveTrusted() {
		try {
			Path tmp = dir.resolve("trusted.json.tmp");
			Files.writeString(tmp, GSON.toJson(trusted), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
			Files.move(tmp, dir.resolve("trusted.json"), StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			throw new java.io.UncheckedIOException(e);
		}
	}

	static String b64(byte[] b) {
		return Base64.getEncoder().encodeToString(b);
	}

	static byte[] unb64(String s) {
		return Base64.getDecoder().decode(s);
	}

	/**
	 * Packt den geheimen Schlüssel und die bestätigten Schlüssel der Freunde für ein neues Gerät ein.
	 * Nur wer den passenden geheimen Schlüssel zu theirKey hat, bekommt den Inhalt wieder heraus.
	 */
	Handover handover(String theirKey) throws GeneralSecurityException {
		KeyPair fresh = Crypto.newKeyPair();
		String mineFresh = b64(Crypto.raw(fresh.getPublic()));
		byte[] shared = Crypto.agree(fresh.getPrivate(), unb64(theirKey));
		byte[] key = Crypto.hkdf(shared, Crypto.utf8("navirasocials pair v1|" + theirKey + "|" + mineFresh), 32);
		JsonObject o = new JsonObject();
		o.addProperty("secret", b64(secret.getEncoded()));
		o.addProperty("public", b64(mine));
		o.add("trusted", GSON.toJsonTree(trusted));
		return new Handover(mineFresh, b64(Crypto.seal(key, Crypto.utf8("pair"), Crypto.utf8(o.toString()))));
	}

	String publicKey() {
		return b64(mine);
	}

	// ---------------------------------------------------------------- Vertrauen

	/** Den ersten Schlüssel einer Person merken; spätere Änderungen müssen bestätigt werden. */
	void observe(String person, String key) {
		if (key.isEmpty() || trusted.containsKey(person)) return;
		trust(person, key);
	}

	void trust(String person, String key) {
		List<String> l = trusted.computeIfAbsent(person, k -> new ArrayList<>());
		l.remove(key);
		l.add(key);
		saveTrusted();
	}

	boolean isCurrent(String person, String key) {
		List<String> l = trusted.get(person);
		return l != null && !l.isEmpty() && !key.isEmpty() && l.get(l.size() - 1).equals(key);
	}

	/** Beide Seiten sehen dieselben 30 Ziffern, solange niemand dazwischen sitzt. */
	String safetyCode(String me, String person, String key) {
		String a = me + ":" + b64(mine);
		String b = person + ":" + key;
		try {
			byte[] h = MessageDigest.getInstance("SHA-512").digest(Crypto.utf8("navirasocials code|" + sorted(a, b)));
			StringBuilder out = new StringBuilder();
			for (int i = 0; i < 6; i++) {
				long v = 0;
				for (int k = 0; k < 5; k++) v = v << 8 | h[i * 5 + k] & 0xff;
				out.append(i == 0 ? "" : " ").append(String.format("%05d", v % 100000));
			}
			return out.toString();
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	private static String sorted(String a, String b) {
		return a.compareTo(b) < 0 ? a + "|" + b : b + "|" + a;
	}

	// ---------------------------------------------------------------- Nachrichten

	private byte[] chatKey(String other) throws GeneralSecurityException {
		byte[] k = chatKeys.get(other);
		if (k == null) {
			byte[] theirs = unb64(other);
			k = Crypto.hkdf(Crypto.agree(secret, theirs), Crypto.utf8("navirasocials chat v2|" + sorted(b64(mine), other)), 32);
			chatKeys.put(other, k);
		}
		return k;
	}

	/** Alles, was der Server offen sieht, wird mitgesichert: Er kann nichts umhängen oder vertauschen. */
	private static byte[] bind(String from, String to, String image, byte[] head) {
		return Crypto.concat(Crypto.utf8("msg|" + from + "|" + to + "|" + image + "|"), head);
	}

	String seal(String me, String to, String key, String text, String image, String imageKey) throws GeneralSecurityException {
		JsonObject o = new JsonObject();
		o.addProperty("i", UUID.randomUUID().toString());
		o.addProperty("t", text);
		o.addProperty("k", imageKey);
		byte[] plain = Crypto.utf8(o.toString());
		int full = (plain.length + PAD - 1) / PAD * PAD; // Länge verschleiern
		byte[] padded = Arrays.copyOf(plain, full);
		Arrays.fill(padded, plain.length, full, (byte) ' ');
		byte[] head = Crypto.concat(new byte[] {VERSION}, mine, unb64(key));
		return b64(Crypto.concat(head, Crypto.seal(chatKey(key), bind(me, to, image, head), padded)));
	}

	/** Liefert null, wenn die Nachricht nicht lesbar oder nicht echt ist. */
	Opened open(String me, String from, String to, String image, String box) {
		try {
			byte[] b = unb64(box);
			if (b.length < HEAD || b[0] != VERSION) return null;
			boolean own = from.equals(me);
			String sender = b64(Arrays.copyOfRange(b, 1, 1 + Crypto.KEY));
			String receiver = b64(Arrays.copyOfRange(b, 1 + Crypto.KEY, HEAD));
			String other = own ? receiver : sender;
			if (!(own ? sender : receiver).equals(publicKey())) return null; // für einen früheren eigenen Schlüssel
			if (!trusted.getOrDefault(own ? to : from, List.of()).contains(other)) return null;
			byte[] head = Arrays.copyOf(b, HEAD);
			byte[] plain = Crypto.open(chatKey(other), bind(from, to, image, head), Arrays.copyOfRange(b, HEAD, b.length));
			JsonObject o = GSON.fromJson(new String(plain, java.nio.charset.StandardCharsets.UTF_8), JsonObject.class);
			String text = o.get("t").getAsString().replaceAll("[\\p{Cntrl}§&&[^\n]]", "");
			return new Opened(o.get("i").getAsString(), text.length() > 1000 ? text.substring(0, 1000) : text, o.get("k").getAsString());
		} catch (GeneralSecurityException | RuntimeException e) {
			return null;
		}
	}

	// ---------------------------------------------------------------- Calls

	/** Pro Call neue Schlüssel, die nie gespeichert werden: Aufgezeichneter Datenverkehr bleibt für immer unlesbar. */
	CallCipher call(String callId, String caller, String callee, boolean iCall, String friendKey, KeyPair fresh, String theirFresh)
			throws GeneralSecurityException {
		String myFresh = b64(Crypto.raw(fresh.getPublic()));
		byte[] shared = Crypto.concat(Crypto.agree(fresh.getPrivate(), unb64(theirFresh)), Crypto.agree(secret, unb64(friendKey)));
		String info = String.join("|", "navirasocials call v2", callId, caller, callee,
			iCall ? publicKey() : friendKey, iCall ? friendKey : publicKey(), iCall ? myFresh : theirFresh, iCall ? theirFresh : myFresh);
		byte[] k = Crypto.hkdf(shared, Crypto.utf8(info), 64);
		byte[] a = Arrays.copyOf(k, 32);
		byte[] b = Arrays.copyOfRange(k, 32, 64);
		return iCall ? new CallCipher(a, b) : new CallCipher(b, a);
	}

	/** Verschlüsselt Sprachpakete. Jede Nummer gilt nur einmal, alte Pakete lassen sich also nicht wieder abspielen. */
	static final class CallCipher {
		private static final byte[] AAD = Crypto.utf8("voice");
		private final byte[] out;
		private final byte[] in;
		private long sent;
		private long received;

		CallCipher(byte[] out, byte[] in) {
			this.out = out;
			this.in = in;
		}

		synchronized byte[] seal(byte[] pcm) throws GeneralSecurityException {
			long n = ++sent;
			byte[] ct = Crypto.gcm(javax.crypto.Cipher.ENCRYPT_MODE, out, nonce(n), AAD, pcm, 0, pcm.length);
			return ByteBuffer.allocate(8 + ct.length).putLong(n).put(ct).array();
		}

		synchronized byte[] open(byte[] packet) {
			if (packet.length < 24) return null;
			long n = ByteBuffer.wrap(packet).getLong();
			if (n <= received) return null;
			try {
				byte[] pcm = Crypto.gcm(javax.crypto.Cipher.DECRYPT_MODE, in, nonce(n), AAD, packet, 8, packet.length - 8);
				received = n;
				return pcm;
			} catch (GeneralSecurityException e) {
				return null;
			}
		}

		private static byte[] nonce(long n) {
			return ByteBuffer.allocate(12).putInt(0).putLong(n).array();
		}
	}
}
