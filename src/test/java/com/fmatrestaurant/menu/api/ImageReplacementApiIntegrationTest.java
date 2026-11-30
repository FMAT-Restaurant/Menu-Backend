package com.fmatrestaurant.menu.api;

import static com.fmatrestaurant.menu.TestTokens.bearer;
import static com.fmatrestaurant.menu.api.ContractValidation.conformsToContract;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import com.fmatrestaurant.menu.ImageFixtures;
import com.fmatrestaurant.menu.InventoryStub;
import com.fmatrestaurant.menu.TestTokens;
import com.fmatrestaurant.menu.TestcontainersConfiguration;
import com.fmatrestaurant.menu.domain.model.InventoryItem;
import com.fmatrestaurant.menu.infrastructure.repository.CatalogEntryRepository;
import com.fmatrestaurant.menu.infrastructure.repository.CatalogOfferRepository;
import com.fmatrestaurant.menu.infrastructure.repository.ImageRepository;
import com.jayway.jsonpath.JsonPath;

/**
 * BE-17: replaceMenuImageFile and what a replacement changes elsewhere, against PostgreSQL (Testcontainers).
 * Every request sends its own JWT. The responses of the contract are validated against it; the public image
 * files are not part of it. Requires Docker.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@AutoConfigureMockMvc
class ImageReplacementApiIntegrationTest {

	private static final String MENU = "/api/v1/menu";

	private static final String IMAGES = MENU + "/media/images";

	private static final String ENTRIES = MENU + "/entries";

	private static final String OFFERS = MENU + "/offers";

	private static final String PNG = MediaType.IMAGE_PNG_VALUE;

	private static final String JPEG = MediaType.IMAGE_JPEG_VALUE;

	private static final String WEBP = "image/webp";

	private static final InventoryStub INVENTORY = InventoryStub.INSTANCE;

	private static final InventoryItem MEAT = new InventoryItem("INV-" + UUID.randomUUID(), "Meat", "g");

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private CatalogEntryRepository entryRepository;

	@Autowired
	private CatalogOfferRepository offerRepository;

	@Autowired
	private ImageRepository imageRepository;

	/** The file of the base entry and of the base offer before any replacement. */
	private final byte[] original = ImageFixtures.jpeg();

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
		entryImage = upload(original);
		entry = newEntry(entryImage);
		offerImage = upload(original);
		offer = newOffer(entry, offerImage);
	}

	@Test
	@DisplayName("TC-IMG-04-CA2: the replacement removes the previous file and keeps the id")
	void replacementRemovesThePreviousFile() throws Exception {
		Snapshot before = image(entryImage);
		assertArrayEquals(original, file(before.url()));
		byte[] png = ImageFixtures.png();

		Snapshot after = snapshot(replace(entryImage, before.etag(), PNG, png).andExpect(status().isOk()));

		assertEquals(entryImage, after.id());
		assertNotEquals(before.etag(), after.etag());
		assertNotEquals(before.url(), after.url());
		assertEquals(after, image(entryImage));
		assertGone(before.url());
		assertGone(before.thumbnailUrl());
		assertArrayEquals(png, file(after.url()));
		assertArrayEquals(png, file(after.thumbnailUrl()));
		assertEquals(2, imageRepository.count());
	}

	@Test
	@DisplayName("TC-IMG-05-CA1: the replacement keeps the id and links to the new file")
	void replacementKeepsTheIdAndLinksTheNewFile() throws Exception {
		Snapshot before = image(entryImage);
		byte[] webp = ImageFixtures.webp();

		Snapshot after = snapshot(replace(entryImage, before.etag(), WEBP, webp).andExpect(status().isOk()));

		assertEquals(entryImage, after.id());
		assertNotEquals(before.etag(), after.etag());
		assertNotEquals(before.url(), after.url());
		assertNotEquals(before.thumbnailUrl(), after.thumbnailUrl());
		assertEquals(after, image(entryImage));
		send(get(ENTRIES + "/" + entry)).andExpect(status().isOk())
				.andExpect(conformsToContract())
				.andExpect(jsonPath("$.data.image.id").value(entryImage))
				.andExpect(jsonPath("$.data.image.url").value(after.url()));
		mockMvc.perform(get(URI.create(after.url()))).andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.CONTENT_TYPE, WEBP));
		assertArrayEquals(webp, file(after.url()));
	}

	static Stream<Arguments> invalidFiles() {
		return Stream.of(Arguments.of("IMG-GIF", "image/gif", ImageFixtures.gif()),
				Arguments.of("IMG-11MIB", JPEG, ImageFixtures.tooBig()),
				Arguments.of("IMG-4097", PNG, ImageFixtures.tooWide()),
				Arguments.of("IMG-FALSO", JPEG, ImageFixtures.text()),
				Arguments.of("IMG-CORRUPTO", JPEG, ImageFixtures.truncatedJpeg()));
	}

	@ParameterizedTest(name = "TC-IMG-05-CA2: {0} is rejected")
	@MethodSource("invalidFiles")
	@DisplayName("TC-IMG-05-CA2: the new file is validated as in the upload")
	void theNewFileIsValidated(String fixture, String contentType, byte[] bytes) throws Exception {
		Snapshot before = image(entryImage);

		replace(entryImage, before.etag(), contentType, bytes)
				.andExpect(status().isUnprocessableContent())
				.andExpect(conformsToContract())
				.andExpect(jsonPath("$.error.details.violations[0].path").value("/file"));

		assertEquals(before, image(entryImage), fixture);
		assertArrayEquals(original, file(before.url()), fixture);
	}

	@Test
	@DisplayName("TC-IMG-05-CA3: the previous file of an offer image is removed")
	void thePreviousFileOfAnOfferImageIsRemoved() throws Exception {
		Snapshot before = image(offerImage);
		assertArrayEquals(original, file(before.url()));

		Snapshot after = snapshot(replace(offerImage, before.etag(), PNG, ImageFixtures.png())
				.andExpect(status().isOk()));

		assertEquals(offerImage, after.id());
		assertNotEquals(before.url(), after.url());
		assertGone(before.url());
		assertGone(before.thumbnailUrl());
	}

	@Test
	@DisplayName("TC-IMG-05-CA4: a rejection keeps the current file")
	void aRejectionKeepsTheCurrentFile() throws Exception {
		byte[] current = ImageFixtures.png();
		Snapshot before = snapshot(replace(entryImage, image(entryImage).etag(), PNG, current)
				.andExpect(status().isOk()));

		replace(entryImage, before.etag(), JPEG, ImageFixtures.truncatedJpeg())
				.andExpect(status().isUnprocessableContent())
				.andExpect(conformsToContract())
				.andExpect(jsonPath("$.error.details.violations").isNotEmpty());

		assertEquals(before, image(entryImage));
		assertArrayEquals(current, file(before.url()));
		assertArrayEquals(current, file(before.thumbnailUrl()));
	}

	@Test
	@DisplayName("TC-IMG-05-CA5a: a replacement without If-Match is rejected")
	void aReplacementWithoutIfMatchIsRejected() throws Exception {
		Snapshot before = image(entryImage);

		replace(entryImage, null, PNG, ImageFixtures.png())
				.andExpect(status().isPreconditionRequired())
				.andExpect(conformsToContract())
				.andExpect(jsonPath("$.error.message").isNotEmpty());

		assertEquals(before, image(entryImage));
	}

	@Test
	@DisplayName("TC-IMG-05-CA5b: a replacement with a stale ETag is rejected")
	void aReplacementWithAStaleEtagIsRejected() throws Exception {
		String stale = image(entryImage).etag();
		Snapshot current = snapshot(replace(entryImage, stale, WEBP, ImageFixtures.webp())
				.andExpect(status().isOk()));

		String entryTagWithSameRevision = Revisions.strong(1, "a");
		for (String ifMatch : List.of(stale, "W/" + current.etag(), entryTagWithSameRevision, "not an etag")) {
			replace(entryImage, ifMatch, PNG, ImageFixtures.png())
					.andExpect(status().isPreconditionFailed())
					.andExpect(conformsToContract())
					.andExpect(jsonPath("$.error.message").isNotEmpty());
		}

		assertEquals(current, image(entryImage));
	}

	@Test
	@DisplayName("TC-IMG-05-CA6a: the image of an archived entry is not replaced")
	void theImageOfAnArchivedEntryIsNotReplaced() throws Exception {
		assertArchivedOwnerRejects(entryImage);
	}

	@Test
	@DisplayName("TC-IMG-05-CA6b: the image of an offer of an archived entry is not replaced")
	void theImageOfAnOfferOfAnArchivedEntryIsNotReplaced() throws Exception {
		assertArchivedOwnerRejects(offerImage);
	}

	@Test
	@DisplayName("TC-GEN-02-CA3: every operation that requires a version is rejected without If-Match")
	void everyVersionedOperationRequiresIfMatch() throws Exception {
		String category = created(post(MENU + "/categories").contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\": \"Category " + UUID.randomUUID() + "\"}"));
		String recipe = created(post(MENU + "/recipes").contentType(MediaType.APPLICATION_JSON).content("""
				{"name": "Recipe %s", "description": "Test.", "instructions": "Cook.",
				 "ingredients": [{"inventoryItemId": "%s", "quantity": 100}]}
				""".formatted(UUID.randomUUID(), MEAT.id())));
		String archived = newEntry(upload(original));
		setEntryStatus(archived, "ARCHIVED");
		String source = newOffer(entry, upload(original));
		String deletable = newOffer(entry, upload(original));
		String offerBody = body(OFFERS + "/" + offer);
		String slot = JsonPath.read(offerBody, "$.data.composition.slots[0].slotId");
		String option = JsonPath.read(offerBody, "$.data.composition.slots[0].options[0].optionId");
		String newOption = """
				{"sourceType": "INVENTORY_ITEM", "inventoryItemId": "%s", "quantity": 100, "displayName": "Bread"}"""
				.formatted(MEAT.id());

		List<String> resources = List.of(MENU + "/categories/" + category, ENTRIES + "/" + entry,
				ENTRIES + "/" + archived, OFFERS + "/" + offer, OFFERS + "/" + deletable, OFFERS + "/" + source,
				MENU + "/recipes/" + recipe, IMAGES + "/" + entryImage);
		List<String> before = states(resources);

		List<AbstractMockHttpServletRequestBuilder<?>> requests = Stream.<AbstractMockHttpServletRequestBuilder<?>>of(
				json(patch(MENU + "/categories/" + category), "{\"name\": \"Edited category\"}"),
				delete(MENU + "/categories/" + category),
				json(patch(ENTRIES + "/" + entry), "{\"brandName\": \"Edited entry\"}"),
				json(patch(ENTRIES + "/" + entry), "{\"status\": \"ACTIVE\"}"),
				delete(ENTRIES + "/" + archived),
				offerPatch("{\"basePrice\": 195.0}"),
				offerPatch("{\"status\": \"ACTIVE\"}"),
				delete(OFFERS + "/" + deletable),
				offerPatch(optionsPatch(slot, """
						{"optionId": "%s", "sourceType": "INVENTORY_ITEM", "displayName": "Edited"}"""
						.formatted(option))),
				offerPatch(optionsPatch(slot, """
						{"optionId": "%s", "sourceType": "INVENTORY_ITEM", "status": "INACTIVE"}"""
						.formatted(option))),
				offerPatch(optionsPatch(slot, newOption)),
				offerPatch("""
						{"composition": {"slots": [{"slotId": "%s"}, {"name": "Drink", "quantity": 1,
						 "course": "bebida", "options": [%s]}]}}""".formatted(slot, newOption)),
				offerPatch("""
						{"composition": {"slots": [{"slotId": "%s"}, {"name": "Copy", "quantity": 1,
						 "options": [%s]}]}}""".formatted(slot, newOption)),
				json(patch(MENU + "/recipes/" + recipe), "{\"instructions\": \"New instructions.\"}"),
				delete(MENU + "/recipes/" + recipe),
				multipart(HttpMethod.PUT, IMAGES + "/" + entryImage)
						.file(new MockMultipartFile("file", "image.png", PNG, ImageFixtures.png())))
				.toList();
		for (AbstractMockHttpServletRequestBuilder<?> request : requests) {
			send(request).andExpect(status().isPreconditionRequired())
					.andExpect(conformsToContract())
					.andExpect(jsonPath("$.error.message").isNotEmpty());
		}

		assertEquals(before, states(resources));
	}

	@Test
	void replacingWithTheSameBytesStillChangesTheVersionAndTheUrl() throws Exception {
		Snapshot before = image(entryImage);

		Snapshot first = snapshot(replace(entryImage, before.etag(), JPEG, original).andExpect(status().isOk()));
		Snapshot second = snapshot(replace(entryImage, first.etag(), JPEG, original).andExpect(status().isOk()));

		assertEquals(3, Stream.of(before, first, second).map(Snapshot::etag).distinct().count());
		assertEquals(3, Stream.of(before, first, second).map(Snapshot::url).distinct().count());
		assertGone(before.url());
		assertGone(first.url());
		assertArrayEquals(original, file(second.url()));
		replace(entryImage, before.etag(), JPEG, original).andExpect(status().isPreconditionFailed());
	}

	@Test
	void onlyOneOfTwoConcurrentReplacementsWithTheSameVersionIsAccepted() throws Exception {
		String originalEtag = image(entryImage).etag();
		for (int round = 0; round < 5; round++) {
			String expectedEtag = image(entryImage).etag();
			CountDownLatch start = new CountDownLatch(1);
			try (var executor = Executors.newFixedThreadPool(2)) {
				List<CompletableFuture<MockHttpServletResponse>> writers = Stream
						.of(ImageFixtures.png(), ImageFixtures.webp())
						.map(bytes -> CompletableFuture.supplyAsync(
								concurrentReplacement(start, expectedEtag, bytes), executor))
						.toList();
				start.countDown();

				List<Integer> statuses = List.of(writers.get(0).get(30, TimeUnit.SECONDS).getStatus(),
						writers.get(1).get(30, TimeUnit.SECONDS).getStatus());

				assertEquals(List.of(200, 412), statuses.stream().sorted().toList(), "round " + round);
			}
		}
		Snapshot current = image(entryImage);
		assertNotEquals(originalEtag, current.etag());
		assertTrue(current.url().endsWith("?v=5"), "one accepted replacement per round: " + current.url());
	}

	@Test
	void conditionalReadsOfTheImageEntryAndOfferSeeTheReplacements() throws Exception {
		assertConditionalReadSeesTheReplacement(IMAGES + "/" + entryImage, "$.data.url", entryImage);
		assertConditionalReadSeesTheReplacement(ENTRIES + "/" + entry, "$.data.image.url", entryImage);
		assertConditionalReadSeesTheReplacement(OFFERS + "/" + offer, "$.data.image.url", offerImage);
	}

	@Test
	void listsAndTheCatalogShowTheNewUrls() throws Exception {
		setEntryStatus(entry, "ACTIVE");
		send(offerPatch("{\"status\": \"ACTIVE\"}").header(HttpHeaders.IF_MATCH, etagOf(OFFERS + "/" + offer)))
				.andExpect(status().isOk());
		String entryUrl = snapshot(replace(entryImage, etag(entryImage), PNG, ImageFixtures.png())
				.andExpect(status().isOk())).url();
		String offerUrl = snapshot(replace(offerImage, etag(offerImage), PNG, ImageFixtures.png())
				.andExpect(status().isOk())).url();

		send(get(ENTRIES)).andExpect(status().isOk()).andExpect(conformsToContract())
				.andExpect(jsonPath("$.data[0].image.url").value(entryUrl));
		send(get(OFFERS)).andExpect(status().isOk()).andExpect(conformsToContract())
				.andExpect(jsonPath("$.data[0].image.url").value(offerUrl));
		send(get(MENU + "/catalog")).andExpect(status().isOk()).andExpect(conformsToContract())
				.andExpect(jsonPath("$.data[0].image.url").value(entryUrl))
				.andExpect(jsonPath("$.data[0].offers[0].image.url").value(offerUrl));
	}

	@Test
	void theReplacementRequiresItsPermissionAndAnExistingImage() throws Exception {
		Snapshot before = image(entryImage);

		mockMvc.perform(replacement(entryImage, before.etag(), PNG, ImageFixtures.png()))
				.andExpect(status().isUnauthorized()).andExpect(conformsToContract());
		mockMvc.perform(replacement(entryImage, before.etag(), PNG, ImageFixtures.png())
				.header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.allBut("menu:images:write"))))
				.andExpect(status().isForbidden()).andExpect(conformsToContract());
		replace(UUID.randomUUID().toString(), before.etag(), PNG, ImageFixtures.png())
				.andExpect(status().isNotFound()).andExpect(conformsToContract());
		send(multipart(HttpMethod.PUT, IMAGES + "/" + entryImage).header(HttpHeaders.IF_MATCH, before.etag()))
				.andExpect(status().isUnprocessableContent()).andExpect(conformsToContract())
				.andExpect(jsonPath("$.error.details.violations[0].path").value("/file"));

		assertEquals(before, image(entryImage));
	}

	/** What getMenuImage and replaceMenuImageFile answer. */
	private record Snapshot(String id, String url, String thumbnailUrl, String etag) {
	}

	private void assertArchivedOwnerRejects(String imageId) throws Exception {
		setEntryStatus(entry, "ARCHIVED");
		Snapshot before = image(imageId);

		replace(imageId, before.etag(), PNG, ImageFixtures.png())
				.andExpect(status().isConflict())
				.andExpect(conformsToContract())
				.andExpect(jsonPath("$.error.code").value("IMAGE_OWNER_ARCHIVED"))
				.andExpect(jsonPath("$.error.message").isNotEmpty());

		assertEquals(before, image(imageId));
		assertArrayEquals(original, file(before.url()));
	}

	private void assertConditionalReadSeesTheReplacement(String path, String urlPath, String imageId)
			throws Exception {
		String etag = etagOf(path);
		String url = JsonPath.read(body(path), urlPath);
		send(get(path).header(HttpHeaders.IF_NONE_MATCH, etag)).andExpect(status().isNotModified())
				.andExpect(conformsToContract());

		replace(imageId, etag(imageId), PNG, ImageFixtures.png()).andExpect(status().isOk())
				.andExpect(conformsToContract());

		MockHttpServletResponse changed = send(get(path).header(HttpHeaders.IF_NONE_MATCH, etag))
				.andExpect(status().isOk()).andExpect(conformsToContract()).andReturn().getResponse();
		String newEtag = changed.getHeader(HttpHeaders.ETAG);
		assertNotEquals(etag, newEtag, path);
		assertNotEquals(url, JsonPath.<String>read(changed.getContentAsString(), urlPath), path);
		send(get(path).header(HttpHeaders.IF_NONE_MATCH, newEtag)).andExpect(status().isNotModified())
				.andExpect(conformsToContract());
	}

	private Supplier<MockHttpServletResponse> concurrentReplacement(CountDownLatch start,
			String etag, byte[] bytes) {
		String contentType = bytes[0] == 'R' ? WEBP : PNG;
		return () -> {
			try {
				start.await();
				return replace(entryImage, etag, contentType, bytes).andExpect(conformsToContract())
						.andReturn().getResponse();
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		};
	}

	/** A request with the TK-ADMIN credential. */
	private ResultActions send(AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
		return mockMvc.perform(request.header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.ADMIN)));
	}

	private static AbstractMockHttpServletRequestBuilder<?> replacement(String imageId, String ifMatch, String contentType,
			byte[] bytes) {
		AbstractMockHttpServletRequestBuilder<?> request = multipart(HttpMethod.PUT, IMAGES + "/" + imageId)
				.file(new MockMultipartFile("file", "image", contentType, bytes));
		return ifMatch == null ? request : request.header(HttpHeaders.IF_MATCH, ifMatch);
	}

	private ResultActions replace(String imageId, String ifMatch, String contentType, byte[] bytes)
			throws Exception {
		return send(replacement(imageId, ifMatch, contentType, bytes));
	}

	private static Snapshot snapshot(ResultActions result) throws Exception {
		MockHttpServletResponse response = result.andExpect(conformsToContract()).andReturn().getResponse();
		String body = response.getContentAsString();
		return new Snapshot(JsonPath.read(body, "$.data.id"), JsonPath.read(body, "$.data.url"),
				JsonPath.read(body, "$.data.thumbnailUrl"), response.getHeader(HttpHeaders.ETAG));
	}

	private Snapshot image(String imageId) throws Exception {
		return snapshot(send(get(IMAGES + "/" + imageId)).andExpect(status().isOk()));
	}

	private String etag(String imageId) {
		try {
			return image(imageId).etag();
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	/** The public file, read without a token. */
	private byte[] file(String url) throws Exception {
		return mockMvc.perform(get(URI.create(url))).andExpect(status().isOk())
				.andReturn().getResponse().getContentAsByteArray();
	}

	private void assertGone(String url) throws Exception {
		mockMvc.perform(get(URI.create(url))).andExpect(status().isNotFound());
	}

	private String body(String path) throws Exception {
		return send(get(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
	}

	private String etagOf(String path) throws Exception {
		return send(get(path)).andExpect(status().isOk()).andExpect(conformsToContract())
				.andReturn().getResponse().getHeader(HttpHeaders.ETAG);
	}

	/** The ETag and body of each resource; these reads are not what the test validates against the contract. */
	private List<String> states(List<String> paths) throws Exception {
		List<String> states = new ArrayList<>();
		for (String path : paths) {
			MockHttpServletResponse response = send(get(path)).andExpect(status().isOk()).andReturn().getResponse();
			states.add(response.getHeader(HttpHeaders.ETAG) + " " + response.getContentAsString());
		}
		return states;
	}

	private String upload(byte[] jpeg) throws Exception {
		return created(multipart(IMAGES).file(new MockMultipartFile("file", "image.jpg", JPEG, jpeg)));
	}

	/** Sends a creation and returns the id of what it created. */
	private String created(AbstractMockHttpServletRequestBuilder<?> request) throws Exception {
		String response = send(request.header("Idempotency-Key", UUID.randomUUID()))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		return JsonPath.read(response, "$.data.id");
	}

	private String newEntry(String imageId) throws Exception {
		return created(post(ENTRIES).contentType(MediaType.APPLICATION_JSON)
				.content("{\"brandName\": \"Burger\", \"description\": \"Tasty\", \"imageId\": \"%s\"}"
						.formatted(imageId)));
	}

	private String newOffer(String entryId, String imageId) throws Exception {
		return created(post(ENTRIES + "/" + entryId + "/offers").contentType(MediaType.APPLICATION_JSON).content("""
				{"presentationTag": "Individual", "basePrice": 180, "imageId": "%s", "composition": {"slots": [
				  {"name": "Main", "quantity": 1, "options": [
				    {"displayName": "Meat", "sourceType": "INVENTORY_ITEM", "inventoryItemId": "%s",
				     "quantity": 200}]}]}}
				""".formatted(imageId, MEAT.id())));
	}

	private void setEntryStatus(String entryId, String newStatus) throws Exception {
		send(json(patch(ENTRIES + "/" + entryId), "{\"status\": \"" + newStatus + "\"}")
				.header(HttpHeaders.IF_MATCH, etagOf(ENTRIES + "/" + entryId))).andExpect(status().isOk());
	}

	private static AbstractMockHttpServletRequestBuilder<?> json(AbstractMockHttpServletRequestBuilder<?> request, String content) {
		return request.contentType(MediaType.APPLICATION_JSON).content(content);
	}

	/** A PATCH of the base offer, still without If-Match. */
	private AbstractMockHttpServletRequestBuilder<?> offerPatch(String content) {
		return json(patch(OFFERS + "/" + offer), content).header("Idempotency-Key", UUID.randomUUID());
	}

	private static String optionsPatch(String slot, String option) {
		return "{\"composition\": {\"slots\": [{\"slotId\": \"%s\", \"options\": [%s]}]}}".formatted(slot, option);
	}

}
