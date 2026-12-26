import { execFileSync } from 'node:child_process';
import { createHash, X509Certificate } from 'node:crypto';
import { chmodSync, existsSync, mkdirSync, readFileSync } from 'node:fs';
import { join } from 'node:path';

/**
 * Eigenes Zertifikat, einmalig erzeugt. Die Mod vertraut keiner fremden Stelle,
 * sondern genau diesem Schlüssel: Sein Fingerabdruck steht hinter dem # in der Adresse.
 */
export function loadTls(dataDir) {
  const dir = join(dataDir, 'tls');
  const keyFile = join(dir, 'key.pem');
  const certFile = join(dir, 'cert.pem');
  if (!existsSync(keyFile) || !existsSync(certFile)) {
    mkdirSync(dir, { recursive: true, mode: 0o700 });
    execFileSync('openssl', ['req', '-x509', '-newkey', 'ec', '-pkeyopt', 'ec_paramgen_curve:prime256v1', '-nodes',
      '-keyout', keyFile, '-out', certFile, '-days', '36500', '-subj', '/CN=navirasozials'], { stdio: 'pipe' });
    chmodSync(keyFile, 0o600);
  }
  const cert = readFileSync(certFile);
  const spki = new X509Certificate(cert).publicKey.export({ type: 'spki', format: 'der' });
  return { tls: { key: readFileSync(keyFile), cert }, pin: createHash('sha256').update(spki).digest('base64url') };
}
