import http from 'node:http';
import https from 'node:https';
import { createHash, randomBytes, randomUUID } from 'node:crypto';
import { createReadStream } from 'node:fs';
import { unlink, writeFile } from 'node:fs/promises';
import { join } from 'node:path';
import { WebSocketServer } from 'ws';
import { openDb } from './db.js';

const PROTOCOL = 2;
const MAX_BOX = 9000; // Base64-Zeichen einer verschlüsselten Nachricht
const MAX_PER_IP = 20;
const MAX_NEW_PER_MINUTE = 30;
const MAX_CONNECTIONS = 2000;
const HISTORY_PAGE = 40;
const RING_MS = 35_000;
const DAY = 86_400_000;

/** Muss exakt so auch im Client stehen (SocialClient.loginHash). */
// Der Fingerabdruck bindet die Anmeldung an genau diesen Server: Ein fremder Server kann sie nicht weiterreichen.
export const loginHash = (nonce, pin) => createHash('sha1').update(`navirasozials|${nonce}|${pin}`).digest('hex');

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

const isKey = (s) => typeof s === 'string' && /^[A-Za-z0-9+/]{43}=$/.test(s); // 32 Byte
const isBox = (s) => typeof s === 'string' && s.length <= MAX_BOX && /^[A-Za-z0-9+/]+={0,2}$/.test(s);
const pair = (x, y) => (x < y ? [x, y] : [y, x]);

class Fail extends Error {
  constructor(code, arg) { super(code); this.code = code; this.arg = arg; }
}

export function createApp({
  dataDir, offline = false, imageDays = 30, maxImageBytes = 3 << 20,
  quotaBytes = 300 << 20, tls = null, pin = '',
  login = offline ? offlineLogin : mojangLogin, ringMs = RING_MS,
}) {
  const db = openDb(dataDir);
  const online = new Map(); // userId -> session
  const tokens = new Map(); // token -> session
  const calls = new Map(); // callId -> {id, a, b, live, timer}
  const imgPath = (id) => join(dataDir, 'images', id);

  // ---------- Hilfen ----------
  const send = (id, msg) => {
    const s = online.get(id);
    if (s && s.ws.readyState === 1) s.ws.send(JSON.stringify(msg));
  };
  const friendship = (x, y) => db.get('SELECT * FROM friends WHERE a=? AND b=?', ...pair(x, y));
  const areFriends = (x, y) => friendship(x, y)?.state === 'friends';
  const blocked = (x, y) =>
    !!db.get('SELECT 1 FROM blocks WHERE (who=? AND target=?) OR (who=? AND target=?)', x, y, y, x);
  const friendIds = (id) =>
    db.all("SELECT CASE WHEN a=? THEN b ELSE a END AS id FROM friends WHERE (a=? OR b=?) AND state='friends'", id, id, id)
      .map((r) => r.id);
  const needFriend = (me, other) => { if (!areFriends(me, other)) throw new Fail('not_friends'); };

  const presence = (id) => {
    const s = online.get(id);
    return s ? { online: true, activity: s.activity, server: s.server } : { online: false, activity: 'none', server: '' };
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
  const pushLists = (...ids) => { for (const id of ids) if (online.has(id)) send(id, { t: 'lists', ...lists(id) }); };
  const pushPresence = (id) => {
    const p = { t: 'presence', id, lastSeen: Date.now(), ...presence(id) };
    for (const f of friendIds(id)) send(f, p);
  };

  const msgOut = (m) => ({ id: m.id, from: m.sender, to: m.sender === m.a ? m.b : m.a, box: m.text, image: m.image ?? '', at: m.created });

  // ---------- Calls ----------
  const callOf = (id) => { for (const c of calls.values()) if (c.a === id || c.b === id) return c; return null; };
  function endCall(c, reason) {
    clearTimeout(c.timer);
    calls.delete(c.id);
    for (const id of [c.a, c.b]) {
      const s = online.get(id);
      if (s) s.voicePeer = null;
      send(id, { t: 'call.ended', call: c.id, reason });
    }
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
      if (!s.adds.take()) throw new Fail('slow_down');
      const name = String(m.name ?? '').trim();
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
      const f = friendship(s.id, String(m.id));
      if (!f || f.state !== 'pending' || f.by === s.id) return;
      db.run("UPDATE friends SET state='friends' WHERE a=? AND b=?", f.a, f.b);
      send(f.by, { t: 'notice', code: 'accepted', name: s.name });
      pushLists(f.a, f.b);
    },
    // Ablehnen, Zurückziehen und Entfernen sind dasselbe.
    'friend.remove'(s, m) {
      removeFriend(s.id, String(m.id));
      pushLists(s.id, String(m.id));
    },
    'user.block'(s, m) {
      const id = String(m.id);
      if (id === s.id || !db.get('SELECT 1 FROM users WHERE id=?', id)) return;
      removeFriend(s.id, id);
      db.run('INSERT OR IGNORE INTO blocks VALUES(?,?)', s.id, id);
      pushLists(s.id, id);
    },
    'user.unblock'(s, m) {
      db.run('DELETE FROM blocks WHERE who=? AND target=?', s.id, String(m.id));
      pushLists(s.id);
    },
    'chat.history'(s, m) {
      const other = String(m.with);
      needFriend(s.id, other);
      const before = Number.isSafeInteger(m.before) && m.before > 0 ? m.before : Number.MAX_SAFE_INTEGER;
      const rows = db.all('SELECT * FROM messages WHERE a=? AND b=? AND id<? ORDER BY id DESC LIMIT ?',
        ...pair(s.id, other), before, HISTORY_PAGE);
      send(s.id, { t: 'chat.history', with: other, more: rows.length === HISTORY_PAGE, messages: rows.reverse().map(msgOut) });
    },
    'chat.send'(s, m) {
      const to = String(m.to);
      needFriend(s.id, to);
      // Der Inhalt ist Ende-zu-Ende verschlüsselt, der Server reicht ihn nur weiter.
      if (!isBox(m.box)) throw new Fail('outdated');
      const text = m.box;
      const image = m.image ? String(m.image) : null;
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
      const other = String(m.with);
      db.run('UPDATE messages SET read=1 WHERE a=? AND b=? AND sender=? AND read=0', ...pair(s.id, other), other);
    },
    typing(s, m) {
      if (areFriends(s.id, String(m.to))) send(String(m.to), { t: 'typing', from: s.id });
    },
    status(s, m) {
      const activity = ['menu', 'singleplayer', 'multiplayer'].includes(m.activity) ? m.activity : 'menu';
      const server = activity === 'multiplayer' && /^[\w.\-:[\]]{1,120}$/.test(String(m.server ?? '')) ? String(m.server) : '';
      if (activity === s.activity && server === s.server) return;
      s.activity = activity;
      s.server = server;
      pushPresence(s.id);
    },
    'call.start'(s, m) {
      const to = String(m.to);
      needFriend(s.id, to);
      if (!isKey(m.k)) throw new Fail('outdated');
      if (callOf(s.id)) throw new Fail('in_call');
      if (!online.has(to)) throw new Fail('offline');
      if (callOf(to)) throw new Fail('busy');
      const c = { id: randomUUID(), a: s.id, b: to, live: false };
      c.timer = setTimeout(() => endCall(c, 'no_answer'), ringMs);
      calls.set(c.id, c);
      send(s.id, { t: 'call.ringing', call: c.id, with: to });
      send(to, { t: 'call.incoming', call: c.id, from: s.id, k: m.k });
    },
    'call.accept'(s, m) {
      const c = myCall(s.id, m.call);
      if (!c || c.live || c.b !== s.id || !isKey(m.k)) return;
      clearTimeout(c.timer);
      c.live = true;
      online.get(c.a).voicePeer = c.b;
      online.get(c.b).voicePeer = c.a;
      for (const id of [c.a, c.b]) send(id, { t: 'call.connected', call: c.id, k: m.k });
    },
    'call.end'(s, m) {
      const c = myCall(s.id, m.call);
      if (c) endCall(c, !c.live && c.b === s.id ? 'declined' : 'ended');
    },
  };

  // ---------- HTTP: Bilder ----------
  const reply = (res, code, body) => {
    res.writeHead(code, { 'content-type': 'application/json' });
    res.end(JSON.stringify(body));
  };
  async function onHttp(req, res) {
    const path = req.url.split('?')[0];
    if (path === '/health') return reply(res, 200, { ok: true });
    const s = tokens.get((req.headers.authorization ?? '').replace(/^Bearer /, ''));
    if (!s) return reply(res, 401, { error: 'unauthorized' });

    if (req.method === 'POST' && path === '/images') {
      if (!s.uploads.take()) return reply(res, 429, { error: 'slow_down' });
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
  const create = tls
    ? (h) => https.createServer({ ...serverOptions, ...tls, minVersion: 'TLSv1.3' }, h)
    : (h) => http.createServer(serverOptions, h);
  const server = create((req, res) => {
    onHttp(req, res).catch((e) => {
      if (!req.destroyed) console.error('http', e);
      if (!res.headersSent) reply(res, 500, { error: 'server' }); else res.destroy();
    });
  });

  // ---------- WebSocket ----------
  const perIp = new Map(); // IP -> {open, fresh}
  const ipReset = setInterval(() => {
    for (const [ip, e] of perIp) if (e.open > 0) e.fresh = 0; else perIp.delete(ip);
  }, 60_000);
  const wss = new WebSocketServer({ server, path: '/ws', maxPayload: 16 * 1024 });
  wss.on('connection', (ws, req) => {
    const ip = req.socket.remoteAddress ?? '';
    const entry = perIp.get(ip) ?? { open: 0, fresh: 0 };
    perIp.set(ip, entry);
    entry.open++;
    entry.fresh++;
    ws.on('close', () => { entry.open--; });
    // Hinter einem eigenen Proxy (tls = null) kämen alle von derselben Adresse.
    if (wss.clients.size > MAX_CONNECTIONS || (tls && (entry.open > MAX_PER_IP || entry.fresh > MAX_NEW_PER_MINUTE))) {
      ws.on('error', () => {});
      return ws.close(1013, 'too many connections');
    }
    let s = null;
    let busy = false;
    const nonce = randomBytes(20).toString('hex');
    ws.alive = true;
    ws.on('pong', () => { ws.alive = true; });
    ws.on('error', () => {});
    const authTimer = setTimeout(() => ws.close(4000, 'auth timeout'), 20_000);
    ws.send(JSON.stringify({ t: 'hello', v: PROTOCOL, nonce, offline }));

    async function auth(m) {
      if (busy || m.t !== 'auth') return;
      busy = true;
      if (m.v !== PROTOCOL || !isKey(m.key)) return ws.close(4004, 'outdated');
      const name = String(m.name ?? '');
      let user = null;
      try { if (/^\w{1,16}$/.test(name)) user = await login(name, loginHash(nonce, pin)); } catch (e) { console.error('login', e.message); }
      clearTimeout(authTimer);
      if (ws.readyState !== 1) return;
      if (!user) { ws.send(JSON.stringify({ t: 'error', code: 'login_failed' })); return ws.close(4003, 'login failed'); }

      const old = online.get(user.id);
      if (old) { leave(old); old.ws.close(4001, 'logged in elsewhere'); }
      const oldKey = db.get('SELECT key FROM users WHERE id=?', user.id)?.key;
      db.run(`INSERT INTO users(id,name,last_seen,key) VALUES(?,?,?,?)
        ON CONFLICT(id) DO UPDATE SET name=excluded.name, last_seen=excluded.last_seen, key=excluded.key`,
        user.id, user.name, Date.now(), m.key);
      s = { ...user, ws, token: randomBytes(24).toString('hex'), activity: 'menu', server: '', voicePeer: null,
        cmds: new Bucket(40, 10), voice: new Bucket(120, 60), uploads: new Bucket(8, 0.2), adds: new Bucket(10, 0.05) };
      online.set(s.id, s);
      tokens.set(s.token, s);
      send(s.id, { t: 'ready', me: { id: s.id, name: s.name }, token: s.token, maxImage: maxImageBytes, ...lists(s.id) });
      if (oldKey !== m.key) pushLists(...friendIds(s.id));
      pushPresence(s.id);
    }

    ws.on('message', (data, binary) => {
      if (binary) { // Sprachpaket: unverändert an die Gegenseite
        if (!s?.voicePeer || data.length > 1500 || !s.voice.take()) return;
        const peer = online.get(s.voicePeer);
        if (peer && peer.ws.readyState === 1 && peer.ws.bufferedAmount < 32 * 1024) peer.ws.send(data, { binary: true });
        return;
      }
      let m;
      try { m = JSON.parse(data.toString()); } catch { return; }
      if (!m || typeof m !== 'object') return;
      if (!s) { auth(m); return; }
      if (online.get(s.id) !== s) return;
      if (!s.cmds.take()) return send(s.id, { t: 'error', code: 'slow_down' });
      const h = Object.hasOwn(handlers, m.t) ? handlers[m.t] : null;
      if (!h) return;
      try { h(s, m); } catch (e) {
        if (e instanceof Fail) send(s.id, { t: 'error', code: e.code, arg: e.arg ?? '' });
        else { console.error(m.t, e); send(s.id, { t: 'error', code: 'server' }); }
      }
    });
    ws.on('close', () => { clearTimeout(authTimer); if (s) leave(s); });
  });

  function leave(s) {
    tokens.delete(s.token);
    if (online.get(s.id) !== s) return;
    const c = callOf(s.id);
    if (c) endCall(c, 'ended');
    online.delete(s.id);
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
    server, db, cleanup,
    async close() {
      clearInterval(ping);
      clearInterval(ipReset);
      clearInterval(janitor);
      for (const c of [...calls.values()]) clearTimeout(c.timer);
      for (const ws of wss.clients) ws.terminate();
      await new Promise((r) => wss.close(r));
      await new Promise((r) => { server.close(r); server.closeAllConnections(); });
      await new Promise((r) => setTimeout(r, 20));
      db.close();
    },
  };
}
