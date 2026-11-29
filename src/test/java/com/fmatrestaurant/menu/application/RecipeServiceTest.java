package com.fmatrestaurant.menu.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.fmatrestaurant.menu.application.exception.RecipeNotFoundException;
import com.fmatrestaurant.menu.application.exception.StaleRecipeException;
import com.fmatrestaurant.menu.application.service.RecipeService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestClientException;

import com.fmatrestaurant.menu.application.service.RecipeService.IngredientData;
import com.fmatrestaurant.menu.domain.model.ComponentIngredient;
import com.fmatrestaurant.menu.domain.exception.InvalidFieldException;
import com.fmatrestaurant.menu.domain.model.InventoryItem;
import com.fmatrestaurant.menu.domain.model.Recipe;
import com.fmatrestaurant.menu.domain.model.RecipeRevision;
import com.fmatrestaurant.menu.infrastructure.InventoryClient;
import com.fmatrestaurant.menu.infrastructure.repository.CatalogOfferRepository;
import com.fmatrestaurant.menu.infrastructure.repository.RecipeRepository;
import com.fmatrestaurant.menu.infrastructure.repository.RecipeRevisionRepository;

class RecipeServiceTest {

	private static final UUID RECIPE_ID = UUID.randomUUID();

	private static final String BEEF = "INV-beef-001";

	private static final String BUN = "INV-bun-001";

	private static final long VERSION = 3;

	private RecipeRepository recipeRepository;

	private RecipeRevisionRepository revisionRepository;

	private InventoryClient inventoryClient;

	private RecipeService service;

	@BeforeEach
	void setUp() {
		recipeRepository = mock(RecipeRepository.class);
		revisionRepository = mock(RecipeRevisionRepository.class);
		inventoryClient = mock(InventoryClient.class);
		service = new RecipeService(recipeRepository, revisionRepository, inventoryClient,
				mock(CatalogOfferRepository.class), mock(EventPublisher.class));
		when(inventoryClient.find(BEEF)).thenReturn(Optional.of(inventoryItem(BEEF)));
		when(inventoryClient.find(BUN)).thenReturn(Optional.of(inventoryItem(BUN)));
		// JPA generates the UUID when persisting; a mocked repository has to do the same for the event.
		when(recipeRepository.save(any(Recipe.class))).thenAnswer(invocation -> withGeneratedId(invocation.getArgument(0)));
		when(recipeRepository.saveAndFlush(any(Recipe.class)))
				.thenAnswer(invocation -> withGeneratedId(invocation.getArgument(0)));
		when(revisionRepository.saveAndFlush(any(RecipeRevision.class)))
				.thenAnswer(invocation -> invocation.getArgument(0));
	}

	private static Recipe withGeneratedId(Recipe recipe) {
		if (recipe.getId() == null) {
			ReflectionTestUtils.setField(recipe, "id", UUID.randomUUID());
		}
		return recipe;
	}

	@Test
	void createsTheRecipeAtRevisionOne() {
		RecipeRevision created = service.create("Burger", "Classic", "Grill and serve", List.of(ingredient(BEEF, "2")));

		assertEquals(1, created.getRevision());
		assertEquals("Burger", created.getName());
		assertEquals("Classic", created.getDescription());
		assertEquals("Grill and serve", created.getInstructions());
		assertEquals(1, created.getIngredients().size());
		assertEquals(1, created.getRecipe().getCurrentRevision());
		verify(recipeRepository).save(created.getRecipe());
		verify(revisionRepository).saveAndFlush(created);
	}

	@Test
	void createRejectsMissingIngredientsWithoutSaving() {
		InvalidFieldException none = assertThrows(InvalidFieldException.class,
				() -> service.create("Burger", "Classic", "Grill", null));
		InvalidFieldException empty = assertThrows(InvalidFieldException.class,
				() -> service.create("Burger", "Classic", "Grill", List.of()));

		assertEquals("/ingredients", none.getPath());
		assertEquals("/ingredients", empty.getPath());
		verify(recipeRepository, never()).save(any(Recipe.class));
	}

	@Test
	void createPrefixesTheViolationsOfAnIngredientWithItsPosition() {
		InvalidFieldException exception = assertThrows(InvalidFieldException.class,
				() -> service.create("Burger", "Classic", "Grill", List.of(ingredient(BEEF, "2"), ingredient(BUN, "0"))));

		assertEquals("/ingredients/1/quantity", exception.getPath());
		verify(recipeRepository, never()).save(any(Recipe.class));
	}

	@Test
	void createRejectsAMissingIngredient() {
		List<IngredientData> lines = new ArrayList<>();
		lines.add(null);

		InvalidFieldException exception = assertThrows(InvalidFieldException.class,
				() -> service.create("Burger", "Classic", "Grill", lines));

		assertEquals("/ingredients/0", exception.getPath());
	}

	@Test
	void createRejectsInvalidTextsWithoutSaving() {
		InvalidFieldException exception = assertThrows(InvalidFieldException.class,
				() -> service.create(" ", "Classic", "Grill", List.of(ingredient(BEEF, "2"))));

		assertEquals("/name", exception.getPath());
		verify(recipeRepository, never()).save(any(Recipe.class));
		verify(revisionRepository, never()).saveAndFlush(any(RecipeRevision.class));
	}

	@Test
	void createRejectsAnArticleThatDoesNotExistInInventory() {
		String unknown = "unknown-item";
		when(inventoryClient.find(unknown)).thenReturn(Optional.empty());

		InvalidFieldException exception = assertThrows(InvalidFieldException.class,
				() -> service.create("Burger", "Classic", "Grill", List.of(ingredient(BEEF, "2"), ingredient(unknown, "1"))));

		assertEquals("/ingredients/1/inventoryItemId", exception.getPath());
		verify(recipeRepository, never()).save(any(Recipe.class));
	}

	@Test
	void createRejectsAMissingArticleId() {
		InvalidFieldException exception = assertThrows(InvalidFieldException.class,
				() -> service.create("Burger", "Classic", "Grill", List.of(new IngredientData(null, BigDecimal.ONE))));

		assertEquals("/ingredients/0/inventoryItemId", exception.getPath());
	}

	@Test
	void createSavesNothingWhenInventoryCannotConfirmTheArticles() {
		when(inventoryClient.find(BEEF)).thenThrow(new RestClientException("Inventory is down"));

		assertThrows(RestClientException.class,
				() -> service.create("Burger", "Classic", "Grill", List.of(ingredient(BEEF, "2"))));

		verify(recipeRepository, never()).save(any(Recipe.class));
		verify(revisionRepository, never()).saveAndFlush(any(RecipeRevision.class));
	}

	@Test
	void aRepeatedArticleIsRejectedWithoutConsultingInventoryAgain() {
		List<IngredientData> lines = List.of(ingredient(BEEF, "2"), ingredient(BEEF, "3"));

		InvalidFieldException error = assertThrows(InvalidFieldException.class,
				() -> service.create("Burger", "Classic", "Grill", lines));

		assertEquals("/ingredients/1/inventoryItemId", error.getPath());
		verify(inventoryClient, times(1)).find(BEEF);
	}

	@Test
	void updateDoesNotConsultInventoryWhenTheIngredientsAreNotSent() {
		existing(1);

		service.update(RECIPE_ID, VERSION, "Better burger", null, null, null);

		verify(inventoryClient, never()).find(any(String.class));
	}

	@Test
	void listChecksThePagination() {
		assertEquals("page", assertThrows(InvalidFieldException.class, () -> service.list(null, 0, 12)).getPath());
		assertEquals("pageSize", assertThrows(InvalidFieldException.class, () -> service.list(null, 1, 0)).getPath());
	}

	@Test
	@SuppressWarnings("unchecked")
	void listAsksForTheRequestedPageOrderedByName() {
		RecipeRevision revision = new RecipeRevision(new Recipe(), 1, "Burger", "Classic", "Grill",
				List.of(ingredient()));
		Page<RecipeRevision> page = new PageImpl<>(List.of(revision));
		when(revisionRepository.findAll(any(Specification.class), any(Pageable.class))).thenReturn(page);

		Page<RecipeRevision> result = service.list("burger", 2, 5);

		assertSame(page, result);
		ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
		verify(revisionRepository).findAll(any(Specification.class), pageable.capture());
		assertEquals(1, pageable.getValue().getPageNumber());
		assertEquals(5, pageable.getValue().getPageSize());
        assertNotNull(pageable.getValue().getSort().getOrderFor("name"));
        assertNotNull(pageable.getValue().getSort().getOrderFor("id"));
	}

	@Test
	void getReturnsTheCurrentRevision() {
		RecipeRevision current = existing(2);

		assertSame(current, service.get(RECIPE_ID));
	}

	@Test
	void getFailsWhenTheRecipeDoesNotExist() {
		when(recipeRepository.findById(RECIPE_ID)).thenReturn(Optional.empty());

		assertThrows(RecipeNotFoundException.class, () -> service.get(RECIPE_ID));
	}

	@Test
	void getRevisionReturnsAnEarlierRevision() {
		RecipeRevision first = new RecipeRevision(new Recipe(), 1, "Old burger", "Classic", "Grill",
				List.of(ingredient()));
		when(revisionRepository.findByRecipeIdAndRevision(RECIPE_ID, 1)).thenReturn(Optional.of(first));

		assertSame(first, service.getRevision(RECIPE_ID, 1));
	}

	@Test
	void getRevisionFailsWhenTheRevisionDoesNotExist() {
		when(revisionRepository.findByRecipeIdAndRevision(RECIPE_ID, 9)).thenReturn(Optional.empty());

		RecipeNotFoundException exception = assertThrows(RecipeNotFoundException.class,
				() -> service.getRevision(RECIPE_ID, 9));

		assertEquals("Recipe " + RECIPE_ID + " has no revision 9", exception.getMessage());
	}

	@Test
	void updateFailsWhenTheRecipeDoesNotExist() {
		when(recipeRepository.findById(RECIPE_ID)).thenReturn(Optional.empty());

		assertThrows(RecipeNotFoundException.class,
				() -> service.update(RECIPE_ID, VERSION, "Burger", null, null, null));
	}

	@Test
	void updateRejectsAStaleVersionWithoutPublishing() {
		existing(1);

		assertThrows(StaleRecipeException.class,
				() -> service.update(RECIPE_ID, VERSION + 1, "Better burger", null, null, null));

		verify(recipeRepository, never()).saveAndFlush(any(Recipe.class));
		verify(revisionRepository, never()).saveAndFlush(any(RecipeRevision.class));
	}

	@Test
	void updateWithoutChangesPublishesNothing() {
		RecipeRevision current = existing(1);

		RecipeRevision result = service.update(RECIPE_ID, VERSION, null, null, null, null);

		assertSame(current, result);
		verify(recipeRepository, never()).saveAndFlush(any(Recipe.class));
		verify(revisionRepository, never()).saveAndFlush(any(RecipeRevision.class));
	}

	@Test
	void updatePublishesTheNextRevisionKeepingWhatWasNotSent() {
		RecipeRevision current = existing(1);

		RecipeRevision next = service.update(RECIPE_ID, VERSION, "Better burger", null, null, null);

		assertEquals(2, next.getRevision());
		assertEquals(2, next.getRecipe().getCurrentRevision());
		assertEquals("Better burger", next.getName());
		assertEquals(current.getDescription(), next.getDescription());
		assertEquals(current.getInstructions(), next.getInstructions());
		assertEquals(1, next.getIngredients().size());
		assertNotSame(current.getIngredients().getFirst(), next.getIngredients().getFirst());
		assertEquals(current.getIngredients().getFirst().getInventoryItemId(),
				next.getIngredients().getFirst().getInventoryItemId());
		assertEquals("Burger", current.getName());
		verify(recipeRepository).saveAndFlush(next.getRecipe());
		verify(revisionRepository).saveAndFlush(next);
	}

	@Test
	void updateReplacesTheIngredientsWhenTheyAreSent() {
		existing(1);

		RecipeRevision next = service.update(RECIPE_ID, VERSION, null, "Updated", "Grill longer",
				List.of(ingredient(BUN, "1")));

		assertEquals("Updated", next.getDescription());
		assertEquals("Grill longer", next.getInstructions());
		assertEquals(1, next.getIngredients().size());
		assertEquals(BUN, next.getIngredients().getFirst().getInventoryItemId());
	}

	@Test
	void updateRejectsInvalidIngredientsWithoutPublishing() {
		RecipeRevision current = existing(1);

		assertEquals("/ingredients", assertThrows(InvalidFieldException.class,
				() -> service.update(RECIPE_ID, VERSION, null, null, null, List.of())).getPath());
		assertEquals("/ingredients/0/quantity", assertThrows(InvalidFieldException.class,
				() -> service.update(RECIPE_ID, VERSION, null, null, null, List.of(ingredient(BUN, "-1")))).getPath());

		assertEquals(1, current.getRecipe().getCurrentRevision());
		verify(recipeRepository, never()).saveAndFlush(any(Recipe.class));
		verify(revisionRepository, never()).saveAndFlush(any(RecipeRevision.class));
	}

	@Test
	void updateRejectsInvalidTextsWithoutPublishing() {
		RecipeRevision current = existing(1);

		InvalidFieldException exception = assertThrows(InvalidFieldException.class,
				() -> service.update(RECIPE_ID, VERSION, " ", null, null, null));

		assertEquals("/name", exception.getPath());
		assertEquals(1, current.getRecipe().getCurrentRevision());
		verify(revisionRepository, never()).saveAndFlush(any(RecipeRevision.class));
	}

	@Test
	@DisplayName("RF-REC-04.CA3: una edición con los mismos datos no publica una revisión")
	void updateWithTheSameValuesPublishesNothing() {
		RecipeRevision current = existing(1);

		RecipeRevision result = service.update(RECIPE_ID, VERSION, "Burger", " Classic ", "Grill and serve",
				List.of(ingredient(BEEF, "2.0")));

		assertSame(current, result);
		assertEquals(1, current.getRecipe().getCurrentRevision());
		verify(recipeRepository, never()).saveAndFlush(any(Recipe.class));
		verify(revisionRepository, never()).saveAndFlush(any(RecipeRevision.class));
	}

	@Test
	@DisplayName("RF-REC-04.CA1: cambiar solo la cantidad de una línea publica la revisión siguiente")
	void updateWithAnotherQuantityPublishes() {
		existing(1);

		RecipeRevision next = service.update(RECIPE_ID, VERSION, "Burger", "Classic", "Grill and serve",
				List.of(ingredient(BEEF, "3")));

		assertEquals(2, next.getRevision());
		verify(revisionRepository).saveAndFlush(next);
	}

	@Test
	@DisplayName("RF-REC-06: el historial se pide paginado y ordenado por número de revisión")
	void listRevisionsPagesTheHistoryInOrder() {
		RecipeRevision current = existing(1);
		when(recipeRepository.existsById(RECIPE_ID)).thenReturn(true);
		when(revisionRepository.findByRecipeId(eq(RECIPE_ID), any(Pageable.class)))
				.thenReturn(new PageImpl<>(List.of(current)));

		Page<RecipeRevision> page = service.listRevisions(RECIPE_ID, 2, 5);

		assertEquals(List.of(current), page.getContent());
		ArgumentCaptor<Pageable> request = ArgumentCaptor.forClass(Pageable.class);
		verify(revisionRepository).findByRecipeId(eq(RECIPE_ID), request.capture());
		assertEquals(1, request.getValue().getPageNumber());
		assertEquals(5, request.getValue().getPageSize());
		assertEquals(Sort.by("revision"), request.getValue().getSort());
	}

	@Test
	@DisplayName("RF-REC-06: el historial de una receta que nunca existió no se encuentra")
	void listRevisionsOfAMissingRecipeFails() {
		when(recipeRepository.existsById(RECIPE_ID)).thenReturn(false);

		assertThrows(RecipeNotFoundException.class, () -> service.listRevisions(RECIPE_ID, 1, 12));
		verify(revisionRepository, never()).findByRecipeId(any(), any());
	}

	@Test
	@DisplayName("La paginación del historial se valida antes de consultarlo")
	void listRevisionsValidatesThePage() {
		assertEquals("page", assertThrows(InvalidFieldException.class,
				() -> service.listRevisions(RECIPE_ID, 0, 12)).getPath());
		assertEquals("pageSize", assertThrows(InvalidFieldException.class,
				() -> service.listRevisions(RECIPE_ID, 1, 0)).getPath());
		verify(revisionRepository, never()).findByRecipeId(any(), any());
	}

	@Test
	@DisplayName("La versión del historial es la de la receta, también eliminada")
	void historyVersionIsTheVersionOfTheRecipe() {
		RecipeRevision current = existing(1);
		assertEquals(VERSION, service.historyVersion(RECIPE_ID));

		current.getRecipe().delete();
		assertEquals(VERSION, service.historyVersion(RECIPE_ID));

		ReflectionTestUtils.setField(current.getRecipe(), "version", null);
		assertEquals(0, service.historyVersion(RECIPE_ID));

		UUID missing = UUID.randomUUID();
		when(recipeRepository.findById(missing)).thenReturn(Optional.empty());
		assertThrows(RecipeNotFoundException.class, () -> service.historyVersion(missing));
	}

	/** A recipe as loaded by JPA, at the given revision, with its current revision. */
	private RecipeRevision existing(int currentRevision) {
		Recipe recipe = new Recipe();
		for (int i = 1; i < currentRevision; i++) {
			recipe.publishNextRevision();
		}
		ReflectionTestUtils.setField(recipe, "id", RECIPE_ID);
		ReflectionTestUtils.setField(recipe, "version", VERSION);
		RecipeRevision current = new RecipeRevision(recipe, currentRevision, "Burger", "Classic", "Grill and serve",
				List.of(ingredient()));
		when(recipeRepository.findById(RECIPE_ID)).thenReturn(Optional.of(recipe));
		when(revisionRepository.findByRecipeIdAndRevision(RECIPE_ID, currentRevision)).thenReturn(Optional.of(current));
		return current;
	}

	private static IngredientData ingredient(String item, String quantity) {
		return new IngredientData(item, new BigDecimal(quantity));
	}

	private static ComponentIngredient ingredient() {
		return new ComponentIngredient(inventoryItem(RecipeServiceTest.BEEF), new BigDecimal("2"));
	}

	private static InventoryItem inventoryItem(String item) {
		return new InventoryItem(item, "Item " + item, "unit");
	}

}
