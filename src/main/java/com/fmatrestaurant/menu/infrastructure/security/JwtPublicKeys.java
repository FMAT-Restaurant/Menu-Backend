package com.fmatrestaurant.menu.infrastructure.security;

import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.interfaces.ECPublicKey;
import java.security.interfaces.RSAPublicKey;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;
import java.util.Set;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.Curve;

/**
 * Parses the configuration of the JWT verification: the asymmetric algorithm and the public key of the
 * issuer. Every problem is an {@link IllegalStateException}, so a wrong configuration stops the start-up
 * instead of answering 401 to every request.
 */
final class JwtPublicKeys {

	/** Asymmetric algorithms only: with HMAC, Menu would need the secret, which can also sign tokens. */
	static final Set<JWSAlgorithm> SUPPORTED = Set.of(JWSAlgorithm.RS256, JWSAlgorithm.RS384, JWSAlgorithm.RS512,
			JWSAlgorithm.PS256, JWSAlgorithm.PS384, JWSAlgorithm.PS512, JWSAlgorithm.ES256, JWSAlgorithm.ES384,
			JWSAlgorithm.ES512);

	private static final int MIN_RSA_BITS = 2048;

	private static final String BEGIN = "-----BEGIN PUBLIC KEY-----";

	private static final String END = "-----END PUBLIC KEY-----";

	private JwtPublicKeys() {
	}

	/** The algorithm named in {@code MENU_JWT_ALGORITHM}, such as {@code RS256} or {@code ES256}. */
	static JWSAlgorithm algorithm(String name) {
		JWSAlgorithm algorithm = JWSAlgorithm.parse(name == null ? "" : name.strip());
		if (!SUPPORTED.contains(algorithm)) {
			throw new IllegalStateException("MENU_JWT_ALGORITHM must be an asymmetric algorithm, one of "
					+ SUPPORTED.stream().map(JWSAlgorithm::getName).sorted().toList() + "; got '" + name + "'");
		}
		return algorithm;
	}

	/**
	 * The public key of a PEM {@code BEGIN PUBLIC KEY} block (X.509 SubjectPublicKeyInfo, as written by
	 * {@code openssl pkey -pubout}). Line breaks may come escaped as {@code \n}, as in a single-line environment
	 * variable, and the BEGIN/END lines may be omitted.
	 */
	static PublicKey parse(String pem, JWSAlgorithm algorithm) {
		String text = pem.replace("\\n", "\n").strip();
		if (text.contains("-----BEGIN ") && !text.contains(BEGIN)) {
			throw new IllegalStateException("The JWT public key must be a PEM '" + BEGIN
					+ "' block (X.509 SubjectPublicKeyInfo); private keys and PKCS#1 RSA keys are not accepted");
		}
		byte[] der;
		try {
			der = Base64.getDecoder().decode(text.replace(BEGIN, "").replace(END, "").replaceAll("\\s", ""));
		} catch (IllegalArgumentException e) {
			throw new IllegalStateException("The JWT public key is not valid PEM", e);
		}
		boolean rsa = JWSAlgorithm.Family.RSA.contains(algorithm);
		PublicKey key;
		try {
			key = KeyFactory.getInstance(rsa ? "RSA" : "EC").generatePublic(new X509EncodedKeySpec(der));
		} catch (GeneralSecurityException | IllegalArgumentException e) {
			throw new IllegalStateException("The JWT public key is not " + (rsa ? "an RSA" : "an EC")
					+ " public key, as " + algorithm + " requires", e);
		}
		if (key instanceof RSAPublicKey rsaKey && rsaKey.getModulus().bitLength() < MIN_RSA_BITS) {
			throw new IllegalStateException("The RSA public key of the JWTs must have at least " + MIN_RSA_BITS
					+ " bits");
		}
		if (key instanceof ECPublicKey ecKey) {
			Curve curve = Curve.forECParameterSpec(ecKey.getParams());
			if (!Curve.forJWSAlgorithm(algorithm).contains(curve)) {
				throw new IllegalStateException("The EC public key of the JWTs is on curve " + curve + ", which "
						+ algorithm + " does not use");
			}
		}
		return key;
	}

}
