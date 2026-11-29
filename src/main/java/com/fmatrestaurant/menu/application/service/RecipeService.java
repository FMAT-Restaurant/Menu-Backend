package com.fmatrestaurant.menu.application.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.fmatrestaurant.menu.application.EventPublisher;
import com.fmatrestaurant.menu.application.dto.Pages;
import com.fmatrestaurant.menu.application.exception.RecipeInUseException;
import com.fmatrestaurant.menu.application.exception.RecipeNotFoundException;
import com.fmatrestaurant.menu.application.exception.StaleRecipeException;
import com.fmatrestaurant.menu.domain.event.InventoryItemDto;
import com.fmatrestaurant.menu.domain.event.SourceEvent;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fmatrestaurant.menu.domain.model.ComponentIngredient;
import com.fmatrestaurant.menu.domain.exception.InvalidFieldException;
import com.fmatrestaurant.menu.domain.model.InventoryItem;
import com.fmatrestaurant.menu.domain.model.Recipe;
import com.fmatrestaurant.menu.domain.model.RecipeRevision;
import com.fmatrestaurant.menu.infrastructure.repository.CatalogOfferRepository;
import com.fmatrestaurant.menu.infrastructure.InventoryClient;
import com.fmatrestaurant.menu.infrastructure.repository.RecipeRepository;
import com.fmatrestaurant.menu.infrastructure.repository.RecipeRevisionRepository;

/**
 * Use cases of the recipe library (REQ-MENU-REC-001 to REQ-MENU-REC-003, REQ-MENU-REC-005). Every edition of a recipe
 * publishes a new revision and leaves the previous ones untouched.
 *
 * <p>Each write runs in a transaction and validates the whole result, so a rejected request leaves
 * no partial definition or revision. The articles of the ingredients are confirmed with Inventory,
 * which owns them (BR-MENU-018).
 */
@Service
public class RecipeService {

	private final RecipeRepository recipeRepository;

	private final RecipeRevisionRepository revisionRepository;

	private final InventoryClient inventoryClient;

	private final CatalogOfferRepository offerRepository;

	private final EventPublisher eventPublisher;

	public RecipeService(RecipeRepository recipeRepository, RecipeRevisionRepository revisionRepository,
			InventoryClient inventoryClient, CatalogOfferRepository offerRepository, EventPublisher eventPublisher) {
		this.recipeRepository = recipeRepository;
		this.revisionRepository = revisionRepository;
		this.inventoryClient = inventoryClient;
		this.offerRepository = offerRepository;
		this.eventPublisher = eventPublisher;
	}

	/** An ingredient as received: the article it references and the quantity. */
	public record IngredientData(String inventoryItemId, BigDecimal quantity) {
	}

	/**
	 * Creates a recipe in the library, at revision 1.
	 *
	 * @throws InvalidFieldException if a value is missing or invalid, there are no ingredients, or an
	 *         article does not exist
	 * @throws org.springframework.web.client.RestClientException if Inventory cannot confirm the articles
	 */
	@Transactional
	public RecipeRevision create(String name, String description, String instructions, List<IngredientData> lines) {
		Recipe recipe = new Recipe();
		RecipeRevision revision = new RecipeRevision(recipe, recipe.getCurrentRevision(), name, description,
				instructions, ingredients(lines));
		recipeRepository.save(recipe);
		var savedRevision = revisionRepository.saveAndFlush(revision);
		eventPublisher.publish(SourceEvent.created(recipe.getId(), revision.getName(), revision.getIngredients().stream()
				.map(ingredient ->
						new InventoryItemDto(ingredient.getInventoryItemId(), ingredient.getQuantity())
				).toList())
		);
		return savedRevision;
	}

	/**
	 * The current revision of every recipe, ordered by name.
	 *
	 * @param q text searched in the name and the description
	 * @param page page number, starting at 1
	 * @throws InvalidFieldException if the page or the page size are not valid
	 */
	@Transactional(readOnly = true)
	public Page<RecipeRevision> list(String q, int page, int pageSize) {
		Pages.check(page, pageSize);
		return revisionRepository.findAll(RecipeRevisionRepository.currentMatching(q),
				PageRequest.of(page - 1, pageSize, Sort.by("name", "id")));
	}

	/**
	 * @return the current revision of the recipe
	 * @throws RecipeNotFoundException if the recipe does not exist
	 */
	@Transactional(readOnly = true)
	public RecipeRevision get(UUID recipeId) {
		return current(find(recipeId));
	}

	/**
	 * The definition fixed by a reference to a recipe and one of its revisions, whether it is the
	 * current one or an earlier one.
	 *
	 * @throws RecipeNotFoundException if the recipe or the revision does not exist
	 */
	@Transactional(readOnly = true)
	public RecipeRevision getRevision(UUID recipeId, int revision) {
		return revisionRepository.findByRecipeIdAndRevision(recipeId, revision)
				.orElseThrow(() -> new RecipeNotFoundException(recipeId, revision));
	}

	/**
	 * Every revision of a recipe, oldest first (RF-REC-06). The history stays readable after the recipe is
	 * deleted (RF-REC-05.CA2, RF-REC-06.CA2).
	 *
	 * @throws RecipeNotFoundException if the recipe never existed
	 * @throws InvalidFieldException if the page or the page size are not valid
	 */
	@Transactional(readOnly = true)
	public Page<RecipeRevision> listRevisions(UUID recipeId, int page, int pageSize) {
		Pages.check(page, pageSize);
		if (!recipeRepository.existsById(recipeId)) {
			throw new RecipeNotFoundException(recipeId);
		}
		return revisionRepository.findByRecipeId(recipeId,
				PageRequest.of(page - 1, pageSize, Sort.by("revision")));
	}

	/**
	 * The version of a recipe, deleted or not, for the ETag of its history: it changes with every published
	 * revision and with the deletion.
	 *
	 * @throws RecipeNotFoundException if the recipe never existed
	 */
	@Transactional(readOnly = true)
	public long historyVersion(UUID recipeId) {
		Long version = recipeRepository.findById(recipeId).orElseThrow(() -> new RecipeNotFoundException(recipeId))
				.getVersion();
		return version == null ? 0 : version;
	}

	/**
	 * Publishes a new revision with the given changes; a {@code null} value keeps the current one.
	 * The ingredients, when sent, replace the whole list. When nothing is sent, or what is sent is
	 * what the current revision already has, no revision is published (RF-REC-04.CA3).
	 *
	 * @param expectedVersion the version of the recipe the client read
	 * @throws RecipeNotFoundException if the recipe does not exist
	 * @throws StaleRecipeException if the recipe changed since the expected version
	 * @throws InvalidFieldException if a value is invalid; nothing is published
	 * @throws org.springframework.web.client.RestClientException if Inventory cannot confirm the articles
	 */
	@Transactional
	public RecipeRevision update(UUID recipeId, long expectedVersion, String name, String description,
			String instructions, List<IngredientData> lines) {
		Recipe recipe = find(recipeId);
		long currentVersion = recipe.getVersion() == null ? 0 : recipe.getVersion();
		if (currentVersion != expectedVersion) {
			throw new StaleRecipeException(recipeId);
		}
		RecipeRevision current = current(recipe);
		if (name == null && description == null && instructions == null && lines == null) {
			return current;
		}
		RecipeRevision next = new RecipeRevision(recipe, recipe.getCurrentRevision() + 1,
				name == null ? current.getName() : name,
				description == null ? current.getDescription() : description,
				instructions == null ? current.getInstructions() : instructions,
				lines == null ? current.getIngredients().stream().map(ComponentIngredient::copy).toList()
						: ingredients(lines));
		if (next.sameContentAs(current)) {
			// An edition without changes publishes nothing (RF-REC-04.CA3).
			return current;
		}
		next.inheritAvailability(current);
		recipe.publishNextRevision();
		recipeRepository.saveAndFlush(recipe);
		var savedNext = revisionRepository.saveAndFlush(next);
		eventPublisher.publish(SourceEvent.updated(recipe.getId(), savedNext.getName(), savedNext.getIngredients().stream()
				.map(ingredient -> new InventoryItemDto(ingredient.getInventoryItemId(), ingredient.getQuantity()))
				.toList())
		);
		return savedNext;
	}

	/**
	 * Removes the current definition from the library (REQ-MENU-REC-005, BR-MENU-031), preserving
	 * every published revision. The recipe row stays locked while references are checked and until commit.
	 *
	 * @return the version after deletion, for the response ETag
	 * @throws RecipeNotFoundException if the recipe is missing or already deleted
	 * @throws StaleRecipeException if the expected version is stale
	 * @throws RecipeInUseException if any offer references any revision, regardless of status
	 */
	@Transactional
	public long delete(UUID recipeId, long expectedVersion) {
		Recipe recipe = recipeRepository.findForDeletionById(recipeId)
				.orElseThrow(() -> new RecipeNotFoundException(recipeId));
		long currentVersion = recipe.getVersion() == null ? 0 : recipe.getVersion();
		if (currentVersion != expectedVersion) {
			throw new StaleRecipeException(recipeId);
		}
		List<UUID> offerIds = offerRepository.findIdsReferencingRecipe(recipeId);
		if (!offerIds.isEmpty()) {
			throw new RecipeInUseException(offerIds);
		}
		recipe.delete();
		var revisionNumber = recipeRepository.saveAndFlush(recipe).getVersion();
		eventPublisher.publish(SourceEvent.deleted(recipe.getId()));
		return revisionNumber == null ? 0 : revisionNumber;
	}

	private Recipe find(UUID recipeId) {
		return recipeRepository.findById(recipeId).filter(recipe -> !recipe.isDeleted())
				.orElseThrow(() -> new RecipeNotFoundException(recipeId));
	}

	private RecipeRevision current(Recipe recipe) {
		return revisionRepository.findByRecipeIdAndRevision(recipe.getId(), recipe.getCurrentRevision())
				.orElseThrow(() -> new RecipeNotFoundException(recipe.getId(), recipe.getCurrentRevision()));
	}

	/**
	 * Inventory is consulted once per article in each operation. An article appears in a single line
	 * (RF-REC-02.CA5), so a repeated one is rejected before consulting it again.
	 */
	private List<ComponentIngredient> ingredients(List<IngredientData> lines) {
		if (lines == null || lines.isEmpty()) {
			throw new InvalidFieldException("/ingredients", "A recipe must have at least one ingredient");
		}
		Map<String, InventoryItem> items = new HashMap<>();
		List<ComponentIngredient> result = new ArrayList<>();
		for (int i = 0; i < lines.size(); i++) {
			IngredientData line = lines.get(i);
			try {
				if (line == null) {
					throw new InvalidFieldException("", "The ingredient is required");
				}
				if (items.containsKey(line.inventoryItemId())) {
					throw new InvalidFieldException("/inventoryItemId",
							"The inventory item " + line.inventoryItemId() + " is repeated in the recipe");
				}
				result.add(new ComponentIngredient(inventoryItem(line.inventoryItemId(), items), line.quantity()));
			}
			catch (InvalidFieldException e) {
				throw e.prefixed("/ingredients/" + i);
			}
		}
		return result;
	}

	private InventoryItem inventoryItem(String id, Map<String, InventoryItem> items) {
		if (id == null || id.isBlank()) {
			throw new InvalidFieldException("/inventoryItemId", "The inventory item id is required");
		}
		return items.computeIfAbsent(id, key -> inventoryClient.find(key).orElseThrow(
				() -> new InvalidFieldException("/inventoryItemId", "The inventory item " + key + " does not exist")));
	}

}
