package com.fmatrestaurant.menu.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.web.client.RestClientException;

import com.fmatrestaurant.menu.InventoryStub;
import com.fmatrestaurant.menu.domain.model.InventoryItem;

class InventoryClientTest {

	private static final String ID = "665f1a2b3c4d5e6f7a8b9c01";
	private static final String TEST_KEY = "a-fixture-key-at-least-32-bytes-long";
	private static final Duration TIMEOUT = Duration.ofSeconds(3);

	private final InventoryStub inventory = InventoryStub.INSTANCE;

	@BeforeEach
	void resetInventory() {
		inventory.reset();
	}

	@Test
	void resolvesObjectIdsWithoutDependingOnAMongooseVirtual() {
		String baseUrl = System.getenv("MENU_INVENTORY_SIMULATION_URL");
		if (baseUrl == null) {
			inventory.add(new InventoryItem(ID, "Carne de res", "kg"));
			baseUrl = inventory.baseUrl();
		}
		InventoryClient client = new InventoryClient(baseUrl, TIMEOUT, () -> null);

		assertEquals(new InventoryItem(ID, "Carne de res", "kg"), client.find(ID).orElseThrow());
		assertEquals(ID, client.find(ID.toUpperCase(Locale.ROOT)).orElseThrow().id());
		assertTrue(client.find("inv-invalid-id").isEmpty());
	}

	@Test
	void usesTheGatewayPrefixAndAttachesTheSameBearerToBothRequests() {
		inventory.add(new InventoryItem(ID, "Carne de res", "kg"));
		InventoryClient client = new InventoryClient(inventory.baseUrl() + "/api/v1/inventory/",
				TEST_KEY, TIMEOUT, new MockEnvironment());
		assertEquals(ID, client.find(ID).orElseThrow().id());
		String authorization = inventory.lastAuthorization();
		assertTrue(authorization.startsWith("Bearer "));
		String missingId = "665f1a2b3c4d5e6f7a8b9c99";
		assertTrue(client.find(missingId).isEmpty());
		assertEquals(authorization, inventory.lastAuthorization());
		assertEquals(List.of("GET /api/v1/inventory/items/" + ID, "GET /api/v1/inventory/items/" + missingId),
				inventory.requests());
	}

	@Test
	void permitsMissingKeyOnlyInTheLocalProfile() {
		inventory.add(new InventoryItem(ID, "Carne de res", "kg"));
		MockEnvironment environment = new MockEnvironment();
		InventoryClient client = new InventoryClient(inventory.baseUrl(), "", TIMEOUT, environment);
		assertThrows(RestClientException.class, () -> client.find(ID));
		assertTrue(inventory.requests().isEmpty());
		environment.setActiveProfiles("local");
		assertEquals(ID, client.find(ID).orElseThrow().id());
		assertNull(inventory.lastAuthorization());
	}

	@Test
	void distinguishesItemNotFoundFromAGenericOrUnrelated404() {
		InventoryClient client = new InventoryClient(inventory.baseUrl(), TIMEOUT, () -> null);
		for (String body : List.of("", "   ", "not json", "<html>Not Found</html>", "{}", "null",
				"{\"statusCode\":404,\"message\":\"Cannot GET /items/" + ID + "\"}",
				"{\"statusCode\":404,\"message\":\"Item con id 'other' no encontrado\"}",
				"{\"error\":{\"message\":\"No se encontró el recurso solicitado.\"}}")) {
			inventory.fail(404, body);
			assertThrows(RestClientException.class, () -> client.find(ID), body);
		}
		inventory.reset();
		assertTrue(client.find(ID).isEmpty());
		assertEquals(List.of("GET /items/" + ID), inventory.requests());
		inventory.fail(404, "{\"statusCode\":404,\"message\":\"Item con id '" + ID + "' no encontrado\"}");
		assertTrue(client.find(ID.toUpperCase(Locale.ROOT)).isEmpty());
	}

	@Test
	void rejectsUnexpectedStatusesAndInvalidArticleBodies() {
		InventoryClient client = new InventoryClient(inventory.baseUrl(), TIMEOUT, () -> null);
		for (int status : List.of(204, 401, 403, 429, 500, 503)) {
			inventory.fail(status, "");
			assertThrows(RestClientException.class, () -> client.find(ID));
		}
		for (String body : List.of("", "not json", "{}", "[]", "{\"_id\":\"" + ID + "\"}",
				"{\"id\":\"" + ID + "\",\"name\":\"Target\",\"unit\":\"kg\"}",
				"{\"_id\":\"" + ID + "\",\"name\":12,\"unit\":\"kg\"}",
				"{\"_id\":\"other\",\"name\":\"Target\",\"unit\":\"kg\"}")) {
			inventory.fail(200, body);
			assertThrows(RestClientException.class, () -> client.find(ID), body);
		}
	}
}
