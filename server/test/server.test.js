import test from 'node:test';
import assert from 'node:assert/strict';
import { mkdtempSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import WebSocket from 'ws';
import { createApp } from '../src/app.js';

async function setup(t, opts = {}) {
  const app = createApp({ dataDir: mkdtempSync(join(tmpdir(), 'nsoz-')), offline: true, ...opts });
  await new Promise((r) => app.server.listen(0, '127.0.0.1', r));
  const port = app.server.address().port;
  t.after(() => app.close());
  const join_ = async (name) => {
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
    c.send({ t: 'auth', v: 2, name, key: opts.key ?? K });
    if (!opts.login) { const r = await c.next('ready'); c.id = r.me.id; c.token = r.token; }
    return c;
  };
  return { app, port, join: join_ };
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

test('Falscher Login wird abgewiesen, zweiter Login ersetzt den ersten', async (t) => {
  const bad = await setup(t, { login: async () => null });
  const x = await bad.join('Fake');
  assert.equal((await x.next('closed')).code, 4003);
  const { join } = await setup(t);
  const a = await join('Anna'); await join('Anna');
  assert.equal((await a.next('closed')).code, 4001);
});

test('Speicherplatz pro Person ist begrenzt', async (t) => {
  const { join, port } = await setup(t, { quotaBytes: 150 });
  const a = await join('Anna');
  const up = () => fetch(`http://127.0.0.1:${port}/images`, { method: 'POST', headers: { authorization: `Bearer ${a.token}` }, body: png });
  assert.equal((await up()).status, 201);
  assert.equal((await up()).status, 507);
});

test('Alte Clients ohne Verschlüsselung werden abgewiesen', async (t) => {
  const { port } = await setup(t);
  const ws = new WebSocket(`ws://127.0.0.1:${port}/ws`);
  ws.on('open', () => ws.send(JSON.stringify({ t: 'auth', name: 'Alt' })));
  assert.equal(await new Promise((r) => ws.on('close', r)), 4004);
});
