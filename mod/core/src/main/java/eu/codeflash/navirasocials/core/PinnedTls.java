package eu.codeflash.navirasocials.core;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedTrustManager;
import java.net.Socket;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.Base64;

/** Vertraut genau einem Server-Schlüssel, nämlich dem aus der Adresse. Strenger als ein normales Zertifikat. */
final class PinnedTls extends X509ExtendedTrustManager {
	private final byte[] pin;

	private PinnedTls(byte[] pin) {
		this.pin = pin;
	}

	static SSLContext context(String pin) {
		try {
			SSLContext c = SSLContext.getInstance("TLSv1.3");
			c.init(null, new TrustManager[] {new PinnedTls(Base64.getUrlDecoder().decode(pin))}, null);
			return c;
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	private void check(X509Certificate[] chain) throws CertificateException {
		try {
			byte[] h = MessageDigest.getInstance("SHA-256").digest(chain[0].getPublicKey().getEncoded());
			if (!MessageDigest.isEqual(h, pin)) throw new CertificateException("Falscher Server-Schlüssel");
		} catch (GeneralSecurityException e) {
			throw e instanceof CertificateException c ? c : new CertificateException(e);
		}
	}

	@Override
	public void checkServerTrusted(X509Certificate[] chain, String type, SSLEngine engine) throws CertificateException {
		check(chain);
	}

	@Override
	public void checkServerTrusted(X509Certificate[] chain, String type, Socket socket) throws CertificateException {
		check(chain);
	}

	@Override
	public void checkServerTrusted(X509Certificate[] chain, String type) throws CertificateException {
		check(chain);
	}

	@Override
	public void checkClientTrusted(X509Certificate[] chain, String type, SSLEngine engine) throws CertificateException {
		throw new CertificateException();
	}

	@Override
	public void checkClientTrusted(X509Certificate[] chain, String type, Socket socket) throws CertificateException {
		throw new CertificateException();
	}

	@Override
	public void checkClientTrusted(X509Certificate[] chain, String type) throws CertificateException {
		throw new CertificateException();
	}

	@Override
	public X509Certificate[] getAcceptedIssuers() {
		return new X509Certificate[0];
	}
}
