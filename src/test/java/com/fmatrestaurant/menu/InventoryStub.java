package com.fmatrestaurant.menu;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;

import org.springframework.test.context.DynamicPropertyRegistry;

import com.fmatrestaurant.menu.domain.model.InventoryItem;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.json.JsonMapper;

/**
 * HTTP stub for the Inventory detail route, including the NestJS error format and recorded requests.
 */
public final class InventoryStub {

	/** One server for every suite; each test resets it. */
	public static final InventoryStub INSTANCE = new InventoryStub();

	/** A slow answer waits until the next {@link #reset()}, so it always exceeds this timeout. */
	private static final String TIMEOUT = "1s";
	private static final JsonMapper JSON = JsonMapper.builder().build();

	private final HttpServer server;

	private final List<InventoryItem> items = new CopyOnWriteArrayList<>();

	private final List<String> requests = new CopyOnWriteArrayList<>();

	private volatile int failureStatus;

	private volatile String failureBody;

	private volatile String lastAuthorization;

	/** Open (count 0) while requests are answered right away; {@link #answerSlowly()} closes it. */
	private volatile CountDownLatch slowAnswers = new CountDownLatch(0);

	private InventoryStub() {
		try {
			server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		server.createContext("/", this::handle);
		// A slow answer must not hold back the requests of the next test.
		server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		server.start();
	}

	/** Points the Inventory client of the application to this server. */
	public static void register(DynamicPropertyRegistry registry) {
		registry.add("menu.inventory.base-url",
				INSTANCE::baseUrl);
		registry.add("menu.inventory.timeout", () -> TIMEOUT);
		registry.add("menu.inventory.signing-key", () -> "inventory-test-key-abcdefghijklmnopqrstuvwxyz");
	}

	public String baseUrl() {
		return "http://localhost:" + server.getAddress().getPort();
	}

	/** No articles, no recorded requests and normal answers. */
	public void reset() {
		items.clear();
		requests.clear();
		failureStatus = 0;
		lastAuthorization = null;
		// Also releases the slow answers still waiting, so they do not outlive their test.
		slowAnswers.countDown();
	}

	public InventoryItem add(String name, String unit) {
		return add(new InventoryItem(UUID.randomUUID().toString().replace("-", "").substring(0, 24), name, unit));
	}

	public InventoryItem add(InventoryItem item) {
		items.add(item);
		return item;
	}

	/** Every following request for an article ({@code /items/{id}}) is answered with this status and body. */
	public void fail(int status, String body) {
		failureStatus = status;
		failureBody = body;
	}

	public String lastAuthorization() {
		return lastAuthorization;
	}

	/** Every following request waits until the next {@link #reset()}, after the timeout of the client. */
	public void answerSlowly() {
		slowAnswers = new CountDownLatch(1);
	}

	/** Method, path and query of each request received, in order. */
	public List<String> requests() {
		return List.copyOf(requests);
	}

	public void clearRequests() {
		requests.clear();
	}

	private void handle(HttpExchange exchange) throws IOException {
		lastAuthorization = exchange.getRequestHeaders().getFirst("Authorization");
		String query = exchange.getRequestURI().getRawQuery();
		requests.add(exchange.getRequestMethod() + " " + exchange.getRequestURI().getPath()
				+ (query == null ? "" : "?" + query));
		try {
			slowAnswers.await();
		} catch (InterruptedException _) {
			Thread.currentThread().interrupt();
		}
		String path = exchange.getRequestURI().getPath().replaceFirst("^/api/v1/inventory/", "/");
		String itemPrefix = "/items/";
		if (!"GET".equals(exchange.getRequestMethod()) || !path.startsWith(itemPrefix)) {
			send(exchange, 404, "{\"statusCode\":404,\"message\":\"Endpoint not modeled\"}");
			return;
		}
		if (failureStatus != 0) {
			send(exchange, failureStatus, failureBody);
			return;
		}
		String id = path.substring(itemPrefix.length());
		InventoryItem item = items.stream().filter(candidate -> id.equals(candidate.id())
				|| (id.matches("[0-9a-fA-F]{24}") && id.equalsIgnoreCase(candidate.id())))
				.findFirst().orElse(null);
		if (item == null) {
			send(exchange, 404, JSON.writeValueAsString(Map.of("statusCode", 404,
					"message", "Item con id '" + id + "' no encontrado", "error", "Not Found")));
		} else {
			send(exchange, 200, JSON.writeValueAsString(Map.of("_id", item.id(), "name", item.name(),
					"unit", item.unit(), "availableStock", 20, "status", "OPTIMO")));
		}
	}

	private static void send(HttpExchange exchange, int status, String body) throws IOException {
		byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().set("Content-Type", "application/json");
		exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
		if (bytes.length > 0) {
			exchange.getResponseBody().write(bytes);
		}
		exchange.close();
	}

}
