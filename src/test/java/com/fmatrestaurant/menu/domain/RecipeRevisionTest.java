package com.fmatrestaurant.menu.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.List;

import com.fmatrestaurant.menu.domain.exception.InvalidFieldException;
import com.fmatrestaurant.menu.domain.model.ComponentIngredient;
import com.fmatrestaurant.menu.domain.model.InventoryItem;
import com.fmatrestaurant.menu.domain.model.Recipe;
import com.fmatrestaurant.menu.domain.model.RecipeRevision;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RecipeRevisionTest {

	private final Recipe recipe = new Recipe();

	private static List<ComponentIngredient> ingredients() {
		String item = "INV-beef-001";
		return List.of(new ComponentIngredient(new InventoryItem(item, "Beef patty", "unit"), BigDecimal.TWO));
	}

	private RecipeRevision revision(String name, String description, String instructions,
									List<ComponentIngredient> ingredients) {
		return new RecipeRevision(recipe, 1, name, description, instructions, ingredients);
	}

	@Test
	void keepsTheTextsTheIngredientsAndTheRevision() {
		RecipeRevision revision = new RecipeRevision(recipe, 3, "Burger", "Classic", "Grill and serve", ingredients());

		assertEquals(recipe, revision.getRecipe());
		assertEquals(3, revision.getRevision());
		assertEquals("Burger", revision.getName());
		assertEquals("Classic", revision.getDescription());
		assertEquals("Grill and serve", revision.getInstructions());
		assertEquals(1, revision.getIngredients().size());
	}

	@Test
	void stripsTheTexts() {
		RecipeRevision revision = revision(" Burger ", " Classic ", " Grill ", ingredients());

		assertEquals("Burger", revision.getName());
		assertEquals("Classic", revision.getDescription());
		assertEquals("Grill", revision.getInstructions());
	}

	@Test
	void rejectsAMissingOrBlankText() {
		assertEquals("/name", assertThrows(InvalidFieldException.class,
				() -> revision(" ", "Classic", "Grill", ingredients())).getPath());
		assertEquals("/description", assertThrows(InvalidFieldException.class,
				() -> revision("Burger", null, "Grill", ingredients())).getPath());
		assertEquals("/instructions", assertThrows(InvalidFieldException.class,
				() -> revision("Burger", "Classic", "", ingredients())).getPath());
	}

	@Test
	void rejectsATooLongNameOrDescription() {
		String name = "n".repeat(RecipeRevision.NAME_MAX_LENGTH + 1);
		String description = "d".repeat(RecipeRevision.DESCRIPTION_MAX_LENGTH + 1);

		assertEquals("/name", assertThrows(InvalidFieldException.class,
				() -> revision(name, "Classic", "Grill", ingredients())).getPath());
		assertEquals("/description", assertThrows(InvalidFieldException.class,
				() -> revision("Burger", description, "Grill", ingredients())).getPath());
	}

	@Test
	void acceptsLongInstructions() {
		String instructions = "step ".repeat(5000);

		RecipeRevision revision = revision("Burger", "Classic", instructions, ingredients());

		assertEquals(instructions.strip(), revision.getInstructions());
	}

	@Test
	void rejectsARecipeWithoutIngredients() {
		assertEquals("/ingredients", assertThrows(InvalidFieldException.class,
				() -> revision("Burger", "Classic", "Grill", null)).getPath());
		assertEquals("/ingredients", assertThrows(InvalidFieldException.class,
				() -> revision("Burger", "Classic", "Grill", List.of())).getPath());
	}

	@Test
	void theIngredientsCannotBeChangedFromOutside() {
		RecipeRevision revision = revision("Burger", "Classic", "Grill", ingredients());
		List<ComponentIngredient> exposed = revision.getIngredients();
		ComponentIngredient other = ingredients().getFirst();

		assertThrows(UnsupportedOperationException.class, () -> exposed.add(other));
	}

	@Test
	@DisplayName("RF-REC-04.CA3: dos revisiones con los mismos textos y líneas tienen el mismo contenido")
	void sameContentIgnoresTheNumberAndTheNamesOfInventory() {
		RecipeRevision current = revision("Burger", "Classic", "Grill", ingredients());
		RecipeRevision next = new RecipeRevision(recipe, 2, " Burger ", "Classic", "Grill",
				List.of(new ComponentIngredient(new InventoryItem("INV-beef-001", "Renamed", "unit"),
						new BigDecimal("2.00"))));

		assertTrue(next.sameContentAs(current));
		assertTrue(current.sameContentAs(current));
	}

	@Test
	@DisplayName("RF-REC-04.CA1: cambiar un texto o una línea es contenido distinto")
	void anyChangeIsADifferentContent() {
		RecipeRevision current = revision("Burger", "Classic", "Grill", ingredients());
		ComponentIngredient bun = new ComponentIngredient(new InventoryItem("INV-bun-001", "Bun", "unit"),
				BigDecimal.ONE);
		ComponentIngredient beef = ingredients().getFirst();

		assertFalse(revision("Other", "Classic", "Grill", ingredients()).sameContentAs(current));
		assertFalse(revision("Burger", "Other", "Grill", ingredients()).sameContentAs(current));
		assertFalse(revision("Burger", "Classic", "Other", ingredients()).sameContentAs(current));
		assertFalse(revision("Burger", "Classic", "Grill", List.of(beef, bun)).sameContentAs(current));
		assertFalse(revision("Burger", "Classic", "Grill", List.of(bun)).sameContentAs(current));
		assertFalse(revision("Burger", "Classic", "Grill", List.of(new ComponentIngredient(
				new InventoryItem("INV-beef-001", "Beef patty", "unit"), BigDecimal.TEN))).sameContentAs(current));
		// The order of the lines counts.
		assertFalse(revision("Burger", "Classic", "Grill", List.of(bun, beef))
				.sameContentAs(revision("Burger", "Classic", "Grill", List.of(beef, bun))));
	}
}
