import { DatabaseSync } from 'node:sqlite';
import { existsSync, mkdirSync } from 'node:fs';
import { join } from 'node:path';

export function openDb(dataDir) {
  mkdirSync(join(dataDir, 'images'), { recursive: true });
  // Vor der Umbenennung hieß die Datei sozials.db. Eine vorhandene bleibt in Gebrauch.
  const older = join(dataDir, 'sozials.db');
  const db = new DatabaseSync(existsSync(older) ? older : join(dataDir, 'socials.db'));
  db.exec(`
    PRAGMA journal_mode = WAL;
    PRAGMA foreign_keys = ON;
    PRAGMA secure_delete = ON;
    CREATE TABLE IF NOT EXISTS users(
      id TEXT PRIMARY KEY, name TEXT NOT NULL COLLATE NOCASE, last_seen INTEGER NOT NULL);
    CREATE INDEX IF NOT EXISTS users_name ON users(name);
    -- Freundschaft: a < b. Anfrage: state='pending', by = Absender.
    CREATE TABLE IF NOT EXISTS friends(
      a TEXT NOT NULL REFERENCES users(id), b TEXT NOT NULL REFERENCES users(id),
      state TEXT NOT NULL, by TEXT NOT NULL, PRIMARY KEY(a, b));
    CREATE INDEX IF NOT EXISTS friends_b ON friends(b);
    CREATE TABLE IF NOT EXISTS blocks(
      who TEXT NOT NULL REFERENCES users(id), target TEXT NOT NULL REFERENCES users(id),
      PRIMARY KEY(who, target));
    CREATE TABLE IF NOT EXISTS images(
      id TEXT PRIMARY KEY, owner TEXT NOT NULL REFERENCES users(id),
      mime TEXT NOT NULL, bytes INTEGER NOT NULL, created INTEGER NOT NULL);
    CREATE TABLE IF NOT EXISTS messages(
      id INTEGER PRIMARY KEY AUTOINCREMENT, a TEXT NOT NULL, b TEXT NOT NULL,
      sender TEXT NOT NULL, text TEXT NOT NULL, image TEXT, created INTEGER NOT NULL,
      read INTEGER NOT NULL DEFAULT 0);
    CREATE INDEX IF NOT EXISTS messages_pair ON messages(a, b, id);
    CREATE INDEX IF NOT EXISTS messages_image ON messages(image);
    -- Gekoppelte Geräte, etwa ein Browser. Der Token steht nur als Hash hier.
    CREATE TABLE IF NOT EXISTS devices(
      token TEXT PRIMARY KEY, user TEXT NOT NULL REFERENCES users(id), name TEXT NOT NULL,
      created INTEGER NOT NULL, last_seen INTEGER NOT NULL);
    CREATE INDEX IF NOT EXISTS devices_user ON devices(user);
  `);
  if (!db.prepare('PRAGMA table_info(users)').all().some((c) => c.name === 'key')) {
    db.exec("ALTER TABLE users ADD COLUMN key TEXT NOT NULL DEFAULT ''");
    db.exec('DELETE FROM messages'); // Klartext aus der Zeit vor der Verschlüsselung
  }
  const cache = new Map();
  const q = (sql) => cache.get(sql) ?? (cache.set(sql, db.prepare(sql)), cache.get(sql));
  return {
    get: (sql, ...p) => q(sql).get(...p),
    all: (sql, ...p) => q(sql).all(...p),
    run: (sql, ...p) => q(sql).run(...p),
    close: () => db.close(),
  };
}
