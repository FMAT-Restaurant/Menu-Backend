package com.fmatrestaurant.menu;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

/**
 * Test JWTs signed with RS256 by a key pair generated when the tests start (BE-12), with the
 * {@code permissions} each test asks for. {@link TestJwtKeyInitializer} configures its public key in every
 * Spring context of the tests, so Menu verifies these tokens as it verifies the real ones.
 */
public final class TestTokens {

	/** The issuer Menu expects ({@code menu.jwt.issuer} in the tests). */
	public static final String ISSUER = "urn:fmat:restaurant:auth";

	/** The identifier of Menu in {@code aud} ({@code menu.jwt.audience} in the tests). */
	public static final String AUDIENCE = "menu";

	/** Long enough for the whole test run: the constants below are signed once. */
	private static final Duration VALIDITY = Duration.ofHours(12);

	private static final KeyPair KEYS = newRsaKeyPair();

	/** The 13 permissions of Menu (fixture TK-ADMIN). */
	public static final List<String> ALL_PERMISSIONS = List.of("menu:catalog:read", "menu:catalog:print",
			"menu:categories:read", "menu:categories:write", "menu:entries:read", "menu:entries:write",
			"menu:entries:status", "menu:offers:read", "menu:offers:write", "menu:offers:status",
			"menu:recipes:read", "menu:recipes:write", "menu:images:write");

	/** Fixture TK-ADMIN: every permission of Menu. */
	public static final String ADMIN = with(ALL_PERMISSIONS.toArray(String[]::new));

	/** Fixture TK-CATALOGO: only {@code menu:catalog:read}. */
	public static final String CATALOG = with("menu:catalog:read");

	/** Fixture TK-SIN-PERMISOS: an empty {@code permissions}. */
	public static final String NONE = with();

	/** The administrators' wildcard. */
	public static final String WILDCARD = with("*");

	/** A JWT without the {@code permissions} claim: it is treated as an empty list. */
	public static final String WITHOUT_PERMISSIONS = sign(claims().build());

	/** A JWT whose {@code permissions} is not an array of strings: it is answered with 401. */
	public static final String MALFORMED_PERMISSIONS = sign(claims().claim("permissions", "menu:entries:read")
			.build());

	private TestTokens() {
	}

	/** A valid JWT with exactly these permissions. */
	public static String with(String... permissions) {
		return sign(claims(permissions).build());
	}

	/** Every permission of Menu but the given ones. */
	public static String allBut(String... excluded) {
		List<String> left = ALL_PERMISSIONS.stream().filter(permission -> !List.of(excluded).contains(permission))
				.toList();
		return with(left.toArray(String[]::new));
	}

	/** The value of the {@code Authorization} header for a token. */
	public static String bearer(String token) {
		return "Bearer " + token;
	}

	/**
	 * The claims of a valid token without {@code permissions}: {@code sub}, the expected {@code iss} and
	 * {@code aud}, {@code iat} now and {@code exp} in {@link #VALIDITY}. Tests change them to build invalid tokens.
	 */
	public static JWTClaimsSet.Builder claims() {
		Instant now = Instant.now();
		return new JWTClaimsSet.Builder().subject("test").issuer(ISSUER).audience(AUDIENCE)
				.issueTime(Date.from(now)).expirationTime(Date.from(now.plus(VALIDITY)));
	}

	/** The claims of a valid token with exactly these permissions. */
	public static JWTClaimsSet.Builder claims(String... permissions) {
		return claims().claim("permissions", List.of(permissions));
	}

	/** Signs the claims with RS256 and the private key whose public key Menu trusts in the tests. */
	public static String sign(JWTClaimsSet claims) {
		return sign(claims, KEYS.getPrivate());
	}

	/** Signs the claims with RS256 and any RSA private key, for instance one Menu does not trust. */
	public static String sign(JWTClaimsSet claims, PrivateKey key) {
		SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT).build(),
				claims);
		try {
			jwt.sign(new RSASSASigner(key));
		} catch (JOSEException e) {
			throw new IllegalStateException("Cannot sign the test JWT", e);
		}
		return jwt.serialize();
	}

	/** The public key Menu uses in the tests to verify these tokens. */
	public static PublicKey publicKey() {
		return KEYS.getPublic();
	}

	/** {@link #publicKey()} as a PEM {@code BEGIN PUBLIC KEY} block, as {@code MENU_JWT_PUBLIC_KEY} takes it. */
	public static String publicKeyPem() {
		return pem(KEYS.getPublic());
	}

	/** A PEM {@code BEGIN PUBLIC KEY} block (X.509 SubjectPublicKeyInfo). */
	public static String pem(PublicKey key) {
		return "-----BEGIN PUBLIC KEY-----\n"
				+ Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
						.encodeToString(key.getEncoded())
				+ "\n-----END PUBLIC KEY-----\n";
	}

	/** A new RSA key pair of 2048 bits. */
	public static KeyPair newRsaKeyPair() {
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(2048);
			return generator.generateKeyPair();
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("Cannot generate the test key pair", e);
		}
	}

}
