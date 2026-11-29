package com.fmatrestaurant.menu.api;

import static com.fmatrestaurant.menu.TestTokens.bearer;
import static com.fmatrestaurant.menu.api.ContractValidation.conformsToContract;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import com.fmatrestaurant.menu.InventoryStub;
import com.fmatrestaurant.menu.TestSecurityConfiguration;
import com.fmatrestaurant.menu.TestTokens;
import com.fmatrestaurant.menu.TestcontainersConfiguration;
import com.fmatrestaurant.menu.domain.model.InventoryItem;
import com.fmatrestaurant.menu.infrastructure.repository.RecipeRepository;
import com.fmatrestaurant.menu.infrastructure.repository.RecipeRevisionRepository;
import com.jayway.jsonpath.JsonPath;

/**
 * Editions by revision and the history of revisions of a recipe (BE-16: RF-REC-04, RF-REC-05, RF-REC-06 and
 * RF-REC-07.CA3), with PostgreSQL and the articles in {@link InventoryStub}. Requires Docker.
 */
@Import({ TestcontainersConfiguration.class, TestSecurityConfiguration.class })
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@AutoConfigureMockMvc
class RecipeRevisionsApiIntegrationTest {

	private static final String RECIPES = ApiVersioning.BASE + "/menu/recipes";

	private static final InventoryItem CARNE = new InventoryItem("CARNE-150G", "Carne Molida Res 80/20", "g");

	private static final InventoryItem PAN = new InventoryItem("PAN-BRIOCHE", "Pan brioche", "pieza");

	private static final String NAME = "Hamburguesa Hawaiana";

	private static final String DESCRIPTION = "Carne, jamón, queso y piña.";

	private static final String INSTRUCTIONS = "Asar la carne, dorar el jamón y la piña y montar en pan.";

	/** The recipe of the cases at revision 1. */
	private static final String HAWAIIAN = "{\"name\":\"" + NAME + "\",\"description\":\"" + DESCRIPTION
			+ "\",\"instructions\":\"" + INSTRUCTIONS + "\",\"ingredients\":[" + line(CARNE, "200") + "]}";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private RecipeRepository recipeRepository;

	@Autowired
	private RecipeRevisionRepository revisionRepository;

	@DynamicPropertySource
	static void inventory(DynamicPropertyRegistry registry) {
		InventoryStub.register(registry);
	}

	@BeforeEach
	void setUp() {
		InventoryStub.INSTANCE.reset();
		InventoryStub.INSTANCE.add(CARNE);
		InventoryStub.INSTANCE.add(PAN);
		revisionRepository.deleteAll();
		recipeRepository.deleteAll();
	}

	@Test
	@DisplayName("TC-REC-04-CA1: una edición aceptada crea la revisión siguiente y la hace vigente")
	void anAcceptedEditionPublishesTheNextRevision() throws Exception {
		String id = create();
		String etag = etagOf(id);

		MvcResult result = patchRecipe(id, etag,
				"{\"instructions\":\"Asar la carne; dorar el jamón y la piña; montar en pan.\"}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.revision").value(2))
				.andExpect(jsonPath("$.data.instructions").value("Asar la carne; dorar el jamón y la piña; montar en pan."))
				.andExpect(conformsToContract())
				.andReturn();

		assertNotEquals(etag, result.getResponse().getHeader(HttpHeaders.ETAG));
		mockMvc.perform(get(RECIPES + "/" + id)).andExpect(jsonPath("$.data.revision").value(2));
	}

	@Test
	@DisplayName("TC-REC-04-CA3: una edición sin cambios no crea una revisión nueva")
	void anEditionWithoutChangesPublishesNothing() throws Exception {
		String id = create();
		String etag = etagOf(id);

		patchRecipe(id, etag, HAWAIIAN)
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.ETAG, etag))
				.andExpect(jsonPath("$.data.revision").value(1))
				.andExpect(conformsToContract());
		// The same quantity written another way is not a change either.
		patchRecipe(id, etag, "{\"ingredients\":[" + line(CARNE, "200.0") + "]}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.revision").value(1));

		history(id).andExpect(jsonPath("$.meta.total").value(1));
		assertEquals(1, revisionRepository.count());
	}

	@Test
	@DisplayName("TC-REC-05-CA1: las revisiones anteriores se conservan sin cambios")
	void earlierRevisionsArePreserved() throws Exception {
		String id = create();
		patchRecipe(id, etagOf(id), "{\"instructions\":\"Asar la carne a la parrilla.\"}").andExpect(status().isOk());

		revision(id, 1)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.recipeId").value(id))
				.andExpect(jsonPath("$.data.revision").value(1))
				.andExpect(jsonPath("$.data.instructions").value(INSTRUCTIONS))
				.andExpect(jsonPath("$.data.ingredients[0].quantity").value(200))
				.andExpect(conformsToContract());
		revision(id, 2)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.revision").value(2))
				.andExpect(jsonPath("$.data.instructions").value("Asar la carne a la parrilla."))
				.andExpect(jsonPath("$.data.ingredients[0].quantity").value(200))
				.andExpect(conformsToContract());
	}

	@Test
	@DisplayName("TC-REC-05-CA2: el historial se conserva tras eliminar la definición vigente")
	void theHistoryIsPreservedAfterTheDeletion() throws Exception {
		String id = withTwoRevisions();

		deleteRecipe(id).andExpect(status().isNoContent());

		history(id)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.meta.total").value(2))
				.andExpect(jsonPath("$.data[0].revision").value(1))
				.andExpect(jsonPath("$.data[1].revision").value(2))
				.andExpect(conformsToContract());
	}

	@Test
	@DisplayName("TC-REC-06-CA1: cada revisión se presenta con su número y su contenido")
	void eachRevisionShowsItsNumberAndContent() throws Exception {
		String id = create();
		patchRecipe(id, etagOf(id), "{\"name\":\"Hamburguesa Hawaiana Especial\",\"ingredients\":["
				+ line(CARNE, "200") + "," + line(PAN, "1") + "]}").andExpect(status().isOk());

		history(id)
				.andExpect(status().isOk())
				.andExpect(header().exists(HttpHeaders.ETAG))
				.andExpect(jsonPath("$.data.length()").value(2))
				.andExpect(jsonPath("$.data[0].recipeId").value(id))
				.andExpect(jsonPath("$.data[0].revision").value(1))
				.andExpect(jsonPath("$.data[0].name").value(NAME))
				.andExpect(jsonPath("$.data[0].description").value(DESCRIPTION))
				.andExpect(jsonPath("$.data[0].instructions").value(INSTRUCTIONS))
				.andExpect(jsonPath("$.data[0].ingredients.length()").value(1))
				.andExpect(jsonPath("$.data[0].ingredients[0].inventoryItemId").value(CARNE.id()))
				.andExpect(jsonPath("$.data[0].ingredients[0].inventoryItem.name").value(CARNE.name()))
				.andExpect(jsonPath("$.data[0].ingredients[0].inventoryItem.unit").value("g"))
				.andExpect(jsonPath("$.data[1].revision").value(2))
				.andExpect(jsonPath("$.data[1].name").value("Hamburguesa Hawaiana Especial"))
				.andExpect(jsonPath("$.data[1].ingredients.length()").value(2))
				.andExpect(jsonPath("$.data[1].ingredients[0].inventoryItemId").value(CARNE.id()))
				.andExpect(jsonPath("$.data[1].ingredients[1].inventoryItemId").value(PAN.id()))
				.andExpect(jsonPath("$.meta.page").value(1))
				.andExpect(jsonPath("$.meta.pageSize").value(12))
				.andExpect(jsonPath("$.meta.total").value(2))
				.andExpect(jsonPath("$.meta.totalPages").value(1))
				.andExpect(conformsToContract());
	}

	@Test
	@DisplayName("TC-REC-06-CA2: el historial se consulta con la definición vigente eliminada")
	void theHistoryIsReadableAfterTheDeletion() throws Exception {
		String id = create();

		deleteRecipe(id).andExpect(status().isNoContent());
		mockMvc.perform(get(RECIPES + "/" + id)).andExpect(status().isNotFound());

		history(id)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.meta.total").value(1))
				.andExpect(jsonPath("$.data[0].revision").value(1))
				.andExpect(conformsToContract());
		revision(id, 1)
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.revision").value(1))
				.andExpect(jsonPath("$.data.name").value(NAME))
				.andExpect(jsonPath("$.data.description").value(DESCRIPTION))
				.andExpect(jsonPath("$.data.instructions").value(INSTRUCTIONS))
				.andExpect(jsonPath("$.data.ingredients[0].inventoryItemId").value(CARNE.id()))
				.andExpect(conformsToContract());
	}

	@Test
	@DisplayName("TC-REC-06-CA3a: sin el permiso «Ver recetas» se rechaza la consulta del historial")
	void theHistoryRequiresReadPermission() throws Exception {
		String id = create();

		for (String token : new String[] { TestTokens.NONE, TestTokens.allBut("menu:recipes:read") }) {
			mockMvc.perform(get(RECIPES + "/" + id + "/revisions").header(HttpHeaders.AUTHORIZATION, bearer(token)))
					.andExpect(status().isForbidden())
					.andExpect(conformsToContract());
			mockMvc.perform(get(RECIPES + "/" + id + "/revisions/1").header(HttpHeaders.AUTHORIZATION, bearer(token)))
					.andExpect(status().isForbidden())
					.andExpect(conformsToContract());
		}
	}

	@Test
	@DisplayName("TC-REC-06-CA3b: con el permiso «Ver recetas» se permite la consulta del historial")
	void readPermissionIsEnoughForTheHistory() throws Exception {
		String id = create();
		String token = TestTokens.with("menu:recipes:read");

		mockMvc.perform(get(RECIPES + "/" + id + "/revisions").header(HttpHeaders.AUTHORIZATION, bearer(token)))
				.andExpect(status().isOk())
				.andExpect(conformsToContract());
		mockMvc.perform(get(RECIPES + "/" + id + "/revisions/1").header(HttpHeaders.AUTHORIZATION, bearer(token)))
				.andExpect(status().isOk())
				.andExpect(conformsToContract());
	}

	@Test
	@DisplayName("TC-REC-07-CA3: la eliminación conserva el historial de revisiones")
	void theDeletionKeepsTheHistory() throws Exception {
		String id = withTwoRevisions();
		String before = history(id).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();

		deleteRecipe(id).andExpect(status().isNoContent());

		assertEquals(before, history(id).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
		assertEquals(2, revisionRepository.count());
	}

	@Test
	@DisplayName("El historial se pagina en orden ascendente de número")
	void theHistoryIsPaged() throws Exception {
		String id = withTwoRevisions();

		mockMvc.perform(get(RECIPES + "/" + id + "/revisions").param("page", "2").param("pageSize", "1"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.length()").value(1))
				.andExpect(jsonPath("$.data[0].revision").value(2))
				.andExpect(jsonPath("$.meta.page").value(2))
				.andExpect(jsonPath("$.meta.pageSize").value(1))
				.andExpect(jsonPath("$.meta.total").value(2))
				.andExpect(jsonPath("$.meta.totalPages").value(2))
				.andExpect(conformsToContract());
		mockMvc.perform(get(RECIPES + "/" + id + "/revisions").param("page", "3").param("pageSize", "1"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.length()").value(0))
				.andExpect(conformsToContract());
		mockMvc.perform(get(RECIPES + "/" + id + "/revisions").param("page", "0"))
				.andExpect(status().isUnprocessableContent());
	}

	@Test
	@DisplayName("Una receta que nunca existió o una revisión inexistente responden 404")
	void missingRecipesAndRevisionsAreNotFound() throws Exception {
		String id = create();
		String missing = UUID.randomUUID().toString();

		history(missing).andExpect(status().isNotFound()).andExpect(conformsToContract());
		revision(missing, 1).andExpect(status().isNotFound()).andExpect(conformsToContract());
		revision(id, 2).andExpect(status().isNotFound()).andExpect(conformsToContract());
		revision(id, 0).andExpect(status().isNotFound());
	}

	@Test
	@DisplayName("Con If-None-Match vigente el historial y la revisión responden 304; una revisión nueva cambia el ETag")
	void conditionalReadsOfTheHistory() throws Exception {
		String id = create();
		String historyEtag = history(id).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
		String revisionEtag = revision(id, 1).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
		assertNotNull(historyEtag);
		assertNotNull(revisionEtag);

		mockMvc.perform(get(RECIPES + "/" + id + "/revisions").header(HttpHeaders.IF_NONE_MATCH, historyEtag))
				.andExpect(status().isNotModified());
		mockMvc.perform(get(RECIPES + "/" + id + "/revisions/1").header(HttpHeaders.IF_NONE_MATCH, revisionEtag))
				.andExpect(status().isNotModified());

		patchRecipe(id, etagOf(id), "{\"name\":\"Hamburguesa Hawaiana Especial\"}").andExpect(status().isOk());

		mockMvc.perform(get(RECIPES + "/" + id + "/revisions").header(HttpHeaders.IF_NONE_MATCH, historyEtag))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.meta.total").value(2));
		// Revision 1 never changes, so its ETag stays valid.
		mockMvc.perform(get(RECIPES + "/" + id + "/revisions/1").header(HttpHeaders.IF_NONE_MATCH, revisionEtag))
				.andExpect(status().isNotModified());
	}

	/** A recipe at revision 2: the instructions of revision 1 edited (TC-REC-05-CA1). */
	private String withTwoRevisions() throws Exception {
		String id = create();
		patchRecipe(id, etagOf(id), "{\"instructions\":\"Asar la carne a la parrilla.\"}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.revision").value(2));
		return id;
	}

	private String create() throws Exception {
		String json = mockMvc.perform(post(RECIPES).header("Idempotency-Key", UUID.randomUUID())
				.contentType(MediaType.APPLICATION_JSON).content(HAWAIIAN))
				.andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString();
		return JsonPath.read(json, "$.data.id");
	}

	private String etagOf(String id) throws Exception {
		String etag = mockMvc.perform(get(RECIPES + "/" + id)).andExpect(status().isOk())
				.andReturn().getResponse().getHeader(HttpHeaders.ETAG);
		assertNotNull(etag);
		return etag;
	}

	private ResultActions patchRecipe(String id, String ifMatch, String json) throws Exception {
		return mockMvc.perform(patch(RECIPES + "/" + id).header(HttpHeaders.IF_MATCH, ifMatch)
				.contentType(MediaType.APPLICATION_JSON).content(json));
	}

	private ResultActions deleteRecipe(String id) throws Exception {
		return mockMvc.perform(delete(RECIPES + "/" + id).header(HttpHeaders.IF_MATCH, etagOf(id)));
	}

	private ResultActions history(String id) throws Exception {
		return mockMvc.perform(get(RECIPES + "/" + id + "/revisions"));
	}

	private ResultActions revision(String id, int revision) throws Exception {
		return mockMvc.perform(get(RECIPES + "/" + id + "/revisions/" + revision));
	}

	private static String line(InventoryItem item, String quantity) {
		return "{\"inventoryItemId\":\"" + item.id() + "\",\"quantity\":" + quantity + "}";
	}

}
