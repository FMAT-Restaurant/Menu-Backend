package com.fmatrestaurant.menu.infrastructure.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.ECPrivateKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.fmatrestaurant.menu.TestTokens;
import com.fmatrestaurant.menu.application.security.InvalidCredentialException;
import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.ECDSASigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;

class VerifiedJwtPermissionsTest {

	private static final Duration SKEW = Duration.ofSeconds(60);

	private final VerifiedJwtPermissions credentials = new VerifiedJwtPermissions(TestTokens.publicKey(),
			JWSAlgorithm.RS256, TestTokens.ISSUER, TestTokens.AUDIENCE, SKEW);

	@Test
	@DisplayName("Un token válido se lee con las reglas de BE-13")
	void aValidTokenIsReadAsBefore() {
		assertEquals(Set.of("menu:entries:read", "menu:offers:read"),
				credentials.permissionsOf(TestTokens.with("menu:entries:read", "menu:offers:read")));
		assertEquals(Set.of("*"), credentials.permissionsOf(TestTokens.WILDCARD));
		assertEquals(Set.of(), credentials.permissionsOf(TestTokens.WITHOUT_PERMISSIONS));
		assertEquals(Set.of(), credentials.permissionsOf(TestTokens.NONE));
	}

	@Test
	@DisplayName("Un token válido con permissions que no es un arreglo de strings es una credencial inválida")
	void malformedPermissionsAreStillInvalid() {
		rejected(TestTokens.MALFORMED_PERMISSIONS);
		rejected(TestTokens.sign(TestTokens.claims().claim("permissions", List.of("menu:entries:read", 1)).build()));
	}

	@Test
	@DisplayName("Una firma de otra clave es una credencial inválida")
	void anotherKeyIsRejected() {
		rejected(TestTokens.sign(TestTokens.claims("*").build(), TestTokens.newRsaKeyPair().getPrivate()));
	}

	@Test
	@DisplayName("Cambiar el payload invalida la firma")
	void aTamperedPayloadIsRejected() {
		String[] catalog = TestTokens.CATALOG.split("[.]");
		String[] admin = TestTokens.ADMIN.split("[.]");
		rejected(catalog[0] + "." + admin[1] + "." + catalog[2]);
	}

	@Test
	@DisplayName("Un token sin firmar (alg none) es una credencial inválida")
	void anUnsignedTokenIsRejected() {
		rejected(new PlainJWT(TestTokens.claims("*").build()).serialize());
	}

	@Test
	@DisplayName("Un token HMAC (HS256) es una credencial inválida aunque sus claims sean válidos")
	void aSymmetricTokenIsRejected() throws JOSEException {
		SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.HS256), TestTokens.claims("*").build());
		jwt.sign(new MACSigner(new byte[32]));
		rejected(jwt.serialize());
	}

	@Test
	@DisplayName("Un token vencido más allá de la tolerancia de reloj es una credencial inválida")
	void anExpiredTokenIsRejected() {
		rejected(TestTokens.sign(TestTokens.claims("*").expirationTime(secondsFromNow(-SKEW.toSeconds() - 60))
				.build()));
	}

	@Test
	@DisplayName("Un token vencido dentro de la tolerancia de reloj se acepta")
	void theClockSkewIsTolerated() {
		assertEquals(Set.of("*"), credentials.permissionsOf(TestTokens.sign(TestTokens.claims("*")
				.expirationTime(secondsFromNow(-SKEW.toSeconds() / 2)).build())));
	}

	@Test
	@DisplayName("exp es obligatorio")
	void expIsRequired() {
		rejected(TestTokens.sign(TestTokens.claims("*").expirationTime(null).build()));
	}

	@Test
	@DisplayName("Un token que aún no es válido (nbf futuro) es una credencial inválida")
	void aTokenNotValidYetIsRejected() {
		rejected(TestTokens.sign(TestTokens.claims("*").notBeforeTime(secondsFromNow(600)).build()));
	}

	@Test
	@DisplayName("iss distinto o ausente es una credencial inválida")
	void anotherIssuerIsRejected() {
		rejected(TestTokens.sign(TestTokens.claims("*").issuer("urn:fmat:restaurant:otro").build()));
		rejected(TestTokens.sign(TestTokens.claims("*").issuer(null).build()));
	}

	@Test
	@DisplayName("aud sin Menu o ausente es una credencial inválida")
	void anAudienceWithoutMenuIsRejected() {
		rejected(TestTokens.sign(TestTokens.claims("*").audience("inventory").build()));
		rejected(TestTokens.sign(TestTokens.claims("*").audience((String) null).build()));
	}

	@Test
	@DisplayName("aud con varios servicios se acepta si contiene a Menu")
	void anAudienceThatContainsMenuIsAccepted() {
		assertEquals(Set.of("*"), credentials.permissionsOf(TestTokens.sign(TestTokens.claims("*")
				.audience(List.of("inventory", TestTokens.AUDIENCE)).build())));
	}

	@ParameterizedTest
	@ValueSource(strings = { "xyz", "a.b", "a.b.c", "a..c", "a.!!!.c", "a.bm90LWpzb24.c", "a.WzFd.c" })
	@DisplayName("Lo que no es un JWT es una credencial inválida")
	void notAJwtIsRejected(String token) {
		rejected(token);
	}

	@Test
	@DisplayName("Con ES256 verifica los tokens firmados con la clave EC configurada")
	void verifiesEs256() throws GeneralSecurityException, JOSEException {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
		generator.initialize(new ECGenParameterSpec("secp256r1"));
		KeyPair keys = generator.generateKeyPair();
		var es256 = new VerifiedJwtPermissions(keys.getPublic(), JWSAlgorithm.ES256, TestTokens.ISSUER,
				TestTokens.AUDIENCE, SKEW);
		SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.ES256), TestTokens.claims("menu:catalog:read").build());
		jwt.sign(new ECDSASigner((ECPrivateKey) keys.getPrivate()));

		assertEquals(Set.of("menu:catalog:read"), es256.permissionsOf(jwt.serialize()));
		// An RS256 token is not accepted where ES256 is configured.
		assertThrows(InvalidCredentialException.class, () -> es256.permissionsOf(TestTokens.ADMIN));
	}

	@Test
	@DisplayName("El emisor, la audiencia y la tolerancia de reloj son obligatorios")
	void theConstructorValidatesItsSettings() {
		var key = TestTokens.publicKey();
		var rs256 = JWSAlgorithm.RS256;
		String issuer = TestTokens.ISSUER;
		String audience = TestTokens.AUDIENCE;
		assertThrows(IllegalArgumentException.class,
				() -> new VerifiedJwtPermissions(key, rs256, null, audience, SKEW));
		assertThrows(IllegalArgumentException.class,
				() -> new VerifiedJwtPermissions(key, rs256, " ", audience, SKEW));
		assertThrows(IllegalArgumentException.class,
				() -> new VerifiedJwtPermissions(key, rs256, issuer, null, SKEW));
		assertThrows(IllegalArgumentException.class,
				() -> new VerifiedJwtPermissions(key, rs256, issuer, "", SKEW));
		assertThrows(IllegalArgumentException.class,
				() -> new VerifiedJwtPermissions(key, rs256, issuer, audience, null));
		assertThrows(IllegalArgumentException.class,
				() -> new VerifiedJwtPermissions(key, rs256, issuer, audience, Duration.ofSeconds(-1)));
		assertThrows(NullPointerException.class,
				() -> new VerifiedJwtPermissions(null, rs256, issuer, audience, SKEW));
		assertThrows(NullPointerException.class,
				() -> new VerifiedJwtPermissions(key, null, issuer, audience, SKEW));
	}

	private void rejected(String token) {
		assertThrows(InvalidCredentialException.class, () -> credentials.permissionsOf(token));
	}

	private static Date secondsFromNow(long seconds) {
		return Date.from(Instant.now().plusSeconds(seconds));
	}

}
