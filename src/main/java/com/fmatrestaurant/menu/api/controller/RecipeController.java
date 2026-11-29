package com.fmatrestaurant.menu.api.controller;

import com.fmatrestaurant.menu.api.MenuApi;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.fmatrestaurant.menu.api.Revisions;
import com.fmatrestaurant.menu.api.dto.DataResponse;
import com.fmatrestaurant.menu.api.dto.PageMeta;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

import com.fmatrestaurant.menu.application.service.RecipeService;
import com.fmatrestaurant.menu.application.service.RecipeService.IngredientData;
import com.fmatrestaurant.menu.domain.model.ComponentIngredient;
import com.fmatrestaurant.menu.domain.model.RecipeRevision;

/**
 * HTTP operations for the recipe library. Business rules and persistence live in {@link RecipeService}.
 *
 * <p>The ETag is the version of the recipe and changes with every published revision; it is not the
 * revision number, which the responses report separately.
 */
@MenuApi("/menu/recipes")
public class RecipeController {

	private final RecipeService recipeService;

	public RecipeController(RecipeService recipeService) {
		this.recipeService = recipeService;
	}

	@PostMapping
	public ResponseEntity<DataResponse<RecipeDetail>> create(@RequestBody RecipeRequest request) {
		RecipeRevision recipe = recipeService.create(request.name(), request.description(), request.instructions(),
				ingredients(request.ingredients()));
		return ResponseEntity.status(HttpStatus.CREATED).eTag(etag(recipe))
				.body(new DataResponse<>(RecipeDetail.of(recipe)));
	}

	@GetMapping
	public RecipeListResponse list(@RequestParam(required = false) String q,
			@RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "12") int pageSize) {
		Page<RecipeRevision> recipes = recipeService.list(q, page, pageSize);
		return new RecipeListResponse(recipes.getContent().stream().map(RecipeSummary::of).toList(),
				new PageMeta(page, pageSize, recipes.getTotalElements(), recipes.getTotalPages()));
	}

	@GetMapping("/{recipeId}")
	public ResponseEntity<DataResponse<RecipeDetail>> get(@PathVariable UUID recipeId) {
		RecipeRevision recipe = recipeService.get(recipeId);
		return ResponseEntity.ok().eTag(etag(recipe)).body(new DataResponse<>(RecipeDetail.of(recipe)));
	}

	/**
	 * Publishes a new revision. A field that is missing, or {@code null}, keeps its current value;
	 * the ingredients, when sent, replace the whole list.
	 */
	@PatchMapping("/{recipeId}")
	public ResponseEntity<DataResponse<RecipeDetail>> update(@PathVariable UUID recipeId,
			@RequestHeader(HttpHeaders.IF_MATCH) String ifMatch, @RequestBody RecipeRequest request) {
		RecipeRevision recipe = recipeService.update(recipeId, Revisions.strongVersion(ifMatch), request.name(),
				request.description(), request.instructions(),
				request.ingredients() == null ? null : ingredients(request.ingredients()));
		return ResponseEntity.ok().eTag(etag(recipe)).body(new DataResponse<>(RecipeDetail.of(recipe)));
	}

	/**
	 * The history of the recipe, oldest revision first (RF-REC-06.CA1), also after its deletion (RF-REC-06.CA2).
	 * The ETag follows the version of the recipe, which changes with every published revision and with the
	 * deletion, so a conditional GET answers 304 while the history is the same.
	 */
	@GetMapping("/{recipeId}/revisions")
	public ResponseEntity<RecipeRevisionListResponse> listRevisions(@PathVariable UUID recipeId,
			@RequestParam(defaultValue = "1") int page, @RequestParam(defaultValue = "12") int pageSize) {
		Page<RecipeRevision> revisions = recipeService.listRevisions(recipeId, page, pageSize);
		return ResponseEntity.ok().eTag("\"revisions-" + recipeService.historyVersion(recipeId) + "\"")
				.body(new RecipeRevisionListResponse(revisions.getContent().stream().map(RecipeRevisionData::of).toList(),
						new PageMeta(page, pageSize, revisions.getTotalElements(), revisions.getTotalPages())));
	}

	/**
	 * One revision of the recipe, also after its deletion (RF-REC-06.CA2). A revision never changes
	 * (RF-REC-05.CA1), so its ETag is its number.
	 */
	@GetMapping("/{recipeId}/revisions/{revision}")
	public ResponseEntity<DataResponse<RecipeRevisionData>> getRevision(@PathVariable UUID recipeId,
			@PathVariable int revision) {
		RecipeRevision found = recipeService.getRevision(recipeId, revision);
		return ResponseEntity.ok().eTag("\"revision-" + found.getRevision() + "\"")
				.body(new DataResponse<>(RecipeRevisionData.of(found)));
	}

	/** Removes an unused recipe from the library, preserving its published revisions. */
	@DeleteMapping("/{recipeId}")
	public ResponseEntity<Void> delete(@PathVariable UUID recipeId,
			@RequestHeader(HttpHeaders.IF_MATCH) String ifMatch) {
		recipeService.delete(recipeId, Revisions.strongVersion(ifMatch));
		return ResponseEntity.noContent().build();
	}

	private static List<IngredientData> ingredients(List<IngredientRequest> ingredients) {
		if (ingredients == null) {
			return List.of();
		}
		return ingredients.stream()
				.map(line -> line == null ? null : new IngredientData(line.inventoryItemId(), line.quantity()))
				.toList();
	}

	/** Strong, as the contract requires for If-Match. */
	private static String etag(RecipeRevision recipe) {
		return Revisions.strong(recipe.getRecipe().getVersion() == null ? 0 : recipe.getRecipe().getVersion());
	}

	/** Body of POST and PATCH; on PATCH, a missing value keeps the current one, and so does {@code null}. */
	public record RecipeRequest(String name, String description, String instructions,
			List<IngredientRequest> ingredients) {
	}

	/** An ingredient as sent: the article, which Inventory confirms, and the quantity. */
	public record IngredientRequest(String inventoryItemId, BigDecimal quantity) {
	}

	public record InventoryItemData(String id, String name, String unit) {
	}

	public record IngredientLine(String inventoryItemId, BigDecimal quantity, InventoryItemData inventoryItem) {

		static IngredientLine of(ComponentIngredient ingredient) {
			return new IngredientLine(ingredient.getInventoryItemId(), ingredient.getQuantity(),
					new InventoryItemData(ingredient.getInventoryItemId(), ingredient.getItemName(),
							ingredient.getUnit()));
		}

	}

	public record RecipeSummary(UUID id, int revision, String name, String description,
			List<IngredientLine> ingredients) {

		static RecipeSummary of(RecipeRevision recipe) {
			return new RecipeSummary(recipe.getRecipe().getId(), recipe.getRevision(), recipe.getName(),
					recipe.getDescription(), recipe.getIngredients().stream().map(IngredientLine::of).toList());
		}

	}

	public record RecipeDetail(UUID id, int revision, String name, String description, String instructions,
			List<IngredientLine> ingredients) {

		static RecipeDetail of(RecipeRevision recipe) {
			return new RecipeDetail(recipe.getRecipe().getId(), recipe.getRevision(), recipe.getName(),
					recipe.getDescription(), recipe.getInstructions(),
					recipe.getIngredients().stream().map(IngredientLine::of).toList());
		}
	}

	public record RecipeListResponse(List<RecipeSummary> data, PageMeta meta) {
	}

	/** A revision of the history, as it was published (schema {@code RecipeRevision}). */
	public record RecipeRevisionData(UUID recipeId, int revision, String name, String description,
			String instructions, List<IngredientLine> ingredients) {

		static RecipeRevisionData of(RecipeRevision revision) {
			return new RecipeRevisionData(revision.getRecipe().getId(), revision.getRevision(), revision.getName(),
					revision.getDescription(), revision.getInstructions(),
					revision.getIngredients().stream().map(IngredientLine::of).toList());
		}

	}

	public record RecipeRevisionListResponse(List<RecipeRevisionData> data, PageMeta meta) {
	}

}
