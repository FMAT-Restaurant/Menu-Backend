package com.fmatrestaurant.menu.domain.model;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Inventory article as the Inventory service returned it (BR-MENU-018).
 * The id and its original spelling are preserved for storage and API responses.
 */
public record InventoryItem(String id, String name, String unit) {
	private static final Pattern OBJECT_ID = Pattern.compile("[0-9a-fA-F]{24}");

	/** ObjectId comparisons ignore case. Other identifiers keep their exact spelling. */
	public static String referenceKey(String id) {
		return OBJECT_ID.matcher(id).matches() ? id.toLowerCase(Locale.ROOT) : id;
	}
}
