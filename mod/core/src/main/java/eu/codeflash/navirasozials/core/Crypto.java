package eu.codeflash.navirasozials.core;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.HexFormat;

/** Nur Standardverfahren aus Java selbst: X25519, HKDF-SHA256 und AES-256-GCM. */
final class Crypto {
	static final int KEY = 32;
	private static final int NONCE = 12;
	/** Fester ASN.1-Vorspann eines öffentlichen X25519-Schlüssels. */
	private static final byte[] SPKI = HexFormat.of().parseHex("302a300506032b656e032100");
	private static final SecureRandom RANDOM = new SecureRandom();

	private Crypto() {}

	static byte[] random(int n) {
		byte[] b = new byte[n];
		RANDOM.nextBytes(b);
		return b;
	}

	static KeyPair newKeyPair() {
		try {
			return KeyPairGenerator.getInstance("X25519").generateKeyPair();
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	static byte[] raw(PublicKey k) {
		byte[] e = k.getEncoded();
		return Arrays.copyOfRange(e, e.length - KEY, e.length);
	}

	private static PublicKey publicKey(byte[] raw) throws GeneralSecurityException {
		if (raw.length != KEY) throw new GeneralSecurityException("Schlüssellänge");
		return KeyFactory.getInstance("X25519").generatePublic(new X509EncodedKeySpec(concat(SPKI, raw)));
	}

	/** Java lehnt dabei von selbst unsichere Punkte ab. */
	static byte[] agree(PrivateKey mine, byte[] theirs) throws GeneralSecurityException {
		KeyAgreement a = KeyAgreement.getInstance("X25519");
		a.init(mine);
		a.doPhase(publicKey(theirs), true);
		return a.generateSecret();
	}

	/** HKDF nach RFC 5869 mit leerem Salt. */
	static byte[] hkdf(byte[] secret, byte[] info, int length) throws GeneralSecurityException {
		byte[] prk = hmac(new byte[32], secret);
		byte[] out = new byte[0];
		byte[] t = new byte[0];
		for (int i = 1; out.length < length; i++) {
			t = hmac(prk, concat(t, info, new byte[] {(byte) i}));
			out = concat(out, t);
		}
		return Arrays.copyOf(out, length);
	}

	private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
		Mac m = Mac.getInstance("HmacSHA256");
		m.init(new SecretKeySpec(key, "HmacSHA256"));
		return m.doFinal(data);
	}

	static byte[] gcm(int mode, byte[] key, byte[] nonce, byte[] aad, byte[] in, int off, int len) throws GeneralSecurityException {
		Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
		c.init(mode, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, nonce));
		c.updateAAD(aad);
		return c.doFinal(in, off, len);
	}

	/** Zufälliger Startwert, dahinter der verschlüsselte Inhalt. */
	static byte[] seal(byte[] key, byte[] aad, byte[] plain) throws GeneralSecurityException {
		byte[] nonce = random(NONCE);
		return concat(nonce, gcm(Cipher.ENCRYPT_MODE, key, nonce, aad, plain, 0, plain.length));
	}

	static byte[] open(byte[] key, byte[] aad, byte[] sealed) throws GeneralSecurityException {
		if (sealed.length < NONCE + 16) throw new GeneralSecurityException("zu kurz");
		return gcm(Cipher.DECRYPT_MODE, key, Arrays.copyOf(sealed, NONCE), aad, sealed, NONCE, sealed.length - NONCE);
	}

	static byte[] utf8(String s) {
		return s.getBytes(StandardCharsets.UTF_8);
	}

	static byte[] concat(byte[]... parts) {
		ByteArrayOutputStream o = new ByteArrayOutputStream();
		for (byte[] p : parts) o.writeBytes(p);
		return o.toByteArray();
	}
}
