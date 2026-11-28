package com.fmatrestaurant.menu.infrastructure.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

import com.fmatrestaurant.menu.application.security.CredentialPermissions;
import com.nimbusds.jose.JWSAlgorithm;

/**
 * Chooses how Menu reads the credential (BE-12). With a public key ({@code MENU_JWT_PUBLIC_KEY} or
 * {@code MENU_JWT_PUBLIC_KEY_FILE}) every JWT is verified: signature, {@code exp}, {@code iss} and {@code aud}.
 * Without one the application does not start, except with the {@code local} profile, where it falls back to
 * reading the token without verifying it (development and the k6 job only).
 */
@Configuration(proxyBeanMethods = false)
public class CredentialPermissionsConfiguration {

	static final String LOCAL_PROFILE = "local";

	private static final Logger LOG = LoggerFactory.getLogger(CredentialPermissionsConfiguration.class);

	@Bean
	CredentialPermissions credentialPermissions(Environment environment,
			@Value("${menu.jwt.public-key:}") String publicKey,
			@Value("${menu.jwt.public-key-file:}") String publicKeyFile,
			@Value("${menu.jwt.algorithm:RS256}") String algorithm,
			@Value("${menu.jwt.issuer:urn:fmat:restaurant:auth}") String issuer,
			@Value("${menu.jwt.audience:menu}") String audience,
			@Value("${menu.jwt.clock-skew:60s}") Duration clockSkew) {
		return create(new JwtSettings(publicKey, publicKeyFile, algorithm, issuer, audience, clockSkew),
				environment.matchesProfiles(LOCAL_PROFILE));
	}

	/**
	 * @throws IllegalStateException if there is no public key outside the {@code local} profile, or the
	 *         configuration is not valid
	 */
	static CredentialPermissions create(JwtSettings settings, boolean localProfile) {
		boolean hasKey = hasText(settings.publicKey());
		boolean hasFile = hasText(settings.publicKeyFile());
		if (hasKey && hasFile) {
			throw new IllegalStateException("Define MENU_JWT_PUBLIC_KEY or MENU_JWT_PUBLIC_KEY_FILE, not both");
		}
		if (!hasKey && !hasFile) {
			if (localProfile) {
				return new UnverifiedJwtPermissions();
			}
			throw new IllegalStateException("Menu verifies the JWT of every request and has no public key: define "
					+ "MENU_JWT_PUBLIC_KEY (PEM) or MENU_JWT_PUBLIC_KEY_FILE. Only the local profile starts without one.");
		}
		if (!hasText(settings.issuer())) {
			throw new IllegalStateException("MENU_JWT_ISSUER must not be empty");
		}
		if (!hasText(settings.audience())) {
			throw new IllegalStateException("MENU_JWT_AUDIENCE must not be empty");
		}
		if (settings.clockSkew() == null || settings.clockSkew().isNegative()) {
			throw new IllegalStateException("MENU_JWT_CLOCK_SKEW must be zero or positive");
		}
		JWSAlgorithm algorithm = JwtPublicKeys.algorithm(settings.algorithm());
		String pem = hasKey ? settings.publicKey() : read(settings.publicKeyFile().strip());
		var credentials = new VerifiedJwtPermissions(JwtPublicKeys.parse(pem, algorithm), algorithm,
				settings.issuer().strip(), settings.audience().strip(), settings.clockSkew());
		LOG.info("JWTs are verified with {}: issuer {}, audience {}, clock skew {}", algorithm,
				settings.issuer().strip(), settings.audience().strip(), settings.clockSkew());
		return credentials;
	}

	private static String read(String file) {
		try {
			return Files.readString(Path.of(file), StandardCharsets.US_ASCII);
		} catch (IOException e) {
			throw new IllegalStateException("MENU_JWT_PUBLIC_KEY_FILE cannot be read: " + file, e);
		}
	}

	private static boolean hasText(String value) {
		return value != null && !value.isBlank();
	}

	/** The {@code menu.jwt.*} properties ({@code MENU_JWT_*} variables). */
	record JwtSettings(String publicKey, String publicKeyFile, String algorithm, String issuer, String audience,
			Duration clockSkew) {
	}

}
