package dev.ers.auth;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.security.spec.MGF1ParameterSpec;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import javax.crypto.Cipher;
import javax.crypto.spec.OAEPParameterSpec;
import javax.crypto.spec.PSource;

import org.springframework.stereotype.Service;

import dev.ers.web.HttpProblem;

/**
 * Keeps passwords out of readable form between the browser and ERS, as in PGaas. The browser asks for a challenge
 * (RSA public key + single-use nonce), encrypts {@code nonce + "\n" + password} with RSA-OAEP/SHA-256 in Web Crypto,
 * and sends only the ciphertext. {@link #open} decrypts it and burns the nonce, so a captured request cannot be
 * replayed.
 *
 * ERS runs as one instance (one replica), so the key pair and the nonces live in memory: a restart makes a new key, and a sign-in
 * page open across the restart simply asks for a new challenge.
 */
@Service
public class LoginCrypto {

	static final int NONCE_SECONDS = 60;
	private static final OAEPParameterSpec OAEP = new OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256,
			PSource.PSpecified.DEFAULT);

	public record Challenge(String publicKey, String nonce, String algorithm, int expiresInSeconds) {
	}

	private final SecureRandom random = new SecureRandom();
	private final KeyPair keys;
	private final String publicKey;
	private final Clock clock;
	/** SHA-256 of each open nonce → when it expires. */
	private final Map<String, Instant> nonces = new ConcurrentHashMap<>();

	public LoginCrypto(Clock clock) throws NoSuchAlgorithmException {
		this.clock = clock;
		var generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		this.keys = generator.generateKeyPair();
		this.publicKey = Base64.getEncoder().encodeToString(keys.getPublic().getEncoded());
	}

	/** A fresh nonce, valid once for {@value #NONCE_SECONDS} seconds, with the public key to encrypt under. */
	public Challenge challenge() {
		Instant now = clock.instant();
		nonces.values().removeIf(t -> t.isBefore(now));
		if (nonces.size() > 10_000) {
			throw HttpProblem.badRequest("Too many sign-in attempts at once: try again in a minute");
		}
		byte[] bytes = new byte[24];
		random.nextBytes(bytes);
		String nonce = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		nonces.put(sha256(nonce), now.plusSeconds(NONCE_SECONDS));
		return new Challenge(publicKey, nonce, "RSA-OAEP-256", NONCE_SECONDS);
	}

	/** The passwords inside these ciphertexts, which must all carry the same unexpired nonce; the nonce is used up. */
	public List<String> open(String... ciphertexts) {
		String nonce = null;
		String[] passwords = new String[ciphertexts.length];
		for (int i = 0; i < ciphertexts.length; i++) {
			String[] parts = decrypt(ciphertexts[i]);
			if (nonce == null) {
				nonce = parts[0];
			}
			else if (!MessageDigest.isEqual(nonce.getBytes(StandardCharsets.UTF_8), parts[0].getBytes(StandardCharsets.UTF_8))) {
				throw HttpProblem.badRequest("The encrypted passwords do not belong to the same challenge");
			}
			passwords[i] = parts[1];
		}
		Instant expires = nonce == null ? null : nonces.remove(sha256(nonce));
		if (expires == null || expires.isBefore(clock.instant())) {
			throw HttpProblem.badRequest("The sign-in challenge expired or was already used: try again");
		}
		return List.of(passwords);
	}

	private String[] decrypt(String ciphertext) {
		if (ciphertext == null || ciphertext.isBlank()) {
			throw HttpProblem.badRequest("Missing encrypted password");
		}
		String plain;
		try {
			Cipher cipher = Cipher.getInstance("RSA/ECB/OAEPPadding");
			cipher.init(Cipher.DECRYPT_MODE, keys.getPrivate(), OAEP);
			plain = new String(cipher.doFinal(Base64.getDecoder().decode(ciphertext)), StandardCharsets.UTF_8);
		}
		catch (Exception e) {
			throw HttpProblem.badRequest("Cannot decrypt the password: reload the page and try again");
		}
		int newline = plain.indexOf('\n');
		if (newline < 1) {
			throw HttpProblem.badRequest("Malformed encrypted password");
		}
		return new String[] { plain.substring(0, newline), plain.substring(newline + 1) };
	}

	private static String sha256(String value) {
		return Tokens.sha256(value);
	}
}
