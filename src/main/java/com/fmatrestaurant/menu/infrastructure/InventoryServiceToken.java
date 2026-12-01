package com.fmatrestaurant.menu.infrastructure;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.web.client.RestClientException;

import tools.jackson.databind.json.JsonMapper;

/** Issues only the short-lived credential used by Menu to read Inventory. */
final class InventoryServiceToken implements Supplier<String> {

	private static final String HMAC = "HmacSHA256";
	private static final Base64.Encoder BASE64 = Base64.getUrlEncoder().withoutPadding();
	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final String HEADER = BASE64.encodeToString(
			"{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
	private static final Duration LIFETIME = Duration.ofMinutes(5);
	private static final Duration RENEWAL_MARGIN = Duration.ofSeconds(30);

	private final Clock clock;
	private final SecretKeySpec signingKey;
	private String token;
	private Instant expiresAt = Instant.MIN;

	InventoryServiceToken(String secret, Clock clock) {
		byte[] key = secret.getBytes(StandardCharsets.UTF_8);
		if (secret.isBlank() || key.length < 32) {
			throw new IllegalArgumentException("INVENTORY_SIGNING_KEY must contain at least 32 bytes");
		}
		this.signingKey = new SecretKeySpec(key, HMAC);
		this.clock = clock;
	}

	@Override
	public synchronized String get() {
		Instant now = clock.instant();
		if (expiresAt.isAfter(now.plus(RENEWAL_MARGIN))) {
			return token;
		}
		Instant expiration = Instant.ofEpochSecond(now.plus(LIFETIME).getEpochSecond());
		byte[] payload = JSON.writeValueAsBytes(Map.of(
				"iss", "urn:fmat:restaurant:auth",
				"sub", "menu-service",
				"permissions", List.of("inventory:items:read"),
				"iat", now.getEpochSecond(),
				"exp", expiration.getEpochSecond()));
		String signingInput = HEADER + "." + BASE64.encodeToString(payload);
		try {
			Mac mac = Mac.getInstance(HMAC);
			mac.init(signingKey);
			token = signingInput + "." + BASE64.encodeToString(mac.doFinal(signingInput.getBytes(StandardCharsets.US_ASCII)));
			expiresAt = expiration;
			return token;
		}
		catch (GeneralSecurityException e) {
			throw new RestClientException("Could not sign the Inventory service token", e);
		}
	}
}
