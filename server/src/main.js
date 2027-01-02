import { createApp } from './app.js';
import { loadTls } from './tls.js';

const port = Number(process.env.PORT || 8080);
const dataDir = process.env.DATA_DIR || './data';
// Eigener Eingang für Caddy, nur im Netz von Docker erreichbar.
const innerPort = Number(process.env.INNER_PORT || 0);
const offline = process.env.ALLOW_OFFLINE === '1';
// Hinter einem eigenen Proxy (Caddy) steht die echte Adresse des Besuchers in x-forwarded-for.
const trustProxy = process.env.TRUST_PROXY === '1';
// Adressen, unter denen die Website läuft, durch Komma getrennt. Leer: nur dieselbe Adresse wie der Server.
const webOrigins = (process.env.WEB_ORIGIN || '').split(',').map((o) => o.trim().replace(/\/+$/, '')).filter(Boolean);
// TLS=0 nur lokal oder hinter einem eigenen HTTPS-Proxy.
const { tls, pin } = process.env.TLS === '0' ? { tls: null, pin: '' } : loadTls(dataDir);

const app = createApp({
  dataDir, offline, tls, pin, trustProxy, innerPort, webOrigins,
  imageDays: Number(process.env.IMAGE_DAYS || 30),
  maxImageBytes: Number(process.env.MAX_IMAGE_MB || 3) * 1024 * 1024,
});
app.server.listen(port, () => {
  console.log(`NaviraSOCIALS-Server läuft auf Port ${port}`);
  if (pin) console.log(`Adresse für die Mod: ${process.env.PUBLIC_ADDRESS || 'DEINE-IP:PORT'}#${pin}`);
  else console.warn('TLS ist aus: nur lokal oder hinter einem HTTPS-Proxy verwenden.');
  if (offline) console.warn('ACHTUNG: ALLOW_OFFLINE=1 – jeder kann sich als jeder ausgeben. Nur zum lokalen Testen!');
});
if (app.inner) app.inner.listen(innerPort, () => console.log(`Eingang für die Website auf Port ${innerPort}, nur intern`));
for (const s of ['SIGINT', 'SIGTERM']) process.on(s, () => app.close().then(() => process.exit(0)));
