package eu.codeflash.navirasocials.core;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import eu.codeflash.naviracore.NaviraCore;
import eu.codeflash.naviracore.crypto.Crypto;
import eu.codeflash.naviracore.crypto.MessageKeys;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Verbindung zum NaviraSOCIALS-Server. Kennt Minecraft nicht.
 * Der gesamte Zustand wird nur auf dem übergebenen Main-Executor gelesen und geändert.
 */
public final class SocialClient {
	public enum State { OFF, CONNECTING, READY, LOGIN_FAILED, REPLACED, BAD_ADDRESS, INSECURE, WRONG_SERVER, OUTDATED, NO_KEY }

	/** Ereignisse, alle auf dem Main-Executor – außer {@link #onVoice}. */
	public interface Listener {
		default void onNotice(String code, String name) {}

		default void onError(String code, String arg) {}

		default void onMessage(Friend from, ChatMessage message) {}

		/** call == null: Call ist vorbei, reason enthält den Grund. */
		default void onCall(Call call, String reason) {}

		/** Kommt auf dem Netzwerk-Thread. */
		default void onVoice(byte[] packet) {}
	}

	/** Muss zum Server passen (app.js, PROTOCOL). */
	private static final int PROTOCOL = 3;
	private static final int MAX_QUEUED_VOICE = 15;

	private final Executor main;
	private final Identity identity;
	private final Listener listener;
	private final Executor httpThreads = Executors.newCachedThreadPool(r -> daemon(r, "NaviraSOCIALS-HTTP"));
	private volatile HttpClient http;
	private volatile String pin = "";
	private MessageKeys vault;
	private volatile MessageKeys.CallCipher cipher;
	private java.security.KeyPair callKeys;
	private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> daemon(r, "NaviraSOCIALS-Netz"));

	// Zustand (Main-Executor)
	/** Zählt jede Änderung, damit die Oberfläche weiß, wann sie neu zeichnen muss. */
	public long revision;
	public State state = State.OFF;
	public String myId = "";
	public String myName = "";
	public long maxImage = 3 << 20;
	public List<Friend> friends = List.of();
	public List<Friend> incoming = List.of();
	public List<Friend> outgoing = List.of();
	public List<Friend> blocked = List.of();
	public Call call;
	/** Ein anderes Gerät fragt nach der Kopplung, oder null. */
	public PairAsk pairAsk;
	public List<Device> devices = List.of();
	private final Map<String, Conversation> conversations = new HashMap<>();
	/** Spieler, nach denen schon gefragt wurde, und ob sie NaviraSOCIALS benutzen. */
	private final Map<String, Boolean> users = new HashMap<>();
	private long usersAsked;
	private long usersForgotten;
	private String activity = "menu";
	private String server = "";
	private long lastTyping;
	private int failures;

	// Verbindung
	private volatile URI base;
	private volatile Link link;
	private volatile String token = "";

	public SocialClient(Executor main, Identity identity, Listener listener) {
		this.main = main;
		this.identity = identity;
		this.listener = listener;
	}

	private static Thread daemon(Runnable r, String name) {
		Thread t = new Thread(r, name);
		t.setDaemon(true);
		return t;
	}

	/** Muss exakt so auch im Server stehen (app.js, loginHash). */
	static String loginHash(String nonce, String pin) {
		try {
			byte[] h = MessageDigest.getInstance("SHA-1").digest(("navirasocials|" + nonce + "|" + pin).getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(h);
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	/** Macht aus „example.de“ eine vollständige Adresse. Ohne Angabe wird verschlüsselt verbunden, außer bei localhost. */
	public static URI parseAddress(String input) {
		String s = input == null ? "" : input.trim();
		if (s.isEmpty()) return null;
		s = s.replaceFirst("(?i)^wss://", "https://").replaceFirst("(?i)^ws://", "http://");
		if (!s.matches("(?i)^https?://.*")) {
			boolean local = !s.contains("#") && s.matches("(?i)^(localhost|127\\.0\\.0\\.1|\\[::1])([:/].*)?$");
			s = (local ? "http://" : "https://") + s;
		}
		try {
			URI u = URI.create(s.replaceFirst("/+$", ""));
			if (u.getHost() == null) return null;
			String p = u.getFragment();
			return p != null && (!p.matches("[A-Za-z0-9_-]{43}") || u.getScheme().equalsIgnoreCase("http")) ? null : u;
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	// ---------------------------------------------------------------- Verbinden

	/** Verbindet neu; eine bestehende Verbindung wird ersetzt. */
	public void connect(String address) {
		closeLink();
		reset();
		failures = 0;
		URI u = parseAddress(address);
		if (u == null) {
			state = State.BAD_ADDRESS;
			return;
		}
		boolean local = isLocal(u);
		pin = u.getFragment() == null ? "" : u.getFragment();
		// Unverschlüsselt nie über das Netz. Eine reine IP-Adresse braucht den Fingerabdruck, sonst ist sie nicht prüfbar.
		boolean ip = u.getHost().matches("[0-9.]+|\\[.*]");
		if (!local && (u.getScheme().equalsIgnoreCase("http") || ip && pin.isEmpty())) {
			state = State.INSECURE;
			return;
		}
		if (vault == null) {
			try {
				vault = NaviraCore.messageKeys(identity.id());
			} catch (IOException e) {
				state = State.NO_KEY;
				return;
			}
		}
		base = URI.create(u.toString().replaceFirst("#.*$", ""));
		// HTTP/1.1 fest: der automatische HTTP/2-Versuch von Java kollidiert mit dem WebSocket-Upgrade des Servers.
		HttpClient.Builder b = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
			.connectTimeout(Duration.ofSeconds(10)).executor(httpThreads);
		if (!pin.isEmpty()) b.sslContext(PinnedTls.context(pin));
		http = b.build();
		open();
	}

	private static boolean isLocal(URI u) {
		return u.getHost().matches("(?i)localhost|127\\.0\\.0\\.1|\\[::1]");
	}

	public void shutdown() {
		closeLink();
		worker.shutdownNow();
	}

	private void closeLink() {
		Link old = link;
		link = null;
		if (old != null) old.close();
	}

	private void open() {
		revision++;
		state = State.CONNECTING;
		Link l = new Link();
		link = l;
		URI ws = URI.create(base.toString().replaceFirst("^http", "ws") + "/ws");
		http.newWebSocketBuilder().connectTimeout(Duration.ofSeconds(10)).buildAsync(ws, l)
			.whenComplete((s, e) -> {
				if (e != null) main.execute(() -> lost(l, isTls(e) ? -1 : 0));
			});
	}

	/** Regelmäßig aufrufen. Der Server meldet sich alle 25 s; bleibt das aus, ist die Verbindung unbemerkt abgerissen. */
	public void checkAlive() {
		Link l = link;
		if (l == null || state != State.READY || System.currentTimeMillis() - l.lastHeard < 70_000) return;
		l.close();
		lost(l, 0);
	}

	private static boolean isTls(Throwable e) {
		for (Throwable t = e; t != null; t = t.getCause()) if (t instanceof java.security.cert.CertificateException) return true;
		return false;
	}

	private void lost(Link l, int code) {
		if (link != l) return;
		revision++;
		link = null;
		reset();
		if (code == 4001) {
			state = State.REPLACED; // Nicht neu verbinden, sonst werfen sich zwei Spiele gegenseitig raus.
			return;
		}
		if (code == -1 || code == 4004) {
			state = code == -1 ? State.WRONG_SERVER : State.OUTDATED;
			return;
		}
		state = code == 4003 ? State.LOGIN_FAILED : State.CONNECTING;
		long wait = Math.min(60, 2L << Math.min(failures++, 5));
		if (code == 4003) wait = Math.max(wait, 30);
		worker.schedule(() -> main.execute(() -> {
			if (link == null && (state == State.CONNECTING || state == State.LOGIN_FAILED)) open();
		}), wait, TimeUnit.SECONDS);
	}

	private void reset() {
		users.clear();
		token = "";
		cipher = null;
		callKeys = null;
		conversations.clear();
		friends = List.of();
		incoming = List.of();
		outgoing = List.of();
		blocked = List.of();
		pairAsk = null;
		devices = List.of();
		if (call != null) {
			call = null;
			listener.onCall(null, "connection");
		}
	}

	// ---------------------------------------------------------------- Befehle

	private static JsonObject msg(String type, String... kv) {
		JsonObject o = new JsonObject();
		o.addProperty("t", type);
		for (int i = 0; i < kv.length; i += 2) o.addProperty(kv[i], kv[i + 1]);
		return o;
	}

	private void send(JsonObject o) {
		Link l = link;
		if (l != null && state == State.READY) l.text(o.toString());
	}

	public void addFriend(String name) { send(msg("friend.add", "name", name)); }

	public void accept(String id) { send(msg("friend.accept", "id", id)); }

	/** Freund entfernen, Anfrage ablehnen oder eigene Anfrage zurückziehen. */
	public void remove(String id) { send(msg("friend.remove", "id", id)); }

	private static final int MAX_LOOKUP = 200;
	private static final long LOOKUP_MILLIS = 3_000;
	private static final long FORGET_MILLIS = 5 * 60_000;

	/**
	 * Wer von diesen Spielern NaviraSOCIALS benutzt, soweit schon bekannt. Nach neuen fragt der Aufruf den Server, die Antwort
	 * steht beim nächsten Mal drin. Gedacht zum regelmäßigen Aufrufen, auch für andere Mods (Navira Client).
	 */
	public Set<UUID> users(Collection<UUID> players) {
		long now = System.currentTimeMillis();
		if (now - usersForgotten > FORGET_MILLIS) {
			usersForgotten = now;
			users.values().removeIf(uses -> !uses); // kann sich inzwischen geändert haben
		}
		Set<UUID> found = new HashSet<>();
		JsonArray ask = new JsonArray();
		for (UUID player : players) {
			String id = player.toString().replace("-", "");
			Boolean uses = users.get(id);
			if (uses == null) {
				if (ask.size() < MAX_LOOKUP) ask.add(id);
			} else if (uses) {
				found.add(player);
			}
		}
		if (!ask.isEmpty() && state == State.READY && now - usersAsked > LOOKUP_MILLIS) {
			usersAsked = now;
			for (JsonElement id : ask) users.put(id.getAsString(), false);
			JsonObject o = msg("users.known");
			o.add("ids", ask);
			send(o);
		}
		return found;
	}

	public void block(String id) { send(msg("user.block", "id", id)); }

	/** Den Code eingeben, den das andere Gerät anzeigt. */
	public void claimPairing(String code) { send(msg("pair.claim", "code", code)); }

	/** Bestätigt: Das andere Gerät bekommt denselben Schlüssel, verpackt nur für dieses eine Gerät. */
	public void acceptPairing(PairAsk ask) {
		pairAsk = null;
		try {
			MessageKeys.Handover h = vault.handover(ask.key());
			send(msg("pair.accept", "code", ask.code(), "box", h.box(), "eph", h.key()));
		} catch (GeneralSecurityException | RuntimeException e) {
			listener.onError("crypto", "");
		}
	}

	public void rejectPairing(PairAsk ask) {
		pairAsk = null;
		send(msg("pair.reject", "code", ask.code()));
	}

	public void loadDevices() { send(msg("devices")); }

	public void removeDevice(String id) { send(msg("device.remove", "id", id)); }

	public void unblock(String id) { send(msg("user.unblock", "id", id)); }

	/** Verschlüsselt und sendet. false: Der Schlüssel des Freundes ist nicht bestätigt, es wurde nichts gesendet. */
	public boolean sendMessage(String to, String text, ImageRef image) {
		Friend f = secureFriend(to);
		if (f == null) return false;
		String id = image == null ? "" : image.id();
		try {
			JsonObject o = msg("chat.send", "to", to, "box", vault.seal(myId, to, f.key, text, id, image == null ? "" : image.key()));
			if (image != null) o.addProperty("image", id);
			send(o);
		} catch (GeneralSecurityException e) {
			listener.onError("crypto", "");
			return false;
		}
		lastTyping = 0;
		return true;
	}

	/** Der Freund, falls sein Schlüssel bestätigt ist; sonst null und eine Fehlermeldung. */
	private Friend secureFriend(String id) {
		Friend f = friend(id);
		if (f == null || state != State.READY) return null;
		if (vault.isCurrent(id, f.key)) return f;
		listener.onError(f.key.isEmpty() ? "no_key" : "key_changed", f.name);
		return null;
	}

	/** Der Freund meldet sich mit einem anderen Schlüssel als bisher. */
	public boolean keyChanged(Friend f) {
		return !f.key.isEmpty() && !vault.isCurrent(f.id, f.key);
	}

	/** Neuen Schlüssel bestätigen; der Verlauf wird damit neu geöffnet. */
	public void trustKey(Friend f) {
		vault.trust(f.id, f.key);
		conversations.remove(f.id);
	}

	public String safetyCode(Friend f) {
		return f.key.isEmpty() ? "" : vault.safetyCode(myId, f.id, f.key);
	}

	public void typing(String to) {
		long now = System.currentTimeMillis();
		if (now - lastTyping < 3000) return;
		lastTyping = now;
		send(msg("typing", "to", to));
	}

	public void markRead(Friend f) {
		if (f.unread == 0) return;
		f.unread = 0;
		send(msg("chat.read", "with", f.id));
	}

	public Conversation conversation(String id) {
		return conversations.computeIfAbsent(id, k -> new Conversation());
	}

	/** Lädt den Verlauf bzw. die nächstältere Seite. */
	public void loadHistory(String id) {
		Conversation c = conversation(id);
		if (state != State.READY || c.loading || (c.loaded && !c.more)) return;
		c.loading = true;
		JsonObject o = msg("chat.history", "with", id);
		if (c.loaded && c.oldest != Long.MAX_VALUE) o.addProperty("before", c.oldest);
		send(o);
	}

	public void setStatus(String activity, String server) {
		if (activity.equals(this.activity) && server.equals(this.server)) return;
		this.activity = activity;
		this.server = server;
		sendStatus();
	}

	private void sendStatus() { send(msg("status", "activity", activity, "server", server)); }

	public void startCall(String to) {
		if (call != null || secureFriend(to) == null) return;
		callKeys = Crypto.newKeyPair();
		send(msg("call.start", "to", to, "k", Crypto.b64(Crypto.raw(callKeys.getPublic()))));
	}

	public void acceptCall() {
		if (call == null || call.state != Call.State.INCOMING) return;
		Friend f = secureFriend(call.peer);
		if (f == null) return;
		call.fresh = Crypto.newKeyPair();
		try {
			cipher = vault.call(call.id, f.id, myId, false, f.key, call.fresh, call.theirFresh);
			send(msg("call.accept", "call", call.id, "k", Crypto.b64(Crypto.raw(call.fresh.getPublic()))));
		} catch (GeneralSecurityException | RuntimeException e) {
			listener.onError("crypto", "");
			endCall();
		}
	}

	public void endCall() {
		if (call != null) send(msg("call.end", "call", call.id));
	}

	/** Von jedem Thread aus erlaubt. */
	public void sendVoice(byte[] packet) {
		Link l = link;
		MessageKeys.CallCipher c = cipher;
		if (l == null || c == null) return;
		try {
			l.voice(c.seal(packet));
		} catch (GeneralSecurityException e) {
			// Paket auslassen, niemals unverschlüsselt senden
		}
	}

	public Friend friend(String id) {
		for (Friend f : friends) if (f.id.equals(id)) return f;
		return null;
	}

	public int unreadTotal() {
		int n = 0;
		for (Friend f : friends) n += f.unread;
		return n;
	}

	// ---------------------------------------------------------------- Bilder

	private HttpRequest.Builder request(String path) {
		return HttpRequest.newBuilder(URI.create(base + path)).timeout(Duration.ofSeconds(40)).header("Authorization", "Bearer " + token);
	}

	private static final byte[] IMAGE_AAD = Crypto.utf8("navirasocials image v2");

	/** Verschlüsselt ein Bild mit einem eigenen Schlüssel und lädt es hoch. Scheitert mit dem Fehlercode als Meldung. */
	public CompletableFuture<ImageRef> uploadImage(byte[] plain) {
		if (state != State.READY) return CompletableFuture.failedFuture(new IOException("connection"));
		byte[] key = Crypto.random(32);
		byte[] data;
		try {
			data = Crypto.seal(key, IMAGE_AAD, plain);
		} catch (GeneralSecurityException e) {
			return CompletableFuture.failedFuture(e);
		}
		return http.sendAsync(request("/images").POST(HttpRequest.BodyPublishers.ofByteArray(data)).build(), HttpResponse.BodyHandlers.ofString())
			.thenApply(r -> {
				if (r.statusCode() == 201) return new ImageRef(str(JsonParser.parseString(r.body()).getAsJsonObject(), "id"), Crypto.b64(key));
				// 413 kann auch von einem Proxy davor kommen, dann ist die Antwort kein JSON.
				throw new IllegalStateException(r.statusCode() == 413 ? "too_large" : r.statusCode() == 429 ? "slow_down" : r.statusCode() == 507 ? "quota" : "image_failed");
			});
	}

	public CompletableFuture<byte[]> downloadImage(String id, String key) {
		if (state != State.READY || !id.matches("[0-9a-f]{32}")) return CompletableFuture.failedFuture(new IOException("not available"));
		return http.sendAsync(request("/images/" + id).GET().build(), HttpResponse.BodyHandlers.ofByteArray())
			.thenApply(r -> {
				if (r.statusCode() != 200) throw new IllegalStateException("HTTP " + r.statusCode());
				try {
					return Crypto.open(Crypto.unb64(key), IMAGE_AAD, r.body());
				} catch (GeneralSecurityException e) {
					throw new IllegalStateException(e);
				}
			});
	}

	// ---------------------------------------------------------------- Empfangen

	private static String str(JsonObject o, String k) {
		JsonElement e = o.get(k);
		return e == null || e.isJsonNull() ? "" : e.getAsString();
	}

	private static long num(JsonObject o, String k) {
		JsonElement e = o.get(k);
		return e == null || e.isJsonNull() ? 0 : e.getAsLong();
	}

	private static boolean bool(JsonObject o, String k) {
		JsonElement e = o.get(k);
		return e != null && !e.isJsonNull() && e.getAsBoolean();
	}

	private List<Friend> people(JsonObject o, String key) {
		List<Friend> out = new ArrayList<>();
		JsonArray arr = o.getAsJsonArray(key);
		if (arr == null) return out;
		for (JsonElement e : arr) {
			JsonObject j = e.getAsJsonObject();
			Friend f = new Friend(str(j, "id"), str(j, "name"));
			presence(f, j);
			f.unread = (int) num(j, "unread");
			f.key = str(j, "key");
			out.add(f);
		}
		return out;
	}

	private static void presence(Friend f, JsonObject j) {
		f.online = bool(j, "online");
		f.activity = str(j, "activity");
		f.server = str(j, "server");
		f.lastSeen = num(j, "lastSeen");
	}

	private static final Comparator<Friend> ORDER =
		Comparator.comparing((Friend f) -> !f.online).thenComparing(f -> f.name, String.CASE_INSENSITIVE_ORDER);

	private void lists(JsonObject o) {
		List<Friend> list = people(o, "friends");
		list.sort(ORDER);
		friends = list;
		for (Friend f : friends) vault.observe(f.id, f.key);
		incoming = people(o, "incoming");
		outgoing = people(o, "outgoing");
		blocked = people(o, "blocked");
	}

	/** Entschlüsselt eine Nachricht; null, wenn sie schon da war. */
	private ChatMessage message(JsonObject o, Conversation c) {
		long id = num(o, "id");
		String from = str(o, "from");
		String to = str(o, "to");
		String image = str(o, "image");
		MessageKeys.Opened m = vault.open(myId, from, to, image, str(o, "box"));
		if (m == null) return new ChatMessage(id, from, to, "", "", "", num(o, "at"), true);
		if (!c.seen.add(m.uid())) return null;
		return new ChatMessage(id, from, to, m.text(), image, m.imageKey(), num(o, "at"), false);
	}

	private void handle(Link l, JsonObject o) {
		if (link != l) return;
		revision++;
		switch (str(o, "t")) {
			case "hello" -> {
				if (num(o, "v") == PROTOCOL) login(l, str(o, "nonce"), bool(o, "offline"));
				else {
					l.close();
					lost(l, 4004);
				}
			}
			case "ready" -> {
				JsonObject me = o.getAsJsonObject("me");
				myId = str(me, "id");
				myName = str(me, "name");
				token = str(o, "token");
				maxImage = num(o, "maxImage") - 64; // Platz für die Verschlüsselung
				failures = 0;
				state = State.READY;
				lists(o);
				sendStatus();
			}
			case "lists" -> lists(o);
			case "users.known" -> {
				for (JsonElement id : o.getAsJsonArray("ids")) users.put(id.getAsString(), true);
			}
			case "presence" -> {
				Friend f = friend(str(o, "id"));
				if (f != null) {
					presence(f, o);
					friends.sort(ORDER);
				}
			}
			case "typing" -> {
				Friend f = friend(str(o, "from"));
				if (f != null) f.typingUntil = System.currentTimeMillis() + 4000;
			}
			case "chat.history" -> {
				Conversation c = conversation(str(o, "with"));
				List<ChatMessage> page = new ArrayList<>();
				long oldest = c.oldest;
				for (JsonElement e : o.getAsJsonArray("messages")) {
					JsonObject j = e.getAsJsonObject();
					if (num(j, "id") >= oldest) continue;
					c.oldest = Math.min(c.oldest, num(j, "id"));
					ChatMessage m = message(j, c);
					if (m != null) page.add(m);
				}
				c.messages.addAll(0, page);
				c.more = bool(o, "more");
				c.loaded = true;
				c.loading = false;
			}
			case "chat.msg" -> {
				boolean mine = str(o, "from").equals(myId);
				Conversation c = conversation(str(o, mine ? "to" : "from"));
				// Solange der Verlauf nicht geladen ist, kommt sie mit ihm; dann hier nur für den Hinweis öffnen.
				ChatMessage m = message(o, c.loaded ? c : new Conversation());
				if (m == null) return;
				if (c.loaded) {
					c.messages.add(m);
					c.oldest = Math.min(c.oldest, m.id());
				}
				Friend f = friend(mine ? m.to() : m.from());
				if (f != null && !mine) {
					f.unread++;
					f.typingUntil = 0;
					listener.onMessage(f, m);
				}
			}
			case "pair.ask" -> pairAsk = new PairAsk(str(o, "code"), str(o, "check"), str(o, "name"), str(o, "pub"));
			case "pair.done" -> {
				pairAsk = null;
				listener.onNotice("paired", str(o, "name"));
			}
			case "devices" -> {
				List<Device> list = new ArrayList<>();
				for (JsonElement e : o.getAsJsonArray("devices")) {
					JsonObject j = e.getAsJsonObject();
					list.add(new Device(str(j, "id"), str(j, "name"), bool(j, "here")));
				}
				devices = list;
			}
			case "notice" -> listener.onNotice(str(o, "code"), str(o, "name"));
			case "error" -> listener.onError(str(o, "code"), str(o, "arg"));
			case "call.ringing" -> {
				Call c = new Call(str(o, "call"), str(o, "with"), Call.State.RINGING);
				c.fresh = callKeys;
				newCall(c);
			}
			case "call.incoming" -> {
				Call c = new Call(str(o, "call"), str(o, "from"), Call.State.INCOMING);
				c.theirFresh = str(o, "k");
				newCall(c);
			}
			case "call.connected" -> {
				if (call != null && call.id.equals(str(o, "call"))) {
					if (call.state == Call.State.RINGING) {
						Friend f = secureFriend(call.peer);
						try {
							if (f == null || call.fresh == null) throw new GeneralSecurityException();
							cipher = vault.call(call.id, myId, f.id, true, f.key, call.fresh, str(o, "k"));
						} catch (GeneralSecurityException | RuntimeException e) {
							listener.onError("crypto", "");
							endCall();
							return;
						}
					}
					if (cipher == null) {
						endCall();
						return;
					}
					call.state = Call.State.LIVE;
					call.since = System.currentTimeMillis();
					listener.onCall(call, "");
				}
			}
			case "call.ended" -> {
				if (call != null && call.id.equals(str(o, "call"))) {
					call = null;
					cipher = null;
					callKeys = null;
					listener.onCall(null, str(o, "reason"));
				}
			}
			default -> { }
		}
	}

	private void newCall(Call c) {
		call = c;
		listener.onCall(c, "");
	}

	private void login(Link l, String nonce, boolean offline) {
		// Ein Server, der Namen ungeprüft glaubt, ist nur zum Testen auf dem eigenen PC erlaubt.
		if (offline && !isLocal(base)) {
			l.close();
			lost(l, 4003);
			return;
		}
		String key = vault.publicKey();
		worker.execute(() -> {
			try {
				if (!offline) identity.joinMojang(loginHash(nonce, pin));
			} catch (Exception e) {
				l.close();
				main.execute(() -> lost(l, 4003));
				return;
			}
			JsonObject o = msg("auth", "name", identity.name(), "key", key);
			o.addProperty("v", PROTOCOL);
			l.text(o.toString());
		});
	}

	/** Eine WebSocket-Verbindung; reiht Sendungen auf, weil immer nur eine gleichzeitig laufen darf. */
	private final class Link implements WebSocket.Listener {
		private volatile WebSocket ws;
		private volatile long lastHeard = System.currentTimeMillis();
		private final StringBuilder text = new StringBuilder();
		private final ByteArrayOutputStream bin = new ByteArrayOutputStream();
		private final AtomicInteger voiceQueued = new AtomicInteger();
		private CompletableFuture<?> chain = CompletableFuture.completedFuture(null);

		@Override
		public void onOpen(WebSocket w) {
			ws = w;
			if (link != this) w.abort();
			else w.request(1);
		}

		private synchronized CompletableFuture<?> enqueue(java.util.function.Function<WebSocket, CompletableFuture<WebSocket>> op) {
			WebSocket w = ws;
			if (w == null) return chain;
			chain = chain.handle((r, e) -> null).thenCompose(x -> op.apply(w));
			return chain;
		}

		void text(String s) { enqueue(w -> w.sendText(s, true)); }

		void voice(byte[] p) {
			if (voiceQueued.get() >= MAX_QUEUED_VOICE) return; // Leitung zu langsam: lieber Aussetzer als Verzögerung
			voiceQueued.incrementAndGet();
			enqueue(w -> w.sendBinary(ByteBuffer.wrap(p), true)).whenComplete((r, e) -> voiceQueued.decrementAndGet());
		}

		void close() {
			WebSocket w = ws;
			if (w != null) w.abort();
		}

		@Override
		public CompletionStage<?> onPing(WebSocket w, ByteBuffer message) {
			lastHeard = System.currentTimeMillis(); // Pong schickt Java selbst
			w.request(1);
			return null;
		}

		@Override
		public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
			text.append(data);
			if (last) {
				String s = text.toString();
				text.setLength(0);
				try {
					JsonObject o = JsonParser.parseString(s).getAsJsonObject();
					main.execute(() -> {
						try {
							handle(this, o);
						} catch (RuntimeException e) {
							// Eine fehlerhafte Nachricht darf nie das Spiel abstürzen lassen.
							System.err.println("[NaviraSOCIALS] Nachricht vom Server übersprungen: " + e);
						}
					});
				} catch (RuntimeException ignored) {
					// Unlesbare Nachricht: überspringen
				}
			}
			w.request(1);
			return null;
		}

		@Override
		public CompletionStage<?> onBinary(WebSocket w, ByteBuffer data, boolean last) {
			byte[] b = new byte[data.remaining()];
			data.get(b);
			bin.writeBytes(b);
			if (last) {
				byte[] packet = bin.toByteArray();
				bin.reset();
				MessageKeys.CallCipher c = cipher;
				byte[] pcm = link == this && c != null ? c.open(packet) : null;
				if (pcm != null) listener.onVoice(pcm);
			}
			w.request(1);
			return null;
		}

		@Override
		public CompletionStage<?> onClose(WebSocket w, int code, String reason) {
			main.execute(() -> lost(this, code));
			return null;
		}

		@Override
		public void onError(WebSocket w, Throwable error) {
			main.execute(() -> lost(this, 0));
		}
	}
}
