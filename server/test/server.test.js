import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync } from 'node:fs';
import { request } from 'node:http';
import { randomBytes } from 'node:crypto';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import WebSocket from 'ws';
import { createApp, isPrivate, netOf } from '../src/app.js';

async function setup(t, opts = {}) {
  const app = createApp({ dataDir: mkdtempSync(join(tmpdir(), 'nsoz-')), offline: true, ...opts });
  await new Promise((r) => app.server.listen(0, '127.0.0.1', r));
  const port = app.server.address().port;
  t.after(() => app.close());
  const connect = async () => {
    const ws = new WebSocket(`ws://127.0.0.1:${port}/ws`);
    const inbox = [];
    const waiters = [];
    const deliver = (m) => {
      const i = waiters.findIndex((w) => w.p(m));
      if (i >= 0) waiters.splice(i, 1)[0].r(m); else inbox.push(m);
    };
    ws.on('message', (d, bin) => deliver(bin ? { t: 'voice', d } : JSON.parse(d)));
    ws.on('close', (code) => deliver({ t: 'closed', code }));
    const c = {
      ws, send: (m) => ws.send(JSON.stringify(m)),
      next: (type, ok = () => true) => new Promise((r, j) => {
        const p = (m) => m.t === type && ok(m);
        const i = inbox.findIndex(p);
        if (i >= 0) return r(inbox.splice(i, 1)[0]);
        const timer = setTimeout(() => j(new Error(`${name}: kein ${type}`)), 2000);
        waiters.push({ p, r: (m) => { clearTimeout(timer); r(m); } });
      }),
      has: (type) => inbox.some((m) => m.t === type),
    };
    await c.next('hello');
    return c;
  };
  const join_ = async (name) => {
    const c = await connect();
    c.send({ t: 'auth', v: 2, name, key: opts.key ?? K });
    if (!opts.login) { const r = await c.next('ready'); c.id = r.me.id; c.token = r.token; }
    return c;
  };
  /** Koppelt ein Gerät an das Konto der Mod und meldet es an, so wie es der Browser tut. */
  const pair_ = async (mod, name = 'Firefox') => {
    const web = await connect();
    web.send({ t: 'pair.start', pub: K, name });
    const shown = await web.next('pair.code');
    mod.send({ t: 'pair.claim', code: shown.code });
    const ask = await mod.next('pair.ask');
    assert.equal(ask.check, shown.check);
    mod.send({ t: 'pair.accept', code: ask.code, box: BOX, eph: K });
    const ok = await web.next('pair.ok');
    await mod.next('pair.done');
    web.close = () => web.ws.close();
    const device = await connect();
    device.send({ t: 'auth', v: 3, device: ok.token, key: K });
    const ready = await device.next('ready');
    device.id = ready.me.id;
    device.token = ready.token;
    device.pairing = ok;
    return device;
  };
  return { app, port, connect, join: join_, pair: pair_ };
}
const befriend = async (a, b, bName) => {
  a.send({ t: 'friend.add', name: bName });
  await b.next('lists', (m) => m.incoming.length === 1);
  b.send({ t: 'friend.accept', id: a.id });
  await a.next('lists', (m) => m.friends.length === 1);
  await b.next('lists', (m) => m.friends.length === 1);
};
const K = Buffer.alloc(32, 1).toString('base64');
const BOX = Buffer.from('geheim').toString('base64');
const png = Buffer.concat([Buffer.from([0x89, 0x50, 0x4e, 0x47, 13, 10, 26, 10]), Buffer.alloc(100)]);

test('Freunde, Chat, Verlauf, ungelesen', async (t) => {
  const { join } = await setup(t);
  const a = await join('Anna'); const b = await join('Ben');
  a.send({ t: 'chat.send', to: b.id, box: BOX });
  assert.equal((await a.next('error')).code, 'not_friends');
  a.send({ t: 'friend.add', name: 'Niemand' });
  assert.equal((await a.next('error')).code, 'unknown_user');
  await befriend(a, b, 'ben');
  a.send({ t: 'chat.send', to: b.id, text: 'Klartext' });
  assert.equal((await a.next('error')).code, 'outdated');
  a.send({ t: 'chat.send', to: b.id, box: BOX });
  assert.equal((await b.next('chat.msg')).box, BOX);
  b.ws.close(); await a.next('presence', (m) => !m.online);
  const b2 = await join('Ben');
  b2.send({ t: 'chat.history', with: a.id });
  assert.equal((await b2.next('chat.history')).messages.length, 1);
  b2.send({ t: 'chat.read', with: a.id });
  b2.send({ t: 'user.unblock', id: 'x' });
  assert.equal((await b2.next('lists')).friends[0].unread, 0);
});

test('Blockieren verhindert neue Anfragen', async (t) => {
  const { join } = await setup(t);
  const a = await join('Anna'); const b = await join('Ben');
  await befriend(a, b, 'Ben');
  b.send({ t: 'user.block', id: a.id });
  await a.next('lists', (m) => m.friends.length === 0);
  a.send({ t: 'friend.add', name: 'Ben' });
  assert.equal((await a.next('error')).code, 'blocked');
});

test('Bilder: nur für die Beteiligten', async (t) => {
  const { join, port, app } = await setup(t, { maxImageBytes: 1000 });
  const a = await join('Anna'); const b = await join('Ben'); const c = await join('Cem');
  await befriend(a, b, 'Ben');
  const up = (tok, body) => fetch(`http://127.0.0.1:${port}/images`, { method: 'POST', headers: { authorization: `Bearer ${tok}` }, body });
  assert.equal((await up('x', png)).status, 401);
  assert.equal((await up(a.token, Buffer.alloc(5000))).status, 413);
  const { id } = await (await up(a.token, png)).json();
  const get = (tok) => fetch(`http://127.0.0.1:${port}/images/${id}`, { headers: { authorization: `Bearer ${tok}` } });
  assert.equal((await get(b.token)).status, 404);
  b.send({ t: 'chat.send', to: a.id, box: BOX, image: id });
  assert.equal((await b.next('error')).code, 'image_failed');
  a.send({ t: 'chat.send', to: b.id, box: BOX, image: id });
  assert.equal((await b.next('chat.msg')).image, id);
  assert.deepEqual(Buffer.from(await (await get(b.token)).arrayBuffer()), png);
  assert.equal((await get(c.token)).status, 404);
  app.db.run('UPDATE images SET created=0');
  assert.equal(await app.cleanup(), 1);
  assert.equal((await get(b.token)).status, 404);
});

test('Calls: klingeln, annehmen, Sprache, besetzt, auflegen', async (t) => {
  const { join } = await setup(t);
  const a = await join('Anna'); const b = await join('Ben'); const c = await join('Cem');
  await befriend(a, b, 'Ben');
  c.send({ t: 'friend.add', name: 'Ben' });
  await b.next('lists', (m) => m.incoming.length === 1);
  b.send({ t: 'friend.accept', id: c.id });
  await c.next('lists', (m) => m.friends.length === 1);
  a.send({ t: 'call.start', to: b.id, k: K });
  const { call, k } = await b.next('call.incoming');
  assert.equal(k, K);
  a.ws.send(Buffer.from([1])); // vor dem Annehmen darf nichts ankommen
  a.send({ t: 'call.accept', call, k: K }); // der Anrufer darf nicht selbst annehmen
  c.send({ t: 'call.start', to: b.id, k: K });
  assert.equal((await c.next('error')).code, 'busy');
  assert.equal(b.has('voice'), false);
  assert.equal(a.has('call.connected'), false);
  b.send({ t: 'call.accept', call, k: K });
  await a.next('call.connected'); await b.next('call.connected');
  a.ws.send(Buffer.from([7, 8, 9]));
  assert.deepEqual([...(await b.next('voice')).d], [7, 8, 9]);
  c.send({ t: 'call.end', call });
  b.ws.close();
  assert.equal((await a.next('call.ended')).reason, 'ended');
});

test('Klingeln läuft ab', async (t) => {
  const { join } = await setup(t, { ringMs: 50 });
  const a = await join('Anna'); const b = await join('Ben');
  await befriend(a, b, 'Ben');
  a.send({ t: 'call.start', to: b.id, k: K });
  assert.equal((await b.next('call.ended')).reason, 'no_answer');
});

test('Falscher Login wird abgewiesen, zwei Anmeldungen bleiben nebeneinander', async (t) => {
  const bad = await setup(t, { login: async () => null });
  const x = await bad.join('Fake');
  assert.equal((await x.next('closed')).code, 4003);
  const { join } = await setup(t);
  const a = await join('Anna'); const a2 = await join('Anna');
  assert.equal(a.has('closed'), false);
  assert.equal(a2.id, a.id);
});

test('Kopplung: Prüfzahl stimmt überein, der Browser bekommt die Schachtel', async (t) => {
  const { join, connect } = await setup(t);
  const mod = await join('Anna');
  const web = await connect();
  web.send({ t: 'pair.start', pub: K, name: 'Firefox auf Linux' });
  const shown = await web.next('pair.code');
  assert.match(shown.code, /^[A-HJ-NP-Z2-9]{6}$/);
  assert.match(shown.check, /^\d{6}$/);
  mod.send({ t: 'pair.claim', code: 'ZZZZZZ' });
  assert.equal((await mod.next('error')).code, 'pair_unknown');
  mod.send({ t: 'pair.claim', code: shown.code.toLowerCase() });
  const ask = await mod.next('pair.ask');
  assert.equal(ask.check, shown.check);
  assert.equal(ask.pub, K);
  assert.equal(ask.name, 'Firefox auf Linux');
  mod.send({ t: 'pair.accept', code: ask.code, box: BOX, eph: K });
  const ok = await web.next('pair.ok');
  assert.equal(ok.box, BOX);
  assert.equal(ok.eph, K);
  assert.equal(ok.me.name, 'Anna');
  // Derselbe Code lässt sich kein zweites Mal verwenden.
  mod.send({ t: 'pair.claim', code: shown.code });
  assert.equal((await mod.next('error')).code, 'pair_unknown');
});

test('Abgelehnte Kopplung und abgelaufener Code', async (t) => {
  const { join, connect } = await setup(t);
  const mod = await join('Anna');
  const web = await connect();
  web.send({ t: 'pair.start', pub: K, name: 'Browser' });
  const shown = await web.next('pair.code');
  mod.send({ t: 'pair.claim', code: shown.code });
  await mod.next('pair.ask');
  mod.send({ t: 'pair.reject', code: shown.code });
  await web.next('pair.denied');
  mod.send({ t: 'pair.accept', code: shown.code, box: BOX, eph: K });
  assert.equal((await mod.next('error')).code, 'pair_unknown');
});

test('Zwei Geräte: Nachricht an beide, Anruf klingelt überall, angenommen wird einmal', async (t) => {
  const { join, pair } = await setup(t);
  const mod = await join('Anna');
  const web = await pair(mod);
  const ben = await join('Ben');
  await befriend(mod, ben, 'Ben');
  await web.next('lists', (m) => m.friends.length === 1);
  ben.send({ t: 'chat.send', to: mod.id, box: BOX });
  await mod.next('chat.msg');
  await web.next('chat.msg');
  ben.send({ t: 'call.start', to: mod.id, k: K });
  const ring = await mod.next('call.incoming');
  await web.next('call.incoming');
  web.send({ t: 'call.accept', call: ring.call, k: K });
  await web.next('call.connected');
  await ben.next('call.connected');
  await mod.next('call.ended'); // das zweite Gerät hört auf zu klingeln
  ben.ws.send(Buffer.from([5, 6]));
  assert.deepEqual([...(await web.next('voice')).d], [5, 6]);
  assert.equal(mod.has('voice'), false);
  // Die Mod zeigt den Browser als anwesend, aber das Spiel ist aussagekräftiger.
  mod.send({ t: 'status', activity: 'multiplayer', server: 'hypixel.net' });
  assert.equal((await ben.next('presence')).server, 'hypixel.net');
});

test('Gerät entfernen wirft es hinaus und der Token gilt nicht mehr', async (t) => {
  const { join, pair, connect } = await setup(t);
  const mod = await join('Anna');
  const web = await pair(mod);
  mod.send({ t: 'devices' });
  const list = await mod.next('devices');
  assert.equal(list.devices.length, 1);
  assert.equal(list.devices[0].name, 'Firefox');
  mod.send({ t: 'device.remove', id: list.devices[0].id });
  assert.equal((await web.next('closed')).code, 4006);
  await mod.next('devices', (m) => m.devices.length === 0);
  const again = await connect();
  again.send({ t: 'auth', v: 3, device: web.pairing.token, key: K });
  assert.equal((await again.next('closed')).code, 4003);
});

test('Speicherplatz pro Person ist begrenzt', async (t) => {
  const { join, port } = await setup(t, { quotaBytes: 150 });
  const a = await join('Anna');
  const up = () => fetch(`http://127.0.0.1:${port}/images`, { method: 'POST', headers: { authorization: `Bearer ${a.token}` }, body: png });
  assert.equal((await up()).status, 201);
  assert.equal((await up()).status, 507);
});

test('Hinter einem Proxy zählt die echte Adresse des Besuchers', async (t) => {
  const { port } = await setup(t, { trustProxy: true });
  // Eigener Handschlag, weil die WebSocket-Klasse keine eigenen Kopfzeilen mitschickt.
  const open = (ip) => new Promise((resolve) => {
    const req = request({
      port, path: '/ws', headers: {
        connection: 'Upgrade', upgrade: 'websocket', 'sec-websocket-version': '13',
        'sec-websocket-key': randomBytes(16).toString('base64'), 'x-forwarded-for': `${ip}, 10.0.0.1`,
      },
    });
    // Die erste Antwort kann schon im Rest des Handschlags stecken.
    req.on('upgrade', (res, socket, head) => {
      const first = (d) => resolve({ ok: d[0] === 0x81, socket });
      if (head?.length) first(head); else socket.once('data', first);
    });
    req.on('error', () => resolve({ ok: false }));
    req.end();
  });
  const many = [];
  for (let i = 0; i < 21; i++) many.push(await open('203.0.113.7'));
  assert.equal(many.filter((c) => c.ok).length, 20, 'eine Adresse kommt nicht unbegrenzt durch');
  assert.equal((await open('203.0.113.8')).ok, true, 'eine andere Adresse aber schon');
  for (const c of many) c.socket?.destroy();
});

test('Website auf einer anderen Adresse: erlaubt ist nur, was eingetragen ist', async (t) => {
  const { join, port } = await setup(t, { webOrigins: ['https://socials.codeflash.eu'] });
  const a = await join('Anna');
  const ask = (origin, method = 'OPTIONS') => fetch(`http://127.0.0.1:${port}/images`, {
    method, headers: { origin, authorization: `Bearer ${a.token}` },
  });
  const good = await ask('https://socials.codeflash.eu');
  assert.equal(good.status, 204);
  assert.equal(good.headers.get('access-control-allow-origin'), 'https://socials.codeflash.eu');
  assert.equal(good.headers.get('access-control-allow-headers'), 'authorization');
  const bad = await ask('https://boese.example');
  assert.equal(bad.status, 403);
  assert.equal(bad.headers.get('access-control-allow-origin'), null);

  // Eine fremde Seite darf auch keine Verbindung aufmachen.
  const open = (origin) => new Promise((resolve) => {
    const req = request({
      port, path: '/ws', headers: {
        connection: 'Upgrade', upgrade: 'websocket', 'sec-websocket-version': '13',
        'sec-websocket-key': randomBytes(16).toString('base64'), origin,
      },
    });
    req.on('upgrade', (res, socket, head) => {
      const first = (d) => resolve({ ok: d[0] === 0x81, socket });
      if (head?.length) first(head); else socket.once('data', first);
    });
    req.on('error', () => resolve({ ok: false }));
    req.end();
  });
  const allowed = await open('https://socials.codeflash.eu');
  assert.equal(allowed.ok, true);
  allowed.socket?.destroy();
  const refused = await open('https://boese.example');
  assert.equal(refused.ok, false);
  refused.socket?.destroy();
});

test('Alte Clients ohne Verschlüsselung werden abgewiesen', async (t) => {
  const { port } = await setup(t);
  const ws = new WebSocket(`ws://127.0.0.1:${port}/ws`);
  ws.on('open', () => ws.send(JSON.stringify({ t: 'auth', name: 'Alt' })));
  assert.equal(await new Promise((r) => ws.on('close', r)), 4004);
});

test('Nachfrage, wer NaviraSOCIALS benutzt: nur Bekannte, keine Blockierten, nichts Kaputtes', async (t) => {
  const { join } = await setup(t);
  const [a, b, c] = [await join('Anna'), await join('Ben'), await join('Cara')];
  const stranger = 'f'.repeat(32);
  const ask = async (who, ids) => { who.send({ t: 'users.known', ids }); return (await who.next('users.known')).ids.sort(); };
  assert.deepEqual(await ask(a, [b.id, c.id, stranger, a.id, b.id, 7, null, 'x']), [b.id, c.id].sort());
  b.send({ t: 'user.block', id: a.id });
  await b.next('lists', (m) => m.blocked.length === 1);
  assert.deepEqual(await ask(a, [b.id, c.id]), [c.id]);
  a.send({ t: 'users.known', ids: 'kaputt' });
  for (let i = 0; i < 12; i++) a.send({ t: 'users.known', ids: [c.id] });
  await new Promise((r) => setTimeout(r, 200));
  assert.equal(a.has('error'), false, 'zu viele Nachfragen bleiben einfach unbeantwortet');
});

test('Unsinn vor der Anmeldung kostet nur die eigene Verbindung, nie den Server', async (t) => {
  const { connect, join: enter } = await setup(t);
  const evil = { toString: 1, valueOf: 1 };
  for (const m of [{ t: 'pair.start', pub: K, name: evil }, { t: 'auth', v: 3, key: K, name: evil }, { t: 'auth', v: 3, key: K, device: evil }]) {
    const c = await connect();
    c.send(m);
    await new Promise((r) => setTimeout(r, 50));
    c.ws.terminate();
  }
  const ok = await enter('Alex');
  ok.send({ t: 'friend.add', name: evil });
  await ok.next('error', (m) => m.code === 'bad_name');
});

test('Grenzen gelten je Person und überleben ein Neuverbinden', async (t) => {
  const { join: enter } = await setup(t);
  for (let round = 0, refused = 0; round < 3; round++) {
    const c = await enter('Alex');
    for (let i = 0; i < 6; i++) c.send({ t: 'friend.add', name: 'Niemand' });
    await new Promise((r) => setTimeout(r, 150));
    while (c.has('error')) if ((await c.next('error')).code === 'slow_down') refused++;
    c.ws.terminate();
    if (round === 2) assert.ok(refused >= 6, `nur ${refused} abgelehnt`);
  }
});

test('IPv6 zählt als Netz, IPv4 als Adresse', () => {
  assert.equal(netOf('::ffff:1.2.3.4'), '1.2.3.4');
  assert.equal(netOf('2001:db8:1:2:aaaa::1'), netOf('2001:0db8:1:2:bbbb:0:0:9'));
  assert.notEqual(netOf('2001:db8:1:2::1'), netOf('2001:db8:1:3::1'));
});

test('x-forwarded-for zählt nur am inneren Eingang', async (t) => {
  const app = createApp({ dataDir: mkdtempSync(join(tmpdir(), 'nsoz-')), offline: true, innerPort: 1 });
  await new Promise((r) => app.server.listen(0, '127.0.0.1', r));
  await new Promise((r) => app.inner.listen(0, '127.0.0.1', r));
  t.after(() => app.close());
  const open = (port, ip) => new Promise((r) => {
    const ws = new WebSocket(`ws://127.0.0.1:${port}/ws`, { headers: { 'x-forwarded-for': ip } });
    ws.on('message', () => r('ok'));
    ws.on('close', (code) => r(code));
  });
  const inner = app.inner.address().port;
  for (let i = 0; i < 20; i++) assert.equal(await open(inner, '9.9.9.9'), 'ok');
  assert.equal(await open(inner, '9.9.9.9'), 1013);
  assert.equal(await open(inner, '8.8.8.8'), 'ok');
});

test('nur einem Proxy auf demselben Rechner wird die Adresse geglaubt', async (t) => {
  for (const ip of ['127.0.0.1', '::ffff:172.18.0.1', '10.0.0.2', '192.168.1.1', '::1', 'fd00::1']) assert.ok(isPrivate(ip), ip);
  for (const ip of ['94.75.223.102', '172.32.0.1', '11.0.0.1', '2001:db8::1', '']) assert.ok(!isPrivate(ip), ip);
  const { port } = await setup(t, { trustProxy: true });
  const open = (ip) => new Promise((r) => {
    const ws = new WebSocket(`ws://127.0.0.1:${port}/ws`, { headers: { 'x-forwarded-for': ip } });
    ws.on('message', () => r('ok'));
    ws.on('close', (code) => r(code));
  });
  for (let i = 0; i < 20; i++) assert.equal(await open(`1.1.1.${i}, 9.9.9.9`), 'ok'); // vorn erfunden, hinten echt
  assert.equal(await open('1.1.1.99, 9.9.9.9'), 1013);
  assert.equal(await open('8.8.8.8'), 'ok');
});
