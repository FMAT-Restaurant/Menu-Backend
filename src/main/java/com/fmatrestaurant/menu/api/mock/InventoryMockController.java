package com.fmatrestaurant.menu.api.mock;

import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.context.annotation.Profile;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Local implementation of the external Inventory catalog routes. */
@Profile("local")
@RestController
public class InventoryMockController {

	private static final List<Article> ITEMS = List.of(
			new Article("665f1a2b3c4d5e6f7a8b9c01", "Carne de res", "kg"),
			new Article("665f1a2b3c4d5e6f7a8b9c02", "Pollo", "kg"),
			new Article("665f1a2b3c4d5e6f7a8b9c03", "Carne de cerdo", "kg"),
			new Article("665f1a2b3c4d5e6f7a8b9c04", "Arroz", "kg"),
			new Article("665f1a2b3c4d5e6f7a8b9c05", "Frijol", "kg"),
			new Article("665f1a2b3c4d5e6f7a8b9c06", "Tomate", "kg"),
			new Article("665f1a2b3c4d5e6f7a8b9c07", "Cebolla", "kg"),
			new Article("665f1a2b3c4d5e6f7a8b9c08", "Queso", "kg"),
			new Article("665f1a2b3c4d5e6f7a8b9c09", "Leche", "L"),
			new Article("665f1a2b3c4d5e6f7a8b9c10", "Huevo", "unit"));

	@GetMapping({"/api/v1/items", "/items"})
	public ArticlePage list(@RequestParam(required = false) String q, @RequestParam(required = false) String page,
			@RequestParam(required = false) String limit) {
		int requestedPage = page == null ? 1 : parsePositiveInt(page);
		int pageSize = limit == null ? 20 : parsePositiveInt(limit);
		if (pageSize > 100) {
			throw new NumberFormatException();
		}
		String query = q == null ? "" : q.strip().toLowerCase(Locale.ROOT);
		List<Article> matches = ITEMS.stream().filter(item -> item.name().toLowerCase(Locale.ROOT).contains(query))
				.toList();
		int total = matches.size();
		int totalPages = Math.max(1, Math.ceilDiv(total, pageSize));
		int currentPage = Math.min(requestedPage, totalPages);
		int start = (currentPage - 1) * pageSize;
		return new ArticlePage(matches.subList(start, Math.min(start + pageSize, total)), total, currentPage,
				pageSize, totalPages);
	}

	@GetMapping({"/api/v1/items/{id}", "/items/{id}"})
	public ResponseEntity<Map<String, Object>> get(@PathVariable String id) {
		for (Article item : ITEMS) {
			if (item._id().equalsIgnoreCase(id)) {
				return ResponseEntity.ok(Map.of("_id", item._id(), "name", item.name(), "unit", item.unit(),
						"isActive", true, "availableStock", 0, "status", "CRITICO"));
			}
		}
		return ResponseEntity.status(404).body(Map.of("statusCode", 404,
				"message", "Item con id '" + id + "' no encontrado", "error", "Not Found"));
	}

	@ExceptionHandler(NumberFormatException.class)
	ResponseEntity<Map<String, Object>> invalidPagination() {
		return ResponseEntity.badRequest().body(Map.of("statusCode", 400, "message", "Invalid page or limit",
				"error", "Bad Request"));
	}

	private static int parsePositiveInt(String value) {
		if (!value.matches("[0-9]+")) {
			throw new NumberFormatException();
		}
		int number = Integer.parseInt(value);
		if (number == 0) {
			throw new NumberFormatException();
		}
		return number;
	}

	public record Article(String _id, String name, String unit) {
	}

	public record ArticlePage(List<Article> items, int total, int page, int limit, int totalPages) {
	}
}
