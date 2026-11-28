package com.fmatrestaurant.menu.infrastructure.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.spec.ECGenParameterSpec;
import java.time.Duration;
import java.util.Base64;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.fmatrestaurant.menu.TestTokens;
import com.fmatrestaurant.menu.application.security.CredentialPermissions;
import com.fmatrestaurant.menu.infrastructure.security.CredentialPermissionsConfiguration.JwtSettings;

class CredentialPermissionsConfigurationTest {

	private static final String PEM = TestTokens.publicKeyPem();

	@Test
	@DisplayName("Sin clave pública la aplicación no arranca fuera del perfil local")
	void aPublicKeyIsRequired() {
		IllegalStateException error = assertThrows(IllegalStateException.class,
				() -> CredentialPermissionsConfiguration.create(settings("", ""), false));
		assertTrue(error.getMessage().contains("MENU_JWT_PUBLIC_KEY"), error.getMessage());
	}

	@Test
	@DisplayName("Con el perfil local y sin clave pública se lee el token sin verificarlo")
	void theLocalProfileStartsWithoutAKey() {
		assertInstanceOf(UnverifiedJwtPermissions.class,
				CredentialPermissionsConfiguration.create(settings("", ""), true));
	}

	@Test
	@DisplayName("Con clave pública se verifican los tokens, también con el perfil local")
	void aPublicKeyEnablesTheVerification() {
		for (boolean local : new boolean[] { false, true }) {
			CredentialPermissions credentials = CredentialPermissionsConfiguration.create(settings(PEM, ""), local);
			assertInstanceOf(VerifiedJwtPermissions.class, credentials);
			assertEquals(Set.of("*"), credentials.permissionsOf(TestTokens.WILDCARD));
		}
	}

	@Test
	@DisplayName("La clave se acepta en una sola línea con \\n escapados o sin las líneas BEGIN/END")
	void singleLinePemIsAccepted() {
		String escaped = PEM.strip().replace("\n", "\\n");
		String bare = Base64.getEncoder().encodeToString(TestTokens.publicKey().getEncoded());
		for (String key : new String[] { escaped, bare }) {
			assertEquals(Set.of("*"),
					CredentialPermissionsConfiguration.create(settings(key, ""), false).permissionsOf(TestTokens.WILDCARD));
		}
	}

	@Test
	@DisplayName("La clave se lee de MENU_JWT_PUBLIC_KEY_FILE")
	void theKeyIsReadFromAFile(@TempDir Path directory) throws IOException {
		Path file = Files.writeString(directory.resolve("menu-jwt.pem"), PEM, StandardCharsets.US_ASCII);
		assertEquals(Set.of("*"), CredentialPermissionsConfiguration.create(settings("", file.toString()), false)
				.permissionsOf(TestTokens.WILDCARD));
	}

	@Test
	@DisplayName("Un archivo de clave inexistente impide el arranque")
	void aMissingFileStopsTheStartUp(@TempDir Path directory) {
		assertThrows(IllegalStateException.class, () -> CredentialPermissionsConfiguration
				.create(settings("", directory.resolve("missing.pem").toString()), false));
	}

	@Test
	@DisplayName("Definir la clave en línea y en archivo a la vez impide el arranque")
	void keyAndFileAreExclusive(@TempDir Path directory) throws IOException {
		Path file = Files.writeString(directory.resolve("menu-jwt.pem"), PEM, StandardCharsets.US_ASCII);
		assertThrows(IllegalStateException.class,
				() -> CredentialPermissionsConfiguration.create(settings(PEM, file.toString()), false));
	}

	@ParameterizedTest
	@ValueSource(strings = { "HS256", "HS512", "none", "", "RS1", "ES256K", "EdDSA" })
	@DisplayName("Solo se aceptan algoritmos asimétricos RS, PS y ES")
	void onlyAsymmetricAlgorithms(String algorithm) {
		assertThrows(IllegalStateException.class,
				() -> CredentialPermissionsConfiguration.create(settings(PEM, "", algorithm), false));
	}

	@Test
	@DisplayName("Una clave que no corresponde al algoritmo impide el arranque")
	void theKeyMustMatchTheAlgorithm() throws GeneralSecurityException {
		String p256 = TestTokens.pem(ecKey("secp256r1"));
		String p384 = TestTokens.pem(ecKey("secp384r1"));
		assertThrows(IllegalStateException.class,
				() -> CredentialPermissionsConfiguration.create(settings(p256, "", "RS256"), false));
		assertThrows(IllegalStateException.class,
				() -> CredentialPermissionsConfiguration.create(settings(PEM, "", "ES256"), false));
		assertThrows(IllegalStateException.class,
				() -> CredentialPermissionsConfiguration.create(settings(p384, "", "ES256"), false));
		assertInstanceOf(VerifiedJwtPermissions.class,
				CredentialPermissionsConfiguration.create(settings(p256, "", "ES256"), false));
	}

	@Test
	@DisplayName("Una clave RSA de menos de 2048 bits impide el arranque")
	void shortRsaKeysAreRejected() throws GeneralSecurityException {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(1024);
		String weak = TestTokens.pem(generator.generateKeyPair().getPublic());
		assertThrows(IllegalStateException.class,
				() -> CredentialPermissionsConfiguration.create(settings(weak, ""), false));
	}

	@ParameterizedTest
	@ValueSource(strings = { "not a key", "-----BEGIN PUBLIC KEY-----\n!!!\n-----END PUBLIC KEY-----",
			"-----BEGIN PRIVATE KEY-----\nAAAA\n-----END PRIVATE KEY-----",
			"-----BEGIN RSA PUBLIC KEY-----\nAAAA\n-----END RSA PUBLIC KEY-----" })
	@DisplayName("Una clave que no es un PEM de clave pública impide el arranque")
	void invalidKeysAreRejected(String key) {
		assertThrows(IllegalStateException.class,
				() -> CredentialPermissionsConfiguration.create(settings(key, ""), false));
	}

	@Test
	@DisplayName("iss, aud vacíos o una tolerancia de reloj negativa impiden el arranque")
	void issuerAudienceAndSkewAreValidated() {
		assertThrows(IllegalStateException.class, () -> CredentialPermissionsConfiguration
				.create(new JwtSettings(PEM, "", "RS256", " ", TestTokens.AUDIENCE, Duration.ofSeconds(60)), false));
		assertThrows(IllegalStateException.class, () -> CredentialPermissionsConfiguration
				.create(new JwtSettings(PEM, "", "RS256", TestTokens.ISSUER, "", Duration.ofSeconds(60)), false));
		assertThrows(IllegalStateException.class, () -> CredentialPermissionsConfiguration
				.create(new JwtSettings(PEM, "", "RS256", TestTokens.ISSUER, TestTokens.AUDIENCE,
						Duration.ofSeconds(-1)), false));
	}

	@Test
	@DisplayName("Valores nulos cuentan como ausentes")
	void nullSettingsAreMissing() {
		assertInstanceOf(UnverifiedJwtPermissions.class, CredentialPermissionsConfiguration
				.create(new JwtSettings(null, null, null, null, null, null), true));
		assertThrows(IllegalStateException.class, () -> CredentialPermissionsConfiguration
				.create(new JwtSettings(PEM, null, null, TestTokens.ISSUER, TestTokens.AUDIENCE, Duration.ZERO), false));
		assertThrows(IllegalStateException.class, () -> CredentialPermissionsConfiguration
				.create(new JwtSettings(PEM, null, "RS256", null, TestTokens.AUDIENCE, Duration.ZERO), false));
		assertThrows(IllegalStateException.class, () -> CredentialPermissionsConfiguration
				.create(new JwtSettings(PEM, null, "RS256", TestTokens.ISSUER, null, Duration.ZERO), false));
		assertThrows(IllegalStateException.class, () -> CredentialPermissionsConfiguration
				.create(new JwtSettings(PEM, null, "RS256", TestTokens.ISSUER, TestTokens.AUDIENCE, null), false));
		assertInstanceOf(VerifiedJwtPermissions.class, CredentialPermissionsConfiguration
				.create(new JwtSettings(PEM, null, "RS256", TestTokens.ISSUER, TestTokens.AUDIENCE, Duration.ZERO), false));
	}

	private static JwtSettings settings(String publicKey, String publicKeyFile) {
		return settings(publicKey, publicKeyFile, "RS256");
	}

	private static JwtSettings settings(String publicKey, String publicKeyFile, String algorithm) {
		return new JwtSettings(publicKey, publicKeyFile, algorithm, TestTokens.ISSUER, TestTokens.AUDIENCE,
				Duration.ofSeconds(60));
	}

	private static PublicKey ecKey(String curve) throws GeneralSecurityException {
		KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
		generator.initialize(new ECGenParameterSpec(curve));
		return generator.generateKeyPair().getPublic();
	}

}
