import http from 'node:http';
import https from 'node:https';
import { createHash, randomBytes, randomUUID } from 'node:crypto';
import { createReadStream } from 'node:fs';
import { unlink, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { WebSocketServer } from 'ws';
import { openDb } from './db.js';

const PROTOCOL = 3;
const VERSIONS = [2, 3]; // 2: Mod vor der Kopplung
const MAX_SESSIONS = 8; // Geräte gleichzeitig je Person
const MAX_PAIRINGS = 200;
const MAX_PAIRINGS_PER_IP = 5;
const PAIR_MS = 3 * 60_000;
/** Ohne I, O, 0 und 1, damit sich niemand vertippt. */
const CODE_LETTERS = 'ABCDEFGHJKLMNPQRSTUVWXYZ23456789';
const MAX_BOX = 9000; // Base64-Zeichen einer verschlüsselten Nachricht
const MAX_PER_IP = 20;
const MAX_NEW_PER_MINUTE = 30;
const MAX_CONNECTIONS = 2000;
const MAX_BACKLOG = 4 << 20; // so viel darf bei einem Gerät liegen bleiben, das nicht mehr liest
const MAX_LOOKUP = 200; // Spieler je Nachfrage
const HISTORY_PAGE = 40;
const RING_MS = 35_000;
const DAY = 86_400_000;

/** Muss exakt so auch im Client stehen (SocialClient.loginHash). */
// Der Fingerabdruck bindet die Anmeldung an genau diesen Server: Ein fremder Server kann sie nicht weiterreichen.
export const loginHash = (nonce, pin) => createHash('sha1').update(`navirasocials|${nonce}|${pin}`).digest('hex');

async function mojangLogin(name, serverId) {
  const url = `https://sessionserver.mojang.com/session/minecraft/hasJoined?username=${encodeURIComponent(name)}&serverId=${serverId}`;
  const res = await fetch(url, { signal: AbortSignal.timeout(8000) });
  if (res.status !== 200) return null;
  const p = await res.json();
  return p?.id && p?.name ? { id: p.id, name: p.name } : null;
}

const offlineLogin = async (name) => {
  const h = createHash('md5').update(`OfflinePlayer:${name}`).digest();
  h[6] = (h[6] & 0x0f) | 0x30;
  h[8] = (h[8] & 0x3f) | 0x80;
  return { id: h.toString('hex'), name };
};

/** Einfacher Token-Bucket pro Verbindung. */
class Bucket {
  constructor(size, perSec) { this.size = size; this.perSec = perSec; this.n = size; this.t = Date.now(); }
  take() {
    const now = Date.now();
    this.n = Math.min(this.size, this.n + ((now - this.t) / 1000) * this.perSec);
    this.t = now;
    if (this.n < 1) return false;
    this.n--;
    return true;
  }
}

/** Hinter einer IPv6-Leitung stecken unzählige Adressen. Gezählt wird deshalb das Netz, nicht die einzelne Adresse. */
export function netOf(ip) {
  const v4 = /^(?:::ffff:)?(\d+\.\d+\.\d+\.\d+)$/i.exec(ip);
  if (v4) return v4[1];
  if (!ip.includes(':')) return ip;
  const [head, tail] = ip.toLowerCase().split('%')[0].split('::');
  const a = head ? head.split(':') : [];
  const b = tail ? tail.split(':') : [];
  const full = tail === undefined ? a : [...a, ...Array(Math.max(0, 8 - a.length - b.length)).fill('0'), ...b];
  return full.slice(0, 4).map((x) => x.replace(/^0+(?=.)/, '')).join(':');
}

/** Adressen aus dem eigenen Rechner oder dem Netz von Docker. Von dort kommt der Proxy, nie ein Besucher aus dem Internet. */
const PRIVATE = /^(127\.|10\.|192\.168\.|172\.(1[6-9]|2\d|3[01])\.|0:0:0:0$|f[cd])/;
export const isPrivate = (ip) => PRIVATE.test(netOf(ip));

/** Ein Wert aus dem Netz als Text. Alles andere als Text oder Zahl zählt als leer: Objekte könnten die Umwandlung abstürzen lassen. */
const str = (v) => (typeof v === 'string' ? v : typeof v === 'number' ? `${v}` : '');

const isKey = (s) => typeof s === 'string' && /^[A-Za-z0-9+/]{43}=$/.test(s); // 32 Byte
const isBox = (s) => typeof s === 'string' && s.length <= MAX_BOX && /^[A-Za-z0-9+/]+={0,2}$/.test(s);
const pair = (x, y) => (x < y ? [x, y] : [y, x]);

class Fail extends Error {
  constructor(code, arg) { super(code); this.code = code; this.arg = arg; }
}

export function createApp({
  dataDir, offline = false, imageDays = 30, maxImageBytes = 3 << 20,
  quotaBytes = 300 << 20, tls = null, pin = '', trustProxy = false, innerPort = 0, webOrigins = [],
  login = offline ? offlineLogin : mojangLogin, ringMs = RING_MS,
}) {
  const db = openDb(dataDir);
  const online = new Map(); // userId -> Set<session>, ein Eintrag je Gerät
  const pairings = new Map(); // Kopplungscode -> {pub, name, ws, timer, claimedBy}
  const tokens = new Map(); // token -> session
  const calls = new Map(); // callId -> {id, a, b, live, timer}
  const imgPath = (id) => join(dataDir, 'images', id);

  // ---------- Hilfen ----------
  const NO_SESSION = new Set();
  const sessionsOf = (id) => online.get(id) ?? NO_SESSION;
  /** An ein bestimmtes Gerät. */
  const sendTo = (s, msg) => {
    if (s.ws.readyState !== 1) return;
    if (s.ws.bufferedAmount > MAX_BACKLOG) return s.ws.terminate();
    s.ws.send(JSON.stringify(msg));
  };
  /** An alle Geräte einer Person. */
  const send = (id, msg) => { for (const s of sessionsOf(id)) sendTo(s, msg); };
  const friendship = (x, y) => db.get('SELECT * FROM friends WHERE a=? AND b=?', ...pair(x, y));
  const areFriends = (x, y) => friendship(x, y)?.state === 'friends';
  const blocked = (x, y) =>
    !!db.get('SELECT 1 FROM blocks WHERE (who=? AND target=?) OR (who=? AND target=?)', x, y, y, x);
  const friendIds = (id) =>
    db.all("SELECT CASE WHEN a=? THEN b ELSE a END AS id FROM friends WHERE (a=? OR b=?) AND state='friends'", id, id, id)
      .map((r) => r.id);
  const needFriend = (me, other) => { if (!areFriends(me, other)) throw new Fail('not_friends'); };

  /** Wer spielt, zeigt das; ein offener Browser ist die schwächste Auskunft. */
  const rank = (s) => ({ multiplayer: 3, singleplayer: 2, menu: 1 })[s.activity] ?? 0;
  const presence = (id) => {
    let best = null;
    for (const s of sessionsOf(id)) if (!best || rank(s) > rank(best)) best = s;
    return best ? { online: true, activity: best.activity, server: best.server } : { online: false, activity: 'none', server: '' };
  };

  function lists(me) {
    const rows = db.all(
      `SELECT f.state, f.by, u.id, u.name, u.last_seen, u.key FROM friends f
       JOIN users u ON u.id = CASE WHEN f.a=? THEN f.b ELSE f.a END
       WHERE f.a=? OR f.b=? ORDER BY u.name`, me, me, me);
    const unread = new Map(
      db.all('SELECT sender, COUNT(*) AS n FROM messages WHERE (a=? OR b=?) AND sender<>? AND read=0 GROUP BY sender', me, me, me)
        .map((r) => [r.sender, r.n]));
    const out = { friends: [], incoming: [], outgoing: [], blocked: [] };
    for (const r of rows) {
      if (r.state === 'friends') {
        out.friends.push({ id: r.id, name: r.name, lastSeen: r.last_seen, key: r.key, unread: unread.get(r.id) ?? 0, ...presence(r.id) });
      } else (r.by === me ? out.outgoing : out.incoming).push({ id: r.id, name: r.name });
    }
    out.blocked = db.all('SELECT u.id, u.name FROM blocks b JOIN users u ON u.id=b.target WHERE b.who=? ORDER BY u.name', me)
      .map((r) => ({ id: r.id, name: r.name }));
    return out;
  }
  const pushLists = (...ids) => { for (const id of new Set(ids)) if (online.has(id)) send(id, { t: 'lists', ...lists(id) }); };
  const pushPresence = (id) => {
    const p = { t: 'presence', id, lastSeen: Date.now(), ...presence(id) };
    for (const f of friendIds(id)) send(f, p);
  };

  // ---------- Grenzen je Person ----------
  /** Gelten über alle Geräte hinweg und überleben ein Neuverbinden. */
  const limits = new Map(); // userId -> {used, ...Buckets}
  function limitsOf(id) {
    let l = limits.get(id);
    if (!l) {
      l = { uploads: new Bucket(8, 0.2), adds: new Bucket(10, 0.05), pairs: new Bucket(6, 0.1), lookups: new Bucket(10, 0.5),
        skins: new Bucket(120, 1), chat: new Bucket(30, 3), chatDay: new Bucket(5000, 5000 / 86_400) };
      limits.set(id, l);
    }
    l.used = Date.now();
    return l;
  }

  // ---------- Kopplung ----------
  /** Der Token steht nur als Hash in der Datenbank: Wer sie stiehlt, kommt in kein Konto. */
  const tokenHash = (token) => createHash('sha256').update(token).digest('hex');
  const newCode = () => {
    let code;
    do { code = [...randomBytes(6)].map((b) => CODE_LETTERS[b % 32]).join(''); } while (pairings.has(code));
    return code;
  };
  /** Prüfzahl aus dem Schlüssel des Browsers. Mod und Browser zeigen dieselbe, der Mensch vergleicht. */
  const checkNumber = (pub) =>
    String(createHash('sha256').update('navirasocials-pair').update(Buffer.from(pub, 'base64')).digest().readUInt32BE(0) % 1e6)
      .padStart(6, '0');
  const dropPairing = (p) => { clearTimeout(p.timer); pairings.delete(p.code); };
  const deviceList = (s) => ({
    t: 'devices',
    devices: db.all('SELECT token, name, created, last_seen FROM devices WHERE user=? ORDER BY created', s.id)
      .map((d) => ({ id: d.token, name: d.name, created: d.created, lastSeen: d.last_seen, here: s.device === d.token })),
  });

  const msgOut = (m) => ({ id: m.id, from: m.sender, to: m.sender === m.a ? m.b : m.a, box: m.text, image: m.image ?? '', at: m.created });

  // ---------- Calls ----------
  const callOf = (id) => { for (const c of calls.values()) if (c.a === id || c.b === id) return c; return null; };
  function endCall(c, reason) {
    clearTimeout(c.timer);
    calls.delete(c.id);
    for (const s of [c.from, c.to]) if (s) s.voicePeer = null;
    // An alle Geräte, damit auch die klingelnden aufhören.
    for (const id of [c.a, c.b]) send(id, { t: 'call.ended', call: c.id, reason });
  }
  const myCall = (me, callId) => {
    const c = calls.get(String(callId));
    return c && (c.a === me || c.b === me) ? c : null;
  };

  function removeFriend(x, y) {
    db.run('DELETE FROM friends WHERE a=? AND b=?', ...pair(x, y));
    const c = callOf(x);
    if (c && (c.a === y || c.b === y)) endCall(c, 'ended');
  }

  // ---------- Befehle ----------
  const handlers = {
    'friend.add'(s, m) {
      if (!s.limits.adds.take()) throw new Fail('slow_down');
      const name = str(m.name).trim();
      if (!/^\w{1,16}$/.test(name)) throw new Fail('bad_name');
      const u = db.get('SELECT * FROM users WHERE name=? ORDER BY last_seen DESC', name);
      if (!u) throw new Fail('unknown_user', name);
      if (u.id === s.id) throw new Fail('self');
      if (blocked(s.id, u.id)) throw new Fail('blocked');
      const f = friendship(s.id, u.id);
      if (f?.state === 'friends') throw new Fail('already_friends', u.name);
      if (f && f.by === s.id) throw new Fail('already_sent', u.name);
      if (f) {
        db.run("UPDATE friends SET state='friends' WHERE a=? AND b=?", f.a, f.b);
        send(u.id, { t: 'notice', code: 'accepted', name: s.name });
      } else {
        db.run("INSERT INTO friends VALUES(?,?,'pending',?)", ...pair(s.id, u.id), s.id);
        send(u.id, { t: 'notice', code: 'request', name: s.name });
        send(s.id, { t: 'notice', code: 'sent', name: u.name });
      }
      pushLists(s.id, u.id);
    },
    'friend.accept'(s, m) {
      const f = friendship(s.id, str(m.id));
      if (!f || f.state !== 'pending' || f.by === s.id) return;
      db.run("UPDATE friends SET state='friends' WHERE a=? AND b=?", f.a, f.b);
      send(f.by, { t: 'notice', code: 'accepted', name: s.name });
      pushLists(f.a, f.b);
    },
    // Ablehnen, Zurückziehen und Entfernen sind dasselbe.
    'friend.remove'(s, m) {
      removeFriend(s.id, str(m.id));
      pushLists(s.id, str(m.id));
    },
    /** Wer von diesen Spielern benutzt NaviraSOCIALS? Die Mod fragt nur nach Spielern, die gerade auf demselben Server sind. */
    'users.known'(s, m) {
      if (!s.limits.lookups.take() || !Array.isArray(m.ids)) return;
      const ids = [...new Set(m.ids)].filter((id) => typeof id === 'string' && /^[0-9a-f]{32}$/.test(id)).slice(0, MAX_LOOKUP);
      // Wer jemanden blockiert, taucht bei ihm auch hier nicht auf.
      const known = ids.filter((id) => id !== s.id && db.get('SELECT 1 FROM users WHERE id=?', id) && !blocked(s.id, id));
      sendTo(s, { t: 'users.known', ids: known });
    },
    'user.block'(s, m) {
      const id = str(m.id);
      if (id === s.id || !db.get('SELECT 1 FROM users WHERE id=?', id)) return;
      removeFriend(s.id, id);
      db.run('INSERT OR IGNORE INTO blocks VALUES(?,?)', s.id, id);
      pushLists(s.id, id);
    },
    'user.unblock'(s, m) {
      db.run('DELETE FROM blocks WHERE who=? AND target=?', s.id, str(m.id));
      pushLists(s.id);
    },
    'chat.history'(s, m) {
      const other = str(m.with);
      needFriend(s.id, other);
      const before = Number.isSafeInteger(m.before) && m.before > 0 ? m.before : Number.MAX_SAFE_INTEGER;
      const rows = db.all('SELECT * FROM messages WHERE a=? AND b=? AND id<? ORDER BY id DESC LIMIT ?',
        ...pair(s.id, other), before, HISTORY_PAGE);
      send(s.id, { t: 'chat.history', with: other, more: rows.length === HISTORY_PAGE, messages: rows.reverse().map(msgOut) });
    },
    'chat.send'(s, m) {
      const to = str(m.to);
      needFriend(s.id, to);
      if (!s.limits.chat.take() || !s.limits.chatDay.take()) throw new Fail('slow_down');
      // Der Inhalt ist Ende-zu-Ende verschlüsselt, der Server reicht ihn nur weiter.
      if (!isBox(m.box)) throw new Fail('outdated');
      const text = m.box;
      const image = m.image ? str(m.image) : null;
      if (image && !db.get('SELECT 1 FROM images WHERE id=? AND owner=?', image, s.id)) throw new Fail('image_failed');
      const [a, b] = pair(s.id, to);
      const created = Date.now();
      const { lastInsertRowid } = db.run(
        'INSERT INTO messages(a,b,sender,text,image,created) VALUES(?,?,?,?,?,?)', a, b, s.id, text, image, created);
      const out = { t: 'chat.msg', ...msgOut({ id: Number(lastInsertRowid), a, b, sender: s.id, text, image, created }) };
      send(s.id, out);
      send(to, out);
    },
    'chat.read'(s, m) {
      const other = str(m.with);
      db.run('UPDATE messages SET read=1 WHERE a=? AND b=? AND sender=? AND read=0', ...pair(s.id, other), other);
    },
    typing(s, m) {
      if (areFriends(s.id, str(m.to))) send(str(m.to), { t: 'typing', from: s.id });
    },
    status(s, m) {
      const activity = ['menu', 'singleplayer', 'multiplayer', 'web'].includes(m.activity) ? m.activity : 'menu';
      const server = activity === 'multiplayer' && /^[\w.\-:[\]]{1,120}$/.test(str(m.server)) ? str(m.server) : '';
      if (activity === s.activity && server === s.server) return;
      s.activity = activity;
      s.server = server;
      pushPresence(s.id);
    },
    'call.start'(s, m) {
      const to = str(m.to);
      needFriend(s.id, to);
      if (!isKey(m.k)) throw new Fail('outdated');
      if (callOf(s.id)) throw new Fail('in_call');
      if (!online.has(to)) throw new Fail('offline');
      if (callOf(to)) throw new Fail('busy');
      const c = { id: randomUUID(), a: s.id, b: to, from: s, to: null, live: false };
      c.timer = setTimeout(() => endCall(c, 'no_answer'), ringMs);
      calls.set(c.id, c);
      sendTo(s, { t: 'call.ringing', call: c.id, with: to }); // nur das Gerät, das anruft
      // Alle Geräte der Gegenseite klingeln, angenommen wird auf einem.
      send(to, { t: 'call.incoming', call: c.id, from: s.id, k: m.k });
    },
    'call.accept'(s, m) {
      const c = myCall(s.id, m.call);
      if (!c || c.live || c.b !== s.id || !isKey(m.k)) return;
      clearTimeout(c.timer);
      c.live = true;
      c.to = s;
      c.from.voicePeer = s;
      s.voicePeer = c.from;
      // Die übrigen Geräte hören auf zu klingeln.
      for (const other of sessionsOf(s.id)) if (other !== s) sendTo(other, { t: 'call.ended', call: c.id, reason: 'ended' });
      for (const t of [c.from, s]) sendTo(t, { t: 'call.connected', call: c.id, k: m.k });
    },
    /** Die Mod gibt den Code ein, den der Browser zeigt. */
    'pair.claim'(s, m) {
      if (!s.limits.pairs.take()) throw new Fail('slow_down');
      const code = str(m.code).toUpperCase().replace(/[^A-Z0-9]/g, '');
      const p = pairings.get(code);
      if (!p || p.ws.readyState !== 1 || (p.claimedBy && p.claimedBy !== s.id)) throw new Fail('pair_unknown');
      p.claimedBy = s.id;
      sendTo(s, { t: 'pair.ask', code, check: checkNumber(p.pub), name: p.name, pub: p.pub });
    },
    /** Bestätigt: Die Mod reicht den eigenen Schlüssel verschlüsselt an den Browser weiter. */
    'pair.accept'(s, m) {
      const p = pairings.get(str(m.code).toUpperCase());
      if (!p || p.claimedBy !== s.id || p.ws.readyState !== 1) throw new Fail('pair_unknown');
      if (!isBox(m.box) || !isKey(m.eph)) throw new Fail('outdated');
      dropPairing(p);
      const token = randomBytes(32).toString('base64url');
      db.run('INSERT INTO devices VALUES(?,?,?,?,?)', tokenHash(token), s.id, p.name, Date.now(), Date.now());
      // Den Inhalt der Schachtel kann nur der Browser öffnen, der Server sieht nur Buchstaben.
      p.ws.send(JSON.stringify({ t: 'pair.ok', token, box: m.box, eph: m.eph, me: { id: s.id, name: s.name } }));
      sendTo(s, { t: 'pair.done', name: p.name });
      sendTo(s, deviceList(s));
    },
    'pair.reject'(s, m) {
      const p = pairings.get(str(m.code).toUpperCase());
      if (!p || p.claimedBy !== s.id) return;
      dropPairing(p);
      if (p.ws.readyState === 1) p.ws.send(JSON.stringify({ t: 'pair.denied' }));
    },
    devices(s) { sendTo(s, deviceList(s)); },
    'device.remove'(s, m) {
      const id = str(m.id);
      if (!db.get('SELECT 1 FROM devices WHERE token=? AND user=?', id, s.id)) return;
      db.run('DELETE FROM devices WHERE token=?', id);
      for (const other of [...sessionsOf(s.id)]) {
        if (other.device !== id) continue;
        leave(other);
        other.ws.close(4006, 'device removed');
      }
      sendTo(s, deviceList(s));
    },
    'call.end'(s, m) {
      const c = myCall(s.id, m.call);
      if (c) endCall(c, !c.live && c.b === s.id ? 'declined' : 'ended');
    },
  };

  // ---------- Skins ----------
  /** Köpfe für die Website. Die Mod holt sie selbst bei Mojang, der Browser darf das nicht. */
  const skins = new Map(); // id -> {at, body}
  const SKIN_MS = 6 * 3600_000;
  async function skinOf(id) {
    const hit = skins.get(id);
    if (hit && Date.now() - hit.at < SKIN_MS) return hit.body;
    let body = null;
    try {
      const res = await fetch(`https://sessionserver.mojang.com/session/minecraft/profile/${id}`, { signal: AbortSignal.timeout(6000) });
      const data = res.ok ? await res.json() : null;
      const textures = data?.properties?.find((p) => p.name === 'textures');
      const url = textures && JSON.parse(Buffer.from(textures.value, 'base64').toString()).textures?.SKIN?.url;
      if (url && new URL(url).host === 'textures.minecraft.net') {
        const image = await fetch(url, { signal: AbortSignal.timeout(6000) });
        if (image.ok) body = Buffer.from(await image.arrayBuffer());
      }
    } catch { /* ohne Skin geht es auch */ }
    if (skins.size > 500) skins.clear();
    skins.set(id, { at: Date.now(), body });
    return body;
  }

  // ---------- HTTP: Bilder ----------
  const reply = (res, code, body) => {
    res.writeHead(code, { 'content-type': 'application/json' });
    res.end(JSON.stringify(body));
  };
  /**
    * Liegt die Website woanders (etwa auf Vercel), muss der Browser die Erlaubnis bekommen.
    * Ohne WEB_ORIGIN bleibt alles beim Alten: Dann zählt nur, wer von derselben Adresse kommt.
    */
  function allowOrigin(req, res) {
    const origin = req.headers.origin;
    if (!origin || !webOrigins.includes(origin)) return false;
    res.setHeader('access-control-allow-origin', origin);
    res.setHeader('access-control-allow-headers', 'authorization');
    res.setHeader('access-control-allow-methods', 'GET, POST, OPTIONS');
    res.setHeader('access-control-max-age', '86400');
    res.setHeader('vary', 'Origin');
    return true;
  }

  async function onHttp(req, res) {
    const path = req.url.split('?')[0];
    allowOrigin(req, res);
    // Die Vorabfrage des Browsers beantworten, bevor irgendetwas geprüft wird.
    if (req.method === 'OPTIONS') {
      res.writeHead(res.hasHeader('access-control-allow-origin') ? 204 : 403);
      return res.end();
    }
    if (path === '/health') return reply(res, 200, { ok: true });
    const s = tokens.get((req.headers.authorization ?? '').replace(/^Bearer /, ''));
    if (!s) return reply(res, 401, { error: 'unauthorized' });

    if (req.method === 'POST' && path === '/images') {
      if (!s.limits.uploads.take()) return reply(res, 429, { error: 'slow_down' });
      const chunks = [];
      let size = 0;
      for await (const c of req) {
        size += c.length;
        if (size > maxImageBytes) { res.setHeader('connection', 'close'); return reply(res, 413, { error: 'too_large' }); }
        chunks.push(c);
      }
      const buf = Buffer.concat(chunks);
      if (buf.length < 29) return reply(res, 400, { error: 'empty' });
      const used = db.get('SELECT COALESCE(SUM(bytes),0) AS n FROM images WHERE owner=?', s.id).n;
      if (used + buf.length > quotaBytes) return reply(res, 507, { error: 'quota' });
      const id = randomBytes(16).toString('hex');
      await writeFile(imgPath(id), buf);
      db.run('INSERT INTO images VALUES(?,?,?,?,?)', id, s.id, 'application/octet-stream', buf.length, Date.now());
      return reply(res, 201, { id });
    }

    const who = /^\/skin\/([0-9a-f]{32})$/.exec(path);
    if (req.method === 'GET' && who) {
      if (!s.limits.skins.take()) return reply(res, 429, { error: 'slow_down' });
      const body = await skinOf(who[1]);
      if (!body) return reply(res, 404, { error: 'not_found' });
      res.writeHead(200, { 'content-type': 'image/png', 'content-length': body.length, 'cache-control': 'private, max-age=3600' });
      return res.end(body);
    }

    const m = /^\/images\/([0-9a-f]{32})$/.exec(path);
    if (req.method === 'GET' && m) {
      const img = db.get(
        `SELECT i.* FROM images i WHERE i.id=? AND (i.owner=? OR EXISTS(
           SELECT 1 FROM messages x WHERE x.image=i.id AND (x.a=? OR x.b=?)))`, m[1], s.id, s.id, s.id);
      if (!img) return reply(res, 404, { error: 'not_found' });
      res.writeHead(200, { 'content-type': img.mime, 'content-length': img.bytes, 'x-content-type-options': 'nosniff' });
      return createReadStream(imgPath(img.id)).on('error', () => res.destroy()).pipe(res);
    }
    reply(res, 404, { error: 'not_found' });
  }
  const serverOptions = { requestTimeout: 60_000, headersTimeout: 10_000, maxHeaderSize: 8192 };
  const handle = (req, res) => {
    onHttp(req, res).catch((e) => {
      if (!req.destroyed) console.error('http', e);
      if (!res.headersSent) reply(res, 500, { error: 'server' }); else res.destroy();
    });
  };
  const server = tls
    ? https.createServer({ ...serverOptions, ...tls, minVersion: 'TLSv1.3', handshakeTimeout: 10_000 }, handle)
    : http.createServer(serverOptions, handle);
  server.maxConnections = MAX_CONNECTIONS + 200;
  /** Zweiter Eingang nur für Caddy, im Netz von Docker und nach außen nicht offen. Nur ihm wird x-forwarded-for geglaubt. */
  const inner = innerPort ? http.createServer(serverOptions, handle) : null;
  if (inner) inner.maxConnections = MAX_CONNECTIONS + 200;

  // ---------- WebSocket ----------
  const perIp = new Map(); // IP -> {open, fresh}
  const ipReset = setInterval(() => {
    for (const [ip, e] of perIp) if (e.open > 0) e.fresh = 0; else perIp.delete(ip);
    for (const [id, l] of limits) if (!online.has(id) && Date.now() - l.used > DAY) limits.delete(id);
  }, 60_000);
  const wss = new WebSocketServer({ server, path: '/ws', maxPayload: 16 * 1024 });
  inner?.on('upgrade', (req, socket, head) => {
    socket.on('error', () => {});
    wss.handleUpgrade(req, socket, head, (ws) => wss.emit('connection', ws, req));
  });
  wss.on('connection', (ws, req) => {
    // Hinter Caddy steht die echte Adresse in x-forwarded-for; ohne Proxy wäre sie fälschbar.
    const proxied = inner ? req.socket.localPort === inner.address()?.port : trustProxy && isPrivate(req.socket.remoteAddress ?? '');
// Von hinten der erste fremde Eintrag: Den hat der Proxy selbst gesehen. Was weiter vorn steht, kann jeder erfinden.
    const forwarded = proxied ? String(req.headers['x-forwarded-for'] ?? '').split(',').map((x) => x.trim()).filter((x) => x && !isPrivate(x)).at(-1) : '';
    const ip = netOf(forwarded || req.socket.remoteAddress || '');
    const entry = perIp.get(ip) ?? { open: 0, fresh: 0, pairings: 0 };
    perIp.set(ip, entry);
    entry.open++;
    entry.fresh++;
    ws.on('close', () => { entry.open--; });
    // Hinter einem eigenen Proxy (tls = null) kämen alle von derselben Adresse.
    if (wss.clients.size > MAX_CONNECTIONS || ((tls || proxied) && (entry.open > MAX_PER_IP || entry.fresh > MAX_NEW_PER_MINUTE))) {
      ws.on('error', () => {});
      return ws.close(1013, 'too many connections');
    }
    // Die Mod schickt keine Herkunft mit; ein Browser schon. Fremde Seiten kommen nicht an den Server.
    const origin = req.headers.origin;
    if (origin && webOrigins.length && !webOrigins.includes(origin)) {
      ws.on('error', () => {});
      return ws.close(4007, 'origin');
    }
    let s = null;
    let busy = false;
    let pending = null; // laufende Kopplung dieses Browsers
    const nonce = randomBytes(20).toString('hex');
    ws.alive = true;
    ws.on('pong', () => { ws.alive = true; });
    ws.on('error', () => {});
    let authTimer = setTimeout(() => ws.close(4000, 'auth timeout'), 20_000);
    ws.send(JSON.stringify({ t: 'hello', v: PROTOCOL, nonce, offline }));

    /** Der Browser fragt vor jeder Anmeldung nach einem Kopplungscode. */
    function startPairing(m) {
      if (pending || pairings.size >= MAX_PAIRINGS || entry.pairings >= MAX_PAIRINGS_PER_IP || !isKey(m.pub)) return ws.close(4004, 'outdated');
      const name = str(m.name).replace(/[^\p{L}\p{N} .\-_]/gu, '').slice(0, 40) || 'Browser';
      const code = newCode();
      const p = { code, pub: m.pub, name, ws, claimedBy: null };
      p.timer = setTimeout(() => {
        pairings.delete(code);
        pending = null;
        if (ws.readyState === 1) ws.send(JSON.stringify({ t: 'pair.expired' }));
      }, PAIR_MS);
      pairings.set(code, p);
      pending = p;
      entry.pairings++;
      ws.once('close', () => { entry.pairings--; });
      // Solange die Kopplung läuft, wird die Verbindung nicht wegen fehlender Anmeldung geschlossen.
      clearTimeout(authTimer);
      authTimer = setTimeout(() => ws.close(4000, 'auth timeout'), PAIR_MS + 10_000);
      ws.send(JSON.stringify({ t: 'pair.code', code, check: checkNumber(m.pub), seconds: PAIR_MS / 1000 }));
    }

    async function auth(m) {
      if (busy || m.t !== 'auth') return;
      busy = true;
      if (!VERSIONS.includes(m.v) || !isKey(m.key)) return ws.close(4004, 'outdated');
      let user = null;
      let device = null;
      if (typeof m.device === 'string' && m.device) {
        // Gekoppeltes Gerät: Mojang ist nicht nötig, die Mod hat dieses Gerät bestätigt.
        device = db.get('SELECT * FROM devices WHERE token=?', tokenHash(m.device));
        if (device) user = db.get('SELECT id, name FROM users WHERE id=?', device.user);
      } else {
        const name = str(m.name);
        try { if (/^\w{1,16}$/.test(name)) user = await login(name, loginHash(nonce, pin)); } catch (e) { console.error('login', e.message); }
      }
      clearTimeout(authTimer);
      if (ws.readyState !== 1) return;
      if (!user) { ws.send(JSON.stringify({ t: 'error', code: 'login_failed' })); return ws.close(4003, 'login failed'); }

      const set = online.get(user.id) ?? new Set();
      online.set(user.id, set);
      // Dasselbe Gerät zweimal: Die ältere Verbindung geht, etwa nach einem Neustart des Browsers.
      for (const old of [...set]) {
        if (!device || old.device !== device.token) continue;
        leave(old);
        old.ws.close(4001, 'logged in elsewhere');
      }
      if (set.size >= MAX_SESSIONS) {
        ws.send(JSON.stringify({ t: 'error', code: 'too_many_devices' }));
        return ws.close(4005, 'too many devices');
      }
      if (device) db.run('UPDATE devices SET last_seen=? WHERE token=?', Date.now(), device.token);
      const oldKey = db.get('SELECT key FROM users WHERE id=?', user.id)?.key;
      db.run(`INSERT INTO users(id,name,last_seen,key) VALUES(?,?,?,?)
        ON CONFLICT(id) DO UPDATE SET name=excluded.name, last_seen=excluded.last_seen, key=excluded.key`,
        user.id, user.name, Date.now(), m.key);
      s = { ...user, ws, token: randomBytes(24).toString('hex'), device: device?.token ?? null,
        activity: device ? 'web' : 'menu', server: '', voicePeer: null,
        cmds: new Bucket(40, 10), voice: new Bucket(120, 60), limits: limitsOf(user.id) };
      set.add(s);
      tokens.set(s.token, s);
      sendTo(s, { t: 'ready', me: { id: s.id, name: s.name }, token: s.token, maxImage: maxImageBytes, ...lists(s.id) });
      if (oldKey !== m.key) pushLists(...friendIds(s.id));
      pushPresence(s.id);
    }

    ws.on('message', (data, binary) => {
      if (binary) { // Sprachpaket: unverändert an das Gerät am anderen Ende
        const peer = s?.voicePeer;
        if (!peer || data.length > 1500 || !s.voice.take()) return;
        if (peer.ws.readyState === 1 && peer.ws.bufferedAmount < 32 * 1024) peer.ws.send(data, { binary: true });
        return;
      }
      let m;
      try { m = JSON.parse(data.toString()); } catch { return; }
      if (!m || typeof m !== 'object') return;
      if (!s) {
        // Ein Fehler vor der Anmeldung darf nur diese Verbindung kosten, nie den Server.
        const broken = (e) => { console.error('auth', e); ws.close(1011, 'error'); };
        try { if (m.t === 'pair.start') startPairing(m); else auth(m).catch(broken); } catch (e) { broken(e); }
        return;
      }
      if (!online.get(s.id)?.has(s)) return;
      if (!s.cmds.take()) return send(s.id, { t: 'error', code: 'slow_down' });
      const h = Object.hasOwn(handlers, m.t) ? handlers[m.t] : null;
      if (!h) return;
      try { h(s, m); } catch (e) {
        if (e instanceof Fail) send(s.id, { t: 'error', code: e.code, arg: e.arg ?? '' });
        else { console.error(m.t, e); send(s.id, { t: 'error', code: 'server' }); }
      }
    });
    ws.on('close', () => { clearTimeout(authTimer); if (pending) dropPairing(pending); if (s) leave(s); });
  });

  function leave(s) {
    tokens.delete(s.token);
    const set = online.get(s.id);
    if (!set?.has(s)) return;
    set.delete(s);
    if (!set.size) online.delete(s.id);
    const c = callOf(s.id);
    // Ein Call gehört zu einem Gerät. Ein klingelnder endet erst, wenn kein Gerät mehr da ist.
    if (c && (c.from === s || c.to === s || (!c.live && !online.has(s.id)))) endCall(c, 'ended');
    db.run('UPDATE users SET last_seen=? WHERE id=?', Date.now(), s.id);
    pushPresence(s.id);
  }

  // ---------- Regelmäßig: tote Verbindungen, alte Bilder ----------
  const ping = setInterval(() => {
    for (const ws of wss.clients) {
      if (!ws.alive) { ws.terminate(); continue; }
      ws.alive = false;
      ws.ping();
    }
  }, 25_000);
  async function cleanup() {
    const now = Date.now();
    const old = db.all(
      `SELECT id FROM images i WHERE created < ? OR (created < ? AND NOT EXISTS(SELECT 1 FROM messages m WHERE m.image=i.id))`,
      now - imageDays * DAY, now - DAY);
    for (const { id } of old) {
      await unlink(imgPath(id)).catch(() => {});
      db.run('DELETE FROM images WHERE id=?', id);
    }
    return old.length;
  }
  const janitor = setInterval(() => cleanup().catch((e) => console.error('cleanup', e)), 3_600_000);

  return {
    server, inner, db, cleanup,
    async close() {
      clearInterval(ping);
      clearInterval(ipReset);
      clearInterval(janitor);
      for (const c of [...calls.values()]) clearTimeout(c.timer);
      for (const p of [...pairings.values()]) clearTimeout(p.timer);
      for (const ws of wss.clients) ws.terminate();
      await new Promise((r) => wss.close(r));
      await new Promise((r) => { server.close(r); server.closeAllConnections(); });
      if (inner?.listening) await new Promise((r) => { inner.close(r); inner.closeAllConnections(); });
      await new Promise((r) => setTimeout(r, 20));
      db.close();
    },
  };
}
