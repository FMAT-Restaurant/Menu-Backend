package com.fmatrestaurant.menu.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.UUID;

import javax.imageio.ImageIO;

import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import com.fmatrestaurant.menu.InventoryStub;
import com.fmatrestaurant.menu.TestcontainersConfiguration;
import com.fmatrestaurant.menu.TestSecurityConfiguration;
import com.fmatrestaurant.menu.application.service.CatalogOfferService;
import com.fmatrestaurant.menu.application.service.CatalogOfferService.OfferInput;
import com.fmatrestaurant.menu.domain.model.CatalogEntry;
import com.fmatrestaurant.menu.domain.model.EntryStatus;
import com.fmatrestaurant.menu.domain.model.Image;
import com.fmatrestaurant.menu.domain.model.InventoryItem;
import com.fmatrestaurant.menu.infrastructure.repository.CatalogEntryRepository;
import com.fmatrestaurant.menu.infrastructure.repository.CatalogOfferRepository;
import com.fmatrestaurant.menu.infrastructure.repository.ImageRepository;
import com.jayway.jsonpath.JsonPath;

import jakarta.persistence.EntityManagerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * HTTP flows of offers and their compositions against PostgreSQL (Testcontainers). Inventory articles
 * are confirmed by the real client against {@link InventoryStub}. Requires Docker.
 */
@Import({ TestcontainersConfiguration.class, TestSecurityConfiguration.class })
@SpringBootTest(properties = { "spring.jpa.hibernate.ddl-auto=create-drop",
		"spring.jpa.properties.hibernate.generate_statistics=true" })
@AutoConfigureMockMvc
class CatalogOfferApiIntegrationTest {

	private static final String OFFERS = "/api/v1/menu/offers";

	private static final String VIOLATION_PATH = "$.error.details.violations[0].path";

	private static final String IMAGE_FIELD = "\"imageId\": \"[^\"]+\", ";


	private static final InventoryItem POTATOES = new InventoryItem("INV-potatoes-001", "Potatoes", "g");

	private static final InventoryItem JUICE = new InventoryItem("000042", "Orange juice", "ml");

	private static final InventoryStub INVENTORY = InventoryStub.INSTANCE;

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private CatalogOfferRepository offerRepository;

	@Autowired
	private CatalogEntryRepository entryRepository;

	@Autowired
	private ImageRepository imageRepository;

	@Autowired
	private CatalogOfferService offerService;

	@Autowired
	private PlatformTransactionManager transactionManager;

	@Autowired
	private EntityManagerFactory entityManagerFactory;

	@Autowired
	private JsonMapper jsonMapper;

	private UUID imageId;

	private UUID entryId;

	@DynamicPropertySource
	static void inventory(DynamicPropertyRegistry registry) {
		InventoryStub.register(registry);
	}

	@BeforeEach
	void setUp() throws IOException {
		INVENTORY.reset();
		INVENTORY.add(POTATOES);
		INVENTORY.add(JUICE);
		offerRepository.deleteAll();
		entryRepository.deleteAll();
		imageRepository.deleteAll();
		imageId = imageRepository.save(new Image("image/png", png())).getId();
		entryId = entryRepository.save(new CatalogEntry(1L, "Hawaiian burger", "Tasty", imageId, List.of())).getId();
	}

	@Test
	void createsSeveralInactiveOffersForAnEntry() throws Exception {
		String response = createOffer(entryId, withImage(offerBody("Individual", "180.0"), imageId))
				.andExpect(status().isCreated())
				.andExpect(header().string(HttpHeaders.ETAG, startsWith("\"rev-0-")))
				.andExpect(jsonPath("$.data.entryId").value(entryId.toString()))
				.andExpect(jsonPath("$.data.presentationTag").value("Individual"))
				.andExpect(jsonPath("$.data.basePrice").value(180.0))
				.andExpect(jsonPath("$.data.status").value("INACTIVE"))
				.andExpect(jsonPath("$.data.image.id").value(imageId.toString()))
				.andExpect(jsonPath("$.data.composition.slots", hasSize(1)))
				.andExpect(jsonPath("$.data.composition.slots[0].slotId").exists())
				.andExpect(jsonPath("$.data.composition.slots[0].name").value("Side"))
				.andExpect(jsonPath("$.data.composition.slots[0].required").doesNotExist())
				.andExpect(jsonPath("$.data.composition.slots[0].status").doesNotExist())
				.andExpect(jsonPath("$.data.composition.slots[0].quantity").value(1))
				.andExpect(jsonPath("$.data.composition.slots[0].course").value("entrada"))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].optionId").exists())
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].sourceType").value("INVENTORY_ITEM"))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].inventoryItemId")
						.value(POTATOES.id()))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].status").value("ACTIVE"))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].displayName").value("Fries"))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].quantity").value(200))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].unit").doesNotExist())
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].source").doesNotExist())
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].recipeId").doesNotExist())
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].recipeRevision").doesNotExist())
				.andReturn().getResponse().getContentAsString();
		assertEquals(List.of("GET /items/" + POTATOES.id()), INVENTORY.requests());
		String individual = JsonPath.read(response, "$.data.id");
		String family = create(offerBody("Family", "320"));
		UUID otherEntry = entryRepository.save(new CatalogEntry(1L, "Lemonade", "Fresh", imageId, List.of())).getId();
		createOffer(otherEntry, offerBody("Glass", "40")).andExpect(status().isCreated());

		mockMvc.perform(get(OFFERS + "/" + individual))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.ETAG, startsWith("\"rev-0-")))
				.andExpect(jsonPath("$.data.presentationTag").value("Individual"))
				.andExpect(jsonPath("$.data.composition.slots[0].required").doesNotExist())
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].source").doesNotExist())
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].recipeId").doesNotExist());
		mockMvc.perform(get(OFFERS).param("entryId", entryId.toString()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data[*].presentationTag", contains("Family", "Individual")))
				.andExpect(jsonPath("$.data[0].id").value(family))
				.andExpect(jsonPath("$.data[0].entryName").value("Hawaiian burger"))
				.andExpect(jsonPath("$.data[0].presentationTag").value("Family"))
				.andExpect(jsonPath("$.data[0].slotCount").value(1))
				.andExpect(jsonPath("$.data[0].status").value("INACTIVE"))
				.andExpect(jsonPath("$.meta.total").value(2));
		mockMvc.perform(get(OFFERS).param("entryId", entryId.toString()).param("excludeOfferId", family))
				.andExpect(jsonPath("$.data[*].id", contains(individual)));
		mockMvc.perform(get(OFFERS).param("page", "2").param("pageSize", "2"))
				.andExpect(jsonPath("$.data", hasSize(1)))
				.andExpect(jsonPath("$.meta.total").value(3))
				.andExpect(jsonPath("$.meta.totalPages").value(2));
		mockMvc.perform(get(OFFERS).param("page", "0"))
				.andExpect(status().isUnprocessableContent())
				.andExpect(jsonPath(VIOLATION_PATH).value("page"));
		mockMvc.perform(get("/api/v1/menu/entries"))
				.andExpect(jsonPath("$.data[*].offerCount", contains(2, 1)));
	}

	@Test
	void createRejectsInvalidDataWithoutCreatingTheOffer() throws Exception {
		createOffer(UUID.randomUUID(), offerBody("Individual", "180")).andExpect(status().isNotFound());
		expectViolation(createOffer(entryId, withImage(offerBody("Individual", "180"), UUID.randomUUID())), "/imageId");
		expectViolation(createOffer(entryId, offerBody("Individual", "180").replaceFirst(IMAGE_FIELD,
				"\"imageId\": null, ")), "/imageId");
		expectViolation(createOffer(entryId, """
				{"presentationTag": "Individual", "basePrice": 10, "imageId": "%s"}""".formatted(imageId)), "/composition");
		expectViolation(createOffer(entryId, """
				{"presentationTag": "Individual", "basePrice": 10, "imageId": "%s", "composition": {"slots": []}}""".formatted(imageId)),
				"/composition/slots");
		expectViolation(createOffer(entryId, """
				{"presentationTag": "Individual", "basePrice": 10, "imageId": "%s", "composition": {"slots": []}}""".formatted(imageId)),
				"/composition/slots");
		expectViolation(createOffer(entryId, """
				{"presentationTag": "Individual", "basePrice": 10, "imageId": "%s", "composition": {"slots": null}}""".formatted(imageId)),
				"/composition/slots");
		expectViolation(createOffer(entryId, offerBody("Individual", "-1")), "/basePrice");
		// The tag is required: missing, blank or null are rejected.
		expectViolation(createOffer(entryId, offerBody("Individual", "180").replace("\"presentationTag\": \"Individual\", ",
				"")), "/presentationTag");
		expectViolation(createOffer(entryId, offerBody(" ", "180")), "/presentationTag");
		expectViolation(createOffer(entryId, offerWith(option(POTATOES.id())
				.replace("\"inventoryItemId\": \"" + POTATOES.id() + "\", ", ""))),
				"/composition/slots/0/options/0/inventoryItemId");
		expectViolation(createOffer(entryId, offerWith(option(" "))),
				"/composition/slots/0/options/0/inventoryItemId");
		expectViolation(createOffer(entryId, offerWith(option("unknown-item"))),
				"/composition/slots/0/options/0/inventoryItemId");
		expectViolation(createOffer(entryId, offerWith(option(POTATOES.id())
				.replace("\"quantity\": 200", "\"quantity\": 200, \"unit\": \"g\""))),
				"/composition/slots/0/options/0/unit");
		expectViolation(createOffer(entryId, offerWith(option(POTATOES.id()).replace("200", "0"))),
				"/composition/slots/0/options/0/quantity");
		expectViolation(createOffer(entryId, offerWith(option(POTATOES.id()).replace("INVENTORY_ITEM", "RECIPE"))),
				"/composition/slots/0/options/0/inventoryItemId");
		expectViolation(createOffer(entryId, offerBody("Individual", "180").replace("entrada", "snack")),
				"/composition/slots/0/course");
		expectViolation(createOffer(entryId, offerBody("Individual", "180").replace("\"quantity\": 1", "\"quantity\": 1.5")),
				"/composition/slots/0/quantity");

		assertEquals(0, offerRepository.count());
	}

	@Test
	@DisplayName("TC-IMG-03-CA2: PATCH of an offer rejects the image, which is fixed at creation")
	void patchRejectsTheImage() throws Exception {
		String id = create(offerBody("Individual", "180"));
		String etag = etag(id);

		expectViolation(patchOffer(id, etag, "{\"basePrice\": 1, \"imageId\": \"" + imageId + "\"}"), "/imageId");

		mockMvc.perform(get(OFFERS + "/" + id))
				.andExpect(header().string(HttpHeaders.ETAG, etag))
				.andExpect(jsonPath("$.data.basePrice").value(180));
	}

	@Test
	@DisplayName("TC-OPC-01-CA2: an option starts ACTIVE unless another status is sent, on POST and PATCH")
	void theStatusOfANewOptionIsOptional() throws Exception {
		String id = create(offerWith(option(POTATOES.id()),
				option(JUICE.id()).replace("\"sourceType\"", "\"status\": \"INACTIVE\", \"sourceType\"")));
		mockMvc.perform(get(OFFERS + "/" + id))
				.andExpect(jsonPath("$.data.composition.slots[0].status").doesNotExist())
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].status").value("ACTIVE"))
				.andExpect(jsonPath("$.data.composition.slots[0].options[1].status").value("INACTIVE"));
		String slot = JsonPath.read(read(id), "$.data.composition.slots[0].slotId");

		patchOffer(id, etag(id), """
				{"composition": {"slots": [{"slotId": "%s"}, {"name": "Drink", "quantity": 1, "options": [%s]}]}}
				""".formatted(slot, option(JUICE.id())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.composition.slots[1].options[0].status").value("ACTIVE"));
	}

	@Test
	void createRejectsFieldsThatItsSchemaDoesNotReceive() throws Exception {
		String body = offerBody("Individual", "180");
		String slot = "{\"name\": \"Side\"";
		String option = "{\"displayName\": \"Fries\"";

		expectViolation(createOffer(entryId, body.replaceFirst("\\{", "{\"status\": \"ACTIVE\", ")), "/status");
		expectViolation(createOffer(entryId, body.replaceFirst("\\{", "{\"entryId\": \"" + entryId + "\", ")),
				"/entryId");
		expectViolation(createOffer(entryId, body.replace("{\"slots\"", "{\"extra\": 1, \"slots\"")),
				"/composition/extra");
		expectViolation(createOffer(entryId, body.replace(slot, "{\"slotId\": \"" + UUID.randomUUID() + "\", "
				+ slot.substring(1))), "/composition/slots/0/slotId");
		expectViolation(createOffer(entryId, body.replace(slot, "{\"required\": true, " + slot.substring(1))),
				"/composition/slots/0/required");
		expectViolation(createOffer(entryId, body.replace(option, "{\"optionId\": \"" + UUID.randomUUID() + "\", "
				+ option.substring(1))), "/composition/slots/0/options/0/optionId");
		expectViolation(createOffer(entryId, body.replace(slot, "{\"status\": \"ACTIVE\", " + slot.substring(1))),
				"/composition/slots/0/status");
		expectViolation(createOffer(entryId, body.replace(option, "{\"recipeId\": null, " + option.substring(1))),
				"/composition/slots/0/options/0/recipeId");
		expectViolation(createOffer(entryId, body.replace(option, "{\"source\": {\"id\": \"" + POTATOES.id() + "\"}, "
				+ option.substring(1))), "/composition/slots/0/options/0/source");
		expectViolation(createOffer(entryId, body.replace("\"Individual\"", "null")), "/presentationTag");
		expectViolation(createOffer(entryId, body.replace("\"basePrice\": 180", "\"basePrice\": null")), "/basePrice");
		expectViolation(createOffer(entryId, body.replace("\"quantity\": 200", "\"quantity\": null")),
				"/composition/slots/0/options/0/quantity");

		assertEquals(0, offerRepository.count());
	}

	@Test
	void getAndListAnswerConditionalRequests() throws Exception {
		String id = create(offerBody("Individual", "180"));

		mockMvc.perform(get(OFFERS + "/" + id).header(HttpHeaders.IF_NONE_MATCH, etag(id)))
				.andExpect(status().isNotModified());
		String listEtag = mockMvc.perform(get(OFFERS)).andExpect(status().isOk())
				.andReturn().getResponse().getHeader(HttpHeaders.ETAG);
        assertNotNull(listEtag);
        mockMvc.perform(get(OFFERS).header(HttpHeaders.IF_NONE_MATCH, listEtag))
				.andExpect(status().isNotModified());
		mockMvc.perform(get(OFFERS + "/" + UUID.randomUUID())).andExpect(status().isNotFound());
		mockMvc.perform(get(OFFERS + "/not-a-uuid")).andExpect(status().isNotFound());
	}

	@Test
	void patchRequiresTheCurrentEtag() throws Exception {
		String id = create(offerBody("Individual", "180"));

		mockMvc.perform(patch(OFFERS + "/" + id).header("Idempotency-Key", UUID.randomUUID()).contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isPreconditionRequired());
		patchOffer(id, "\"rev-7\"", "{\"basePrice\": 1}").andExpect(status().isPreconditionFailed());
		patchOffer(id, "*", "{\"basePrice\": 1}").andExpect(status().isPreconditionFailed());
		patchOffer(id, "W/\"rev-0\"", "{\"basePrice\": 1}").andExpect(status().isPreconditionFailed());
		patchOffer(id, "\"rev-9223372036854775808\"", "{\"basePrice\": 1}").andExpect(status().isPreconditionFailed());
		patchOffer(id, "\"rev-99999999999999999999999\"", "{\"basePrice\": 1}")
				.andExpect(status().isPreconditionFailed());
		patchOffer(UUID.randomUUID().toString(), "\"rev-0\"", "{}").andExpect(status().isNotFound());

		mockMvc.perform(get(OFFERS + "/" + id)).andExpect(jsonPath("$.data.basePrice").value(180));
		patchOffer(id, "\"rev-0\"", "{\"basePrice\": 185, \"presentationTag\": \"Big\"}")
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.ETAG, not("\"rev-0\"")))
				.andExpect(jsonPath("$.data.basePrice").value(185))
				.andExpect(jsonPath("$.data.presentationTag").value("Big"))
				.andExpect(jsonPath("$.data.composition.slots", hasSize(1)));
	}

	@Test
	void patchKeepsTheIdentityOfSlotsAndOptionsAndReplacesTheSentSets() throws Exception {
		String id = create(offerWith(option(POTATOES.id()), option(JUICE.id())));
		String json = read(id);
		String slot = JsonPath.read(json, "$.data.composition.slots[0].slotId");
		String fries = JsonPath.read(json, "$.data.composition.slots[0].options[0].optionId");
		// Only the quantity changes; the juice option is removed.
		String patched = patchOffer(id, etag(id), """
				{"composition": {"slots": [
				  {"slotId": "%s", "course": null, "options": [
				    {"optionId": "%s", "sourceType": "INVENTORY_ITEM", "quantity": 250}]},
				  {"name": "Drink", "quantity": 2, "course": "bebida", "options": [%s]}]}}
				""".formatted(slot, fries, newOption(JUICE.id())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.composition.slots[0].slotId").value(slot))
				.andExpect(jsonPath("$.data.composition.slots[0].name").value("Side"))
				.andExpect(jsonPath("$.data.composition.slots[0].course").doesNotExist())
				.andExpect(jsonPath("$.data.composition.slots[0].options", hasSize(1)))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].optionId").value(fries))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].quantity").value(250))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].displayName").value("Fries"))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].status").value("ACTIVE"))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].source").doesNotExist())
				.andExpect(jsonPath("$.data.composition.slots[1].name").value("Drink"))
				.andExpect(jsonPath("$.data.composition.slots[1].quantity").value(2))
				.andExpect(jsonPath("$.data.composition.slots[1].options[0].status").value("ACTIVE"))
				.andReturn().getResponse().getContentAsString();
		String drink = JsonPath.read(patched, "$.data.composition.slots[1].slotId");

		// A change of an option only is reflected in the ETag; omitting options keeps them.
		String before = etag(id);
		String after = patchOffer(id, before, """
				{"composition": {"slots": [
				  {"slotId": "%s", "options": [{"optionId": "%s", "sourceType": "INVENTORY_ITEM", "status": "INACTIVE"}]},
				  {"slotId": "%s"}]}}
				""".formatted(slot, fries, drink))
				.andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.ETAG, not(before)))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].status").value("INACTIVE"))
				.andExpect(jsonPath("$.data.composition.slots[1].options", hasSize(1)))
				.andReturn().getResponse().getHeader(HttpHeaders.ETAG);
		assertEquals(after, etag(id));

		// The ETag returned by PATCH can be used right away. A new article is checked against Inventory.
		patchOffer(id, after, """
				{"composition": {"slots": [
				  {"slotId": "%s", "options": [
				    {"optionId": "%s", "sourceType": "INVENTORY_ITEM", "inventoryItemId": "%s"}]}]}}
				""".formatted(slot, fries, JUICE.id()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.composition.slots", hasSize(1)))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].optionId").value(fries))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].inventoryItemId").value(JUICE.id()))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].inventoryItemId").value(JUICE.id()));

		// Empty objects keep every value.
		patchOffer(id, etag(id), "{\"composition\": {}}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].optionId").value(fries));
		patchOffer(id, etag(id), "{}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].inventoryItemId").value(JUICE.id()));
	}

	@Test
	void losingTheLastActiveSlotInactivatesTheOfferAndRecoveringItReactivatesIt() throws Exception {
		String id = create(offerBody("Individual", "180"));
		String json = read(id);
		String slot = JsonPath.read(json, "$.data.composition.slots[0].slotId");
		String option = JsonPath.read(json, "$.data.composition.slots[0].options[0].optionId");

		patchOffer(id, etag(id), "{\"status\": \"ACTIVE\"}")
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.status").value("ACTIVE"));
		patchOffer(id, etag(id), optionStatus(slot, option, "INACTIVE"))
				.andExpect(jsonPath("$.data.status").value("INACTIVE"))
				.andExpect(jsonPath("$.data.composition.slots[0].course").value("entrada"))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].status").value("INACTIVE"));
		patchOffer(id, etag(id), optionStatus(slot, option, "ACTIVE"))
				.andExpect(jsonPath("$.data.status").value("ACTIVE"));

		// An explicit inactivation prevails until a new administrative activation.
		patchOffer(id, etag(id), "{\"status\": \"INACTIVE\"}").andExpect(jsonPath("$.data.status").value("INACTIVE"));
		patchOffer(id, etag(id), optionStatus(slot, option, "INACTIVE")).andExpect(status().isOk());
		patchOffer(id, etag(id), optionStatus(slot, option, "ACTIVE"))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].status").value("ACTIVE"))
				.andExpect(jsonPath("$.data.status").value("INACTIVE"));
		patchOffer(id, etag(id), "{\"status\": \"ACTIVE\"}").andExpect(jsonPath("$.data.status").value("ACTIVE"));

		// Activation needs an ACTIVE slot, also when both change in the same request.
		String inactiveWithActivation = optionStatus(slot, option, "INACTIVE").replace("{\"composition\"",
				"{\"status\": \"INACTIVE\", \"composition\"");
		patchOffer(id, etag(id), inactiveWithActivation).andExpect(status().isOk());
		expectViolation(patchOffer(id, etag(id), "{\"status\": \"ACTIVE\"}"), "/status");
		expectViolation(patchOffer(id, etag(id), optionStatus(slot, option, "INACTIVE")
				.replace("{\"composition\"", "{\"status\": \"ACTIVE\", \"composition\"")), "/status");
	}

	@Test
	void anUpdateWithAnInvalidCompositionIsRejectedAsAWhole() throws Exception {
		Rejectable offer = offerToReject();
		String foreignSlot = JsonPath.read(read(create(offerBody("Other", "10"))), "$.data.composition.slots[0].slotId");
		String slot = offer.slot();
		String fries = offer.option();
		String prefix = "{\"presentationTag\": \"Changed\", \"composition\": {\"slots\": [";
		String inSlot = prefix + "{\"slotId\": \"" + slot + "\", \"options\": [";

		// Unknown, foreign or repeated ids, and empty lists.
		expectRejected(offer, prefix + "{\"slotId\": \"" + UUID.randomUUID() + "\"}]}}", "/composition/slots/0/slotId");
		expectRejected(offer, prefix + "{\"slotId\": \"" + foreignSlot + "\"}]}}", "/composition/slots/0/slotId");
		expectRejected(offer, prefix + "{\"slotId\": \"" + slot + "\"}, {\"slotId\": \"" + slot + "\"}]}}",
				"/composition/slots/1/slotId");
		expectRejected(offer, prefix + "]}}", "/composition/slots");
		expectRejected(offer, prefix + "{\"slotId\": \"" + slot + "\", \"options\": []}]}}",
				"/composition/slots/0/options");
		expectRejected(offer, inSlot + existing(fries, "") + ", " + existing(fries, "") + "]}]}}",
				"/composition/slots/0/options/1/optionId");
		// Required fields of each member.
		expectRejected(offer, inSlot + "{\"optionId\": \"" + fries + "\", \"quantity\": 5}]}]}}",
				"/composition/slots/0/options/0/sourceType");
		expectRejected(offer, inSlot + existing(fries, "").replace("INVENTORY_ITEM", "RECIPE") + "]}]}}",
				"/composition/slots/0/options/0/sourceType");
		expectRejected(offer, prefix + "{\"slotId\": \"" + slot + "\"}, {\"quantity\": 1, \"options\": ["
				+ newOption(POTATOES.id()) + "]}]}}", "/composition/slots/1/name");
		// Fields that the contract does not define.
		expectRejected(offer, "{\"composition\": {\"extra\": 1}}", "/composition/extra");
		expectRejected(offer, prefix + "{\"slotId\": \"" + slot + "\", \"status\": \"ACTIVE\"}]}}",
				"/composition/slots/0/status");
		expectRejected(offer, prefix + "{\"slotId\": \"" + slot + "\", \"required\": true}]}}",
				"/composition/slots/0/required");
		expectRejected(offer, inSlot + existing(fries, ", \"recipeId\": \"" + UUID.randomUUID() + "\"") + "]}]}}",
				"/composition/slots/0/options/0/recipeId");
		expectRejected(offer, inSlot + existing(fries, ", \"source\": {\"id\": \"" + POTATOES.id() + "\"}") + "]}]}}",
				"/composition/slots/0/options/0/source");
		expectUnchanged(offer);
	}

	@Test
	void anUpdateWithAnInvalidValueIsRejectedAsAWhole() throws Exception {
		Rejectable offer = offerToReject();
		String prefix = "{\"presentationTag\": \"Changed\", \"composition\": {\"slots\": [";
		String inSlot = prefix + "{\"slotId\": \"" + offer.slot() + "\", \"options\": [";

		expectRejected(offer, inSlot + existing(offer.option(), ", \"unit\": \"kg\"") + "]}]}}",
				"/composition/slots/0/options/0/unit");
		expectRejected(offer, inSlot + existing(offer.option(), ", \"inventoryItemId\": \"" + UUID.randomUUID() + "\"")
				+ "]}]}}", "/composition/slots/0/options/0/inventoryItemId");
		expectRejected(offer, inSlot + existing(offer.option(), ", \"quantity\": -1") + "]}]}}",
				"/composition/slots/0/options/0/quantity");
		expectRejected(offer, "{\"presentationTag\": \"  \"}", "/presentationTag");
		expectRejected(offer, "{\"presentationTag\": \"Changed\", \"imageId\": \"" + UUID.randomUUID() + "\"}", "/imageId");
		expectRejected(offer, "{\"presentationTag\": \"Changed\", \"entryId\": \"" + entryId + "\"}", "/entryId");
		// null is rejected wherever the contract does not allow it.
		expectRejected(offer, inSlot + existing(offer.option(), ", \"displayName\": null") + "]}]}}",
				"/composition/slots/0/options/0/displayName");
		expectRejected(offer, prefix + "{\"slotId\": \"" + offer.slot() + "\", \"name\": null}]}}",
				"/composition/slots/0/name");
		expectRejected(offer, prefix + "{\"slotId\": \"" + offer.slot() + "\", \"options\": null}]}}",
				"/composition/slots/0/options");
		expectRejected(offer, "{\"presentationTag\": \"Changed\", \"composition\": null}", "/composition");
		expectRejected(offer, "{\"presentationTag\": \"Changed\", \"basePrice\": null}", "/basePrice");
		expectRejected(offer, "{\"presentationTag\": null}", "/presentationTag");
		expectRejected(offer, "{\"presentationTag\": \"Changed\", \"imageId\": null}", "/imageId");
		expectUnchanged(offer);
	}

	@Test
	void inventoryIsConsultedOnlyForNewArticlesOrQuantitiesAndOncePerArticle() throws Exception {
		for (int i = 0; i < 100; i++) {
			INVENTORY.add("Filler " + i, "g");
		}
		InventoryItem cheddar = INVENTORY.add("Cheddar", "kg");
		INVENTORY.clearRequests();

		// Even with a large catalog, the repeated article is fetched directly only once.
		String id = create(offerWith(option(cheddar.id()), option(cheddar.id())));
		assertEquals(List.of("GET /items/" + cheddar.id()), INVENTORY.requests());

		String json = read(id);
		String slot = JsonPath.read(json, "$.data.composition.slots[0].slotId");
		String first = JsonPath.read(json, "$.data.composition.slots[0].options[0].optionId");
		String second = JsonPath.read(json, "$.data.composition.slots[0].options[1].optionId");
		INVENTORY.clearRequests();
		patchOffer(id, etag(id), """
				{"composition": {"slots": [{"slotId": "%s", "options": [
				  {"optionId": "%s", "sourceType": "INVENTORY_ITEM", "displayName": "Cheese",
				   "status": "INACTIVE"},
				  {"optionId": "%s", "sourceType": "INVENTORY_ITEM"}]}]}}
				""".formatted(slot, first, second))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].inventoryItemId").value(cheddar.id()))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].displayName").value("Cheese"));
		assertEquals(List.of(), INVENTORY.requests());

		// Changing the quantity consults Inventory again (RF-INTG-01.CA1).
		patchOffer(id, etag(id), """
				{"composition": {"slots": [{"slotId": "%s", "options": [
				  {"optionId": "%s", "sourceType": "INVENTORY_ITEM", "quantity": 300}]}]}}
				""".formatted(slot, first))
				.andExpect(status().isOk());
		assertEquals(List.of("GET /items/" + cheddar.id()), INVENTORY.requests());
	}

	/** Only Inventory confirming that the article does not exist is a 422; not knowing is a 502. */
	@Test
	void anArticleThatInventoryConfirmsAsMissingIsRejectedWith422AndNothingChanges() throws Exception {
		String id = create(offerBody("Individual", "180"));
		String json = read(id);
		String slot = JsonPath.read(json, "$.data.composition.slots[0].slotId");
		String option = JsonPath.read(json, "$.data.composition.slots[0].options[0].optionId");
		String etag = etag(id);
		INVENTORY.reset();
		INVENTORY.fail(404, "{\"error\": {\"message\": \"No se encontró el recurso solicitado.\"}}");

		expectViolation(createOffer(entryId, offerBody("Other", "10")),
				"/composition/slots/0/options/0/inventoryItemId");
		expectViolation(patchOffer(id, etag, """
				{"basePrice": 1, "composition": {"slots": [{"slotId": "%s", "options": [
				  {"optionId": "%s", "sourceType": "INVENTORY_ITEM", "inventoryItemId": "gone"}]}]}}
				""".formatted(slot, option)), "/composition/slots/0/options/0/inventoryItemId");

		assertEquals(1, offerRepository.count());
		mockMvc.perform(get(OFFERS + "/" + id))
				.andExpect(header().string(HttpHeaders.ETAG, etag))
				.andExpect(jsonPath("$.data.basePrice").value(180));
	}

	@Test
	void theSameRequestCanBeRetriedOnceInventoryRecovers() throws Exception {
		String key = UUID.randomUUID().toString();
		String body = offerBody("Individual", "180");
		INVENTORY.fail(503, "{}");
		createOfferWithKey(key, body).andExpect(status().isBadGateway());
		assertEquals(0, offerRepository.count());
		INVENTORY.reset();
		INVENTORY.fail(404, "{\"error\": {\"message\": \"No\"}}");
		createOfferWithKey(key, body).andExpect(status().isUnprocessableContent());
		assertEquals(0, offerRepository.count());

		INVENTORY.reset();
		INVENTORY.add(POTATOES);
		createOfferWithKey(key, body).andExpect(status().isCreated());

		assertEquals(1, offerRepository.count());
	}

	@Test
	@DisplayName("TC-OPC-08-CA3: the option takes the unit of Inventory, also when only its quantity changes")
	void theOptionTakesTheUnitOfInventory() throws Exception {
		String id = create(offerBody("Individual", "180"));
		assertEquals("g", storedUnit(id));
		String json = read(id);
		String slot = JsonPath.read(json, "$.data.composition.slots[0].slotId");
		String option = JsonPath.read(json, "$.data.composition.slots[0].options[0].optionId");
		INVENTORY.reset();
		INVENTORY.add(new InventoryItem(POTATOES.id(), POTATOES.name(), "kg"));

		patchOffer(id, etag(id), """
				{"composition": {"slots": [{"slotId": "%s", "options": [
				  {"optionId": "%s", "sourceType": "INVENTORY_ITEM", "quantity": 0.5}]}]}}
				""".formatted(slot, option))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].quantity").value(0.5));

		assertEquals(List.of("GET /items/" + POTATOES.id()), INVENTORY.requests());
		assertEquals("kg", storedUnit(id));
	}

	@Test
	@DisplayName("TC-GEN-03-CA4: the offer fields are reported before an invalid composition")
	void theOfferFieldsAreCheckedBeforeTheComposition() throws Exception {
		String noComposition = "\"composition\": {\"slots\": []}";
		String body = offerBody("Individual", "180");
		String invalidComposition = body.substring(0, body.indexOf("\"composition\"")) + noComposition + "}";

		expectViolation(createOffer(entryId, invalidComposition.replace("\"presentationTag\": \"Individual\", ", "")),
				"/presentationTag");
		expectViolation(createOffer(entryId, invalidComposition.replace("\"basePrice\": 180, ", "")), "/basePrice");
		expectViolation(createOffer(entryId, invalidComposition.replaceFirst(IMAGE_FIELD, "")),
				"/imageId");
	}

	private String storedUnit(String offerId) {
		return new TransactionTemplate(transactionManager).execute(_ -> offerService.get(UUID.fromString(offerId))
				.getSlots().getFirst().getOptions().getFirst().getUnit());
	}

	@Test
	@DisplayName("TC-INTG-01-CA3: Inventory not answering rejects the write, also a change of quantity alone")
	void anInventoryFailureRejectsTheWriteWithoutChanges() throws Exception {
		String id = create(offerBody("Individual", "180"));
		String json = read(id);
		String slot = JsonPath.read(json, "$.data.composition.slots[0].slotId");
		String option = JsonPath.read(json, "$.data.composition.slots[0].options[0].optionId");
		String etag = etag(id);
		String quantityChange = """
				{"basePrice": 1, "composition": {"slots": [{"slotId": "%s", "options": [
				  {"optionId": "%s", "sourceType": "INVENTORY_ITEM", "quantity": 300}]}]}}
				""".formatted(slot, option);

		for (int failure : List.of(401, 403, 429, 500, 503)) {
			INVENTORY.fail(failure, "{\"error\": {\"message\": \"No\"}}");
			expectBadGateway(createOffer(entryId, offerBody("Other", "10")));
			expectBadGateway(patchOffer(id, etag, quantityChange));
		}
		// A 404 that is not the answer of Inventory for a missing article confirms nothing.
		for (String notFound : List.of("", "not json", "{\"error\": \"Not Found\"}")) {
			INVENTORY.fail(404, notFound);
			expectBadGateway(createOffer(entryId, offerBody("Other", "10")));
			expectBadGateway(patchOffer(id, etag, quantityChange));
		}
		for (String invalid : List.of("not json", "{\"data\": []}", "{\"meta\": {\"totalPages\": 1}}",
				"{\"data\": [{\"id\": \"" + POTATOES.id() + "\"}], \"meta\": {\"totalPages\": 1}}")) {
			INVENTORY.fail(200, invalid);
			expectBadGateway(createOffer(entryId, offerBody("Other", "10")));
			expectBadGateway(patchOffer(id, etag, quantityChange));
		}
		INVENTORY.reset();
		INVENTORY.add(POTATOES);
		INVENTORY.answerSlowly();
		expectBadGateway(createOffer(entryId, offerBody("Other", "10")));
		expectBadGateway(patchOffer(id, etag, quantityChange));

		assertEquals(1, offerRepository.count());
		mockMvc.perform(get(OFFERS + "/" + id))
				.andExpect(header().string(HttpHeaders.ETAG, etag))
				.andExpect(jsonPath("$.data.basePrice").value(180));
	}

	@Test
	void aConcurrentCompositionChangeThatPassedTheEtagCheckFailsOnCommit() throws Exception {
		String id = create(offerBody("Individual", "180"));
		String json = read(id);
		String slot = JsonPath.read(json, "$.data.composition.slots[0].slotId");
		String option = JsonPath.read(json, "$.data.composition.slots[0].options[0].optionId");
		UUID offerId = UUID.fromString(id);
		TransactionTemplate slowRequest = new TransactionTemplate(transactionManager);
		TransactionTemplate fastRequest = new TransactionTemplate(transactionManager);
		fastRequest.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

		// Only options change, so the offer row is not written until the version increment on commit.
		assertThrows(OptimisticLockingFailureException.class, () -> slowRequest.executeWithoutResult(_ -> {
			offerRepository.findById(offerId).orElseThrow();
			fastRequest.executeWithoutResult(_ -> offerService.update(offerId, 0, input(optionStatus(slot, option,
					"INACTIVE"))));
			offerService.update(offerId, 0, input(optionStatus(slot, option, "ACTIVE")));
		}));

		mockMvc.perform(get(OFFERS + "/" + id))
				.andExpect(header().string(HttpHeaders.ETAG, startsWith("\"rev-1-")))
				.andExpect(jsonPath("$.data.composition.slots[0].options[0].status").value("INACTIVE"));
	}

	@Test
	@DisplayName("TC-COMP-12-CA1: excludeArchivedEntries leaves out the offers of ARCHIVED entries")
	void listCanExcludeTheOffersOfArchivedEntries() throws Exception {
		String kept = create(offerBody("Individual", "180"));
		CatalogEntry old = entryRepository.save(new CatalogEntry(1L, "Old burger", "Archived", imageId, List.of()));
		String archived = JsonPath.read(createOffer(old.getId(), offerBody("Family", "300"))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.data.id");
		old.update(null, null, null, EntryStatus.ARCHIVED);
		entryRepository.save(old);

		mockMvc.perform(get(OFFERS)).andExpect(jsonPath("$.data[*].id", containsInAnyOrder(kept, archived)));
		mockMvc.perform(get(OFFERS).param("excludeArchivedEntries", "true"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.data[*].id", contains(kept)))
				.andExpect(jsonPath("$.meta.total").value(1));
	}

	@Test
	void listingLoadsEntriesSlotsAndImageVersionsInBatches() throws Exception {
		for (int i = 0; i < 5; i++) {
			UUID entry = entryRepository.save(new CatalogEntry(1L, "Entry " + i, "Tasty", imageId, List.of())).getId();
			createOffer(entry, offerBody("Individual", "10")).andExpect(status().isCreated());
		}
		Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
		statistics.clear();

		mockMvc.perform(get(OFFERS)).andExpect(jsonPath("$.data", hasSize(5)));

		// The page, entries, slots, options for isAvailable, and one batch of image versions.
		assertEquals(5, statistics.getPrepareStatementCount());
	}

	private void expectRejected(String id, String etag, String json, String path) throws Exception {
		expectViolation(patchOffer(id, etag, json), path);
		assertEquals(etag, etag(id));
	}

	/** An offer with two options in one slot, whose rejected updates must leave it as it was. */
	private Rejectable offerToReject() throws Exception {
		String id = create(offerWith(option(POTATOES.id()), option(JUICE.id())));
		String json = read(id);
		return new Rejectable(id, etag(id), JsonPath.read(json, "$.data.composition.slots[0].slotId"),
				JsonPath.read(json, "$.data.composition.slots[0].options[0].optionId"));
	}

	/** Neither the data nor the revision of the offer changed. */
	private void expectUnchanged(Rejectable offer) throws Exception {
		mockMvc.perform(get(OFFERS + "/" + offer.id()))
				.andExpect(header().string(HttpHeaders.ETAG, offer.etag()))
				.andExpect(jsonPath("$.data.presentationTag").value("Individual"))
				.andExpect(jsonPath("$.data.composition.slots[0].options", hasSize(2)));
	}

	private void expectRejected(Rejectable offer, String json, String path) throws Exception {
		expectRejected(offer.id(), offer.etag(), json, path);
	}

	private record Rejectable(String id, String etag, String slot, String option) {
	}

	private static void expectViolation(ResultActions result, String path) throws Exception {
		result.andExpect(status().isUnprocessableContent()).andExpect(jsonPath(VIOLATION_PATH).value(path));
	}

	private static void expectBadGateway(ResultActions result) throws Exception {
		result.andExpect(status().isBadGateway()).andExpect(jsonPath("$.error.message").exists());
	}

	private String create(String json) throws Exception {
		return JsonPath.read(createOffer(entryId, json).andExpect(status().isCreated())
				.andReturn().getResponse().getContentAsString(), "$.data.id");
	}

	private String read(String id) throws Exception {
		return mockMvc.perform(get(OFFERS + "/" + id)).andReturn().getResponse().getContentAsString();
	}

	private String etag(String id) throws Exception {
		MvcResult result = mockMvc.perform(get(OFFERS + "/" + id)).andReturn();
		return result.getResponse().getHeader(HttpHeaders.ETAG);
	}

	private ResultActions createOffer(UUID entry, String json) throws Exception {
		return mockMvc.perform(post("/api/v1/menu/entries/" + entry + "/offers").header("Idempotency-Key", UUID.randomUUID())
				.contentType(MediaType.APPLICATION_JSON).content(json));
	}

	private ResultActions createOfferWithKey(String key, String json) throws Exception {
		return mockMvc.perform(post("/api/v1/menu/entries/" + entryId + "/offers").header("Idempotency-Key", key)
				.contentType(MediaType.APPLICATION_JSON).content(json));
	}

	private ResultActions patchOffer(String id, String ifMatch, String json) throws Exception {
		return mockMvc.perform(patch(OFFERS + "/" + id).header("Idempotency-Key", UUID.randomUUID()).header(HttpHeaders.IF_MATCH, ifMatch)
				.contentType(MediaType.APPLICATION_JSON).content(json));
	}

	private OfferInput input(String json) {
		return jsonMapper.readValue(json, OfferInput.class);
	}

	private static String optionStatus(String slot, String option, String status) {
		return """
				{"composition": {"slots": [{"slotId": "%s", "options": [%s]}]}}
				""".formatted(slot, existing(option, ", \"status\": \"" + status + "\""));
	}

	/** An image without owner: each offer needs its own. */
	private UUID newImage() {
		try {
			return imageRepository.save(new Image("image/png", png())).getId();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static String withImage(String body, UUID image) {
		return body.replaceFirst(IMAGE_FIELD, "\"imageId\": \"" + image + "\", ");
	}

	/** Shaped like the contract example of POST: the server assigns every id and status. */
	private String offerBody(String tag, String price) {
		return """
				{"presentationTag": "%s", "basePrice": %s, "imageId": "%s", "composition": {"slots": [
				  {"name": "Side", "quantity": 1, "course": "entrada", "options": [%s]}]}}
				""".formatted(tag, price, newImage(), option(POTATOES.id()));
	}

	private String offerWith(String... options) {
		return """
				{"presentationTag": "Individual", "basePrice": 180, "imageId": "%s", "composition": {"slots": [
				  {"name": "Side", "quantity": 1, "options": [%s]}]}}
				""".formatted(newImage(), String.join(", ", options));
	}

	/** A new option of POST ({@code InventoryItemSlotOptionInput}). */
	private static String option(String item) {
		String name = item.equals(JUICE.id()) ? "Juice" : "Fries";
		return """
				{"displayName": "%s", "sourceType": "INVENTORY_ITEM", "inventoryItemId": "%s", "quantity": 200}"""
				.formatted(name, item);
	}

	/** A new option of PATCH, which also requires its status. */
	private static String newOption(String item) {
		return option(item).replace("\"sourceType\"", "\"status\": \"ACTIVE\", \"sourceType\"");
	}

	/** An existing option of PATCH, with the given extra fields. */
	private static String existing(String option, String fields) {
		return "{\"optionId\": \"" + option + "\", \"sourceType\": \"INVENTORY_ITEM\"" + fields + "}";
	}

	private static byte[] png() throws IOException {
		try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
			ImageIO.write(new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), "png", output);
			return output.toByteArray();
		}
	}

}
