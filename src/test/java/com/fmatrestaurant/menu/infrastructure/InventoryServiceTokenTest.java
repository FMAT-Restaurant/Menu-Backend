package com.fmatrestaurant.menu.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class InventoryServiceTokenTest {

	private static final String TEST_KEY = "a-fixture-key-at-least-32-bytes-long";

	@Test
	void signsOnlyTheServiceIdentityAndReadPermission() throws Exception {
		Instant now = Instant.parse("2026-11-20T12:00:00Z");
		Clock clock = mock(Clock.class);
		when(clock.instant()).thenReturn(now);
		String[] parts = new InventoryServiceToken(TEST_KEY, clock).get().split("\\.");
		assertEquals(3, parts.length);
		JsonMapper json = JsonMapper.builder().build();
		assertEquals("HS256", json.readTree(Base64.getUrlDecoder().decode(parts[0])).path("alg").asString());
		JsonNode claims = json.readTree(Base64.getUrlDecoder().decode(parts[1]));
		assertEquals("urn:fmat:restaurant:auth", claims.path("iss").asString());
		assertEquals("menu-service", claims.path("sub").asString());
		assertEquals(json.readTree("[\"inventory:items:read\"]"), claims.path("permissions"));
		assertEquals(5, claims.size());
		assertEquals(now.plusSeconds(300).getEpochSecond(), claims.path("exp").asLong());

		Mac verifier = Mac.getInstance("HmacSHA256");
		verifier.init(new SecretKeySpec(TEST_KEY.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
		byte[] signature = verifier.doFinal((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
		assertEquals(Base64.getUrlEncoder().withoutPadding().encodeToString(signature), parts[2]);
	}

	@Test
	void renewsOnceAcrossConcurrentRequestsAtTheRenewalMargin() throws Exception {
		Instant initial = Instant.parse("2026-11-20T12:00:00Z");
		AtomicReference<Instant> now = new AtomicReference<>(initial);
		Clock clock = mock(Clock.class);
		when(clock.instant()).thenAnswer(_ -> now.get());
		InventoryServiceToken tokens = new InventoryServiceToken(TEST_KEY, clock);
		String initialToken = tokens.get();
		now.set(initial.plusSeconds(269));
		assertSame(initialToken, tokens.get());
		now.set(initial.plusSeconds(270));
		try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
			List<Callable<String>> calls = Collections.nCopies(16, tokens::get);
			var results = workers.invokeAll(calls);
			String renewed = results.getFirst().get();
			assertNotEquals(initialToken, renewed);
			for (var result : results) {
				assertSame(renewed, result.get());
			}
		}
	}

	@Test
	void rejectsASigningKeyShorterThanThirtyTwoBytes() {
		assertThrows(IllegalArgumentException.class, () -> new InventoryServiceToken("too short", Clock.systemUTC()));
	}
}
