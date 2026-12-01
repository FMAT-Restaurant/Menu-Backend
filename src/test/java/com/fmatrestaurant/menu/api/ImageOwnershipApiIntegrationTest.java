package com.fmatrestaurant.menu.api;

import static com.fmatrestaurant.menu.api.ContractValidation.conformsToContract;
import static com.fmatrestaurant.menu.api.ContractValidation.conformsToContractWithoutDomainCode;
import static org.awaitility.Awaitility.await;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.fmatrestaurant.menu.ImageFixtures;
import com.fmatrestaurant.menu.InventoryStub;
import com.fmatrestaurant.menu.TestSecurityConfiguration;
import com.fmatrestaurant.menu.TestcontainersConfiguration;
import com.fmatrestaurant.menu.application.service.CatalogEntryService;
import com.fmatrestaurant.menu.domain.model.ImageOwnerType;
import com.fmatrestaurant.menu.domain.model.InventoryItem;
import com.fmatrestaurant.menu.infrastructure.repository.CatalogEntryRepository;
import com.fmatrestaurant.menu.infrastructure.repository.CatalogOfferRepository;
import com.fmatrestaurant.menu.infrastructure.repository.ImageRepository;
import com.jayway.jsonpath.JsonPath;

/** Exclusive ownership of images and their deletion with their owner, against PostgreSQL. Requires Docker. */
@Import({ TestcontainersConfiguration.class, TestSecurityConfiguration.class })
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@AutoConfigureMockMvc
class ImageOwnershipApiIntegrationTest {

	private static final String MENU = "/api/v1/menu";

	private static final String IMAGES = MENU + "/media/images";

	private static final String ENTRIES = MENU + "/entries";

	private static final String OFFERS = MENU + "/offers";

	private static final InventoryStub INVENTORY = InventoryStub.INSTANCE;

	private static final InventoryItem MEAT = new InventoryItem("CARNE-150G", "Carne", "g");

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private CatalogEntryRepository entryRepository;

	@Autowired
	private CatalogEntryService entryService;

	@Autowired
	private CatalogOfferRepository offerRepository;

	@Autowired
	private ImageRepository imageRepository;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private String entryImage;

	private String entry;

	private String offerImage;

	private String offer;

	@DynamicPropertySource
	static void inventory(DynamicPropertyRegistry registry) {
		InventoryStub.register(registry);
	}

	@BeforeEach
	void setUp() throws Exception {
		INVENTORY.reset();
		INVENTORY.add(MEAT);
		offerRepository.deleteAll();
		entryRepository.deleteAll();
		imageRepository.deleteAll();
		entryImage = upload();
		entry = newEntry(entryImage);
		offerImage = upload();
		offer = id(createOffer(entry, offerImage).andExpect(status().isCreated()));
	}

	@Test
	@DisplayName("TC-IMG-04-CA1: an associated image cannot be associated with another resource")
	void anAssociatedImageIsRejected() throws Exception {
		String otherEntry = newEntry(upload());

		for (String used : new String[] { entryImage, offerImage }) {
			createEntry(used).andExpect(status().isConflict()).andExpect(conformsToContractWithoutDomainCode());
			createOffer(entry, used).andExpect(status().isConflict()).andExpect(conformsToContractWithoutDomainCode());
			createOffer(otherEntry, used).andExpect(status().isConflict()).andExpect(conformsToContractWithoutDomainCode());
		}

		assertEquals(2, entryRepository.count());
		assertEquals(1, offerRepository.count());
		assertOwner(entryImage, ImageOwnerType.ENTRY, entry);
		assertOwner(offerImage, ImageOwnerType.OFFER, offer);
	}

	/**
	 * Another transaction claims the image and has not committed, so the request passes the first check and waits in
	 * its own claim.
	 */
	@ParameterizedTest
	@EnumSource(ImageOwnerType.class)
	@DisplayName("TC-IMG-04-CA1: a creation that loses a concurrent claim answers 409 and saves nothing")
	void aConcurrentClaimIsRejected(ImageOwnerType kind) throws Exception {
		String image = upload();
		CompletableFuture<ResultActions> loser = new CompletableFuture<>();
		String winner = new TransactionTemplate(transactionManager).execute(_ -> {
			var entryWithImage = entryService.create("Winner", "Tasty", null, UUID.fromString(image));
			startAndAwaitBlockedRequest(loser,
					() -> kind == ImageOwnerType.ENTRY ? createEntry(image) : createOffer(entry, image));
			return entryWithImage.getId().toString();
		});

		loser.get(10, TimeUnit.SECONDS).andExpect(status().isConflict()).andExpect(conformsToContractWithoutDomainCode());
		assertEquals(2, entryRepository.count());
		assertEquals(1, offerRepository.count());
		assertEquals(1, jdbcTemplate.queryForObject("select count(*) from catalog_offer_revision where entry_id = ?",
				Long.class, UUID.fromString(entry)));
		assertOwner(image, ImageOwnerType.ENTRY, winner);
	}

	@Test
	void aRejectedCreationDoesNotClaimTheImage() throws Exception {
		String image = upload();

		createOffer(entry, image, "unknown-item").andExpect(status().isUnprocessableContent());

		createOffer(entry, image).andExpect(status().isCreated());
	}

	@Test
	@DisplayName("TC-IMG-04-CA3a: deleting an offer deletes its image")
	void deletingAnOfferDeletesItsImage() throws Exception {
		mockMvc.perform(delete(OFFERS + "/" + offer).header(HttpHeaders.IF_MATCH, "\"rev-999\""))
				.andExpect(status().isPreconditionFailed());
		assertImageExists(offerImage);

		deleteResource(OFFERS + "/" + offer);

		assertImageGone(offerImage);
		assertImageExists(entryImage);
	}

	@Test
	@DisplayName("TC-IMG-04-CA3b: deleting an entry deletes its image and those of its offers")
	void deletingAnEntryDeletesItsImagesAndThoseOfItsOffers() throws Exception {
		String secondImage = upload();
		createOffer(entry, secondImage).andExpect(status().isCreated());
		String keptImage = upload();
		newEntry(keptImage);
		String unowned = upload();
		mockMvc.perform(delete(ENTRIES + "/" + entry).header(HttpHeaders.IF_MATCH, etag(ENTRIES + "/" + entry)))
				.andExpect(status().isConflict());
		assertImageExists(entryImage);
		assertImageExists(offerImage);
		archive(entry);

		deleteResource(ENTRIES + "/" + entry);

		assertImageGone(entryImage);
		assertImageGone(offerImage);
		assertImageGone(secondImage);
		assertImageExists(keptImage);
		assertImageExists(unowned);
	}

	@Test
	void retriesEntryDeletionWhenAnOfferCommitsAfterTheImagesWereLocked() throws Exception {
		String path = ENTRIES + "/" + entry;
		String lateImage = upload();
		CompletableFuture<ResultActions> deletion = new CompletableFuture<>();
		new TransactionTemplate(transactionManager).executeWithoutResult(_ -> {
			try {
				createOffer(entry, lateImage).andExpect(status().isCreated());
				archive(entry);
				String archivedEtag = etag(path);
				startAndAwaitBlockedRequest(deletion,
						() -> mockMvc.perform(delete(path).header(HttpHeaders.IF_MATCH, archivedEtag)));
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});

		deletion.get(10, TimeUnit.SECONDS).andExpect(status().isConflict()).andExpect(conformsToContractWithoutDomainCode());
		assertImageExists(lateImage);
		deleteResource(path);
		assertImageGone(lateImage);
	}

	@Test
	@DisplayName("TC-ENT-07-CA3: each deleted offer loses its composition and image, and the entry its image")
	void deletingAnEntryDeletesTheCompositionsAndImages() throws Exception {
		archive(entry);
		assertImageExists(entryImage);
		assertImageExists(offerImage);

		deleteResource(ENTRIES + "/" + entry);

		mockMvc.perform(get(ENTRIES + "/" + entry)).andExpect(status().isNotFound())
				.andExpect(conformsToContract());
		mockMvc.perform(get(OFFERS + "/" + offer)).andExpect(status().isNotFound())
				.andExpect(conformsToContract());
		assertEquals(0, count("composition_slot"));
		assertEquals(0, count("slot_option"));
		assertImageGone(entryImage);
		assertImageGone(offerImage);
		assertEquals(0, imageRepository.count());
	}

	private String upload() throws Exception {
		return id(mockMvc.perform(multipart(IMAGES)
				.file(new MockMultipartFile("file", "image.png", MediaType.IMAGE_PNG_VALUE, ImageFixtures.png()))
				.header("Idempotency-Key", UUID.randomUUID())).andExpect(status().isCreated()));
	}

	private ResultActions createEntry(String image) throws Exception {
		return mockMvc.perform(post(ENTRIES).header("Idempotency-Key", UUID.randomUUID())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"brandName\": \"Burger\", \"description\": \"Tasty\", \"imageId\": \"" + image + "\"}"));
	}

	private String newEntry(String image) throws Exception {
		return id(createEntry(image).andExpect(status().isCreated()).andExpect(conformsToContract()));
	}

	private ResultActions createOffer(String entryId, String image) throws Exception {
		return createOffer(entryId, image, MEAT.id());
	}

	private ResultActions createOffer(String entryId, String image, String item) throws Exception {
		return mockMvc.perform(post(ENTRIES + "/" + entryId + "/offers").header("Idempotency-Key", UUID.randomUUID())
				.contentType(MediaType.APPLICATION_JSON).content("""
						{"presentationTag": "Individual", "basePrice": 180, "imageId": "%s", "composition": {"slots": [
						  {"name": "Main", "quantity": 1, "options": [{"displayName": "Meat",
						   "sourceType": "INVENTORY_ITEM", "inventoryItemId": "%s", "quantity": 150}]}]}}
						""".formatted(image, item)));
	}

	private void archive(String entryId) throws Exception {
		mockMvc.perform(patch(ENTRIES + "/" + entryId).header(HttpHeaders.IF_MATCH, etag(ENTRIES + "/" + entryId))
				.contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"ARCHIVED\"}"))
				.andExpect(status().isOk());
	}

	private void deleteResource(String path) throws Exception {
		mockMvc.perform(delete(path).header(HttpHeaders.IF_MATCH, etag(path)))
				.andExpect(status().isNoContent())
				.andExpect(header().doesNotExist(HttpHeaders.ETAG))
				.andExpect(content().string(""))
				.andExpect(conformsToContract());
	}

	private String etag(String path) throws Exception {
		return mockMvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse()
				.getHeader(HttpHeaders.ETAG);
	}

	private void startAndAwaitBlockedRequest(CompletableFuture<ResultActions> response,
			Callable<ResultActions> request) {
		Integer backend = jdbcTemplate.queryForObject("select pg_backend_pid()", Integer.class);
		CompletableFuture.runAsync(() -> {
			try {
				response.complete(request.call());
			} catch (Exception e) {
				response.completeExceptionally(e);
			}
		});
		await().atMost(Duration.ofSeconds(10)).until(() -> jdbcTemplate.queryForObject("""
				select exists (select 1 from pg_stat_activity where datname = current_database()
					and wait_event_type = 'Lock' and ? = any(pg_blocking_pids(pid)))
				""", Boolean.class, backend));
	}

	private void assertImageExists(String image) throws Exception {
		mockMvc.perform(get(IMAGES + "/" + image)).andExpect(status().isOk()).andExpect(conformsToContract());
	}

	/** Neither the metadata nor the stored file remain. */
	private void assertImageGone(String image) throws Exception {
		mockMvc.perform(get(IMAGES + "/" + image)).andExpect(status().isNotFound()).andExpect(conformsToContract());
		mockMvc.perform(get(IMAGES + "/" + image + "/file")).andExpect(status().isNotFound());
		assertFalse(imageRepository.existsById(UUID.fromString(image)));
	}

	private void assertOwner(String image, ImageOwnerType type, String owner) {
		var stored = imageRepository.findById(UUID.fromString(image)).orElseThrow();
		assertEquals(type, stored.getOwnerType());
		assertEquals(UUID.fromString(owner), stored.getOwnerId());
	}

	private long count(String fromClause) {
		return jdbcTemplate.queryForObject("select count(*) from " + fromClause, Long.class);
	}

	private static String id(ResultActions result) throws Exception {
		return JsonPath.read(result.andReturn().getResponse().getContentAsString(), "$.data.id");
	}

}
