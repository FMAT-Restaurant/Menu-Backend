package com.fmatrestaurant.menu.infrastructure;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import com.fmatrestaurant.menu.domain.model.InventoryItem;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Validates articles through the Inventory detail route, using Menu's own credential. */
@Component
public class InventoryClient {

	private static final JsonMapper JSON = JsonMapper.builder().build();
	private static final Pattern MISSING_ITEM_MESSAGE = Pattern.compile("Item con id '(.*)' no encontrado");

	private final RestClient restClient;

	@Autowired
	public InventoryClient(@Value("${menu.inventory.base-url}") String baseUrl,
			@Value("${menu.inventory.signing-key}") String signingKey,
			@Value("${menu.inventory.timeout}") Duration timeout, Environment environment) {
		this(baseUrl, timeout, signingKey.isBlank()
				? () -> unsignedToken(environment) : new InventoryServiceToken(signingKey, Clock.systemUTC()));
	}

	InventoryClient(String baseUrl, Duration timeout, Supplier<String> serviceToken) {
		if (baseUrl.isBlank()) {
			this.restClient = null;
			return;
		}
		URI uri = URI.create(baseUrl);
		if (uri.getHost() == null || uri.getUserInfo() != null || uri.getRawQuery() != null
				|| uri.getRawFragment() != null || !("http".equals(uri.getScheme()) || "https".equals(uri.getScheme()))) {
			throw new IllegalArgumentException("INVENTORY_BASE_URL must be an HTTP(S) base URL without credentials, query or fragment");
		}
		JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(
				HttpClient.newBuilder().connectTimeout(timeout).build());
		requestFactory.setReadTimeout(timeout);
		this.restClient = RestClient.builder().baseUrl(baseUrl.replaceFirst("/+$", ""))
				.requestFactory(requestFactory)
				.requestInterceptor((request, body, execution) -> {
					String token = serviceToken.get();
					if (token != null) {
						request.getHeaders().setBearerAuth(token);
					}
					return execution.execute(request, body);
				})
				.build();
	}

	/** Returns empty only for an item-specific 404 from Inventory. */
	public Optional<InventoryItem> find(String id) {
		if (id == null || id.isBlank()) {
			throw new IllegalArgumentException("id cannot be blank");
		}
		if (restClient == null) {
			throw new RestClientException("Configure INVENTORY_BASE_URL to validate articles");
		}
		ResponseEntity<JsonNode> response;
		try {
			response = restClient.get().uri("/items/{id}", id).retrieve().toEntity(JsonNode.class);
		}
		catch (HttpClientErrorException.NotFound e) {
			if (isMissingItem(e.getResponseBodyAsByteArray(), id)) {
				return Optional.empty();
			}
			throw new RestClientException("Inventory item route returned an unexpected 404; check INVENTORY_BASE_URL");
		}
		catch (RestClientResponseException e) {
			throw new RestClientException("Inventory item route returned HTTP " + e.getStatusCode().value());
		}
		JsonNode item = response.getBody();
		if (response.getStatusCode().value() != 200 || item == null || !item.isObject()) {
			throw new RestClientException("Inventory response must contain the article");
		}
		String itemId = text(item, "_id");
		String name = text(item, "name");
		String unit = text(item, "unit");
		if (!InventoryItem.referenceKey(id).equals(InventoryItem.referenceKey(itemId))
				|| name.isBlank() || unit.isBlank()) {
			throw new RestClientException("Inventory item must contain the requested _id, name and unit");
		}
		return Optional.of(new InventoryItem(itemId, name, unit));
	}

	private static boolean isMissingItem(byte[] body, String id) {
		try {
			JsonNode error = JSON.readTree(body);
			if (error == null || !error.isObject() || !error.path("statusCode").isIntegralNumber()
					|| error.path("statusCode").asLong() != 404) {
				return false;
			}
			var message = MISSING_ITEM_MESSAGE.matcher(text(error, "message"));
			return message.matches() && InventoryItem.referenceKey(id).equals(InventoryItem.referenceKey(message.group(1)));
		}
		catch (JacksonException _) {
			return false;
		}
	}

	private static String text(JsonNode object, String field) {
		JsonNode value = object.path(field);
		return value.isString() ? value.asString() : "";
	}

	private static String unsignedToken(Environment environment) {
		if (environment.matchesProfiles("local")) {
			return null;
		}
		throw new RestClientException("Configure INVENTORY_SIGNING_KEY to authenticate with Inventory");
	}
}
