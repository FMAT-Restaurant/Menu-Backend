package com.fmatrestaurant.menu.api;

import static com.fmatrestaurant.menu.TestTokens.bearer;
import static com.fmatrestaurant.menu.api.ContractValidation.conformsToContract;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.fmatrestaurant.menu.AvailabilityEvents;
import com.fmatrestaurant.menu.InventoryStub;
import com.fmatrestaurant.menu.RabbitMqTestcontainersConfiguration;
import com.fmatrestaurant.menu.TestSecurityConfiguration;
import com.fmatrestaurant.menu.TestTokens;
import com.fmatrestaurant.menu.TestcontainersConfiguration;
import com.fmatrestaurant.menu.domain.model.Category;
import com.fmatrestaurant.menu.domain.model.InventoryItem;
import com.fmatrestaurant.menu.infrastructure.pdf.PrintableMenuPdfWriter;
import com.fmatrestaurant.menu.infrastructure.repository.CatalogEntryRepository;
import com.fmatrestaurant.menu.infrastructure.repository.CatalogOfferRepository;
import com.fmatrestaurant.menu.infrastructure.repository.CategoryRepository;
import com.fmatrestaurant.menu.domain.model.Image;
import com.fmatrestaurant.menu.infrastructure.repository.ImageRepository;
import com.fmatrestaurant.menu.infrastructure.repository.ProcessedEventRepository;
import com.jayway.jsonpath.JsonPath;

/**
 * BE-15: the printable menu, {@code GET /menu/catalog/printable}. Its text and images are read with PDFBox, and the
 * responses are validated against the contract. Requires Docker.
 */
@Import({ TestcontainersConfiguration.class, RabbitMqTestcontainersConfiguration.class, TestSecurityConfiguration.class })
@SpringBootTest(properties = { "spring.jpa.hibernate.ddl-auto=create-drop",
		"spring.rabbitmq.listener.simple.auto-startup=true" })
@AutoConfigureMockMvc
class PrintableMenuApiIntegrationTest {

	private static final String PRINTABLE = "/api/v1/menu/catalog/printable";

	private static final String ENTRIES = "/api/v1/menu/entries";

	private static final String OFFERS = "/api/v1/menu/offers";

	private static final String UNCATEGORIZED = "Sin categoría";

	private static final InventoryItem BEEF = new InventoryItem("CARNE-150G", "Carne 150 g", "g");

	/** A 1 x 1 px lossless WebP; ImageIO cannot write WebP. */
	private static final byte[] WEBP = Base64.getDecoder()
			.decode("UklGRhoAAABXRUJQVlA4TA0AAAAvAAAAEAcQERGIiP4HAA==");

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private RabbitTemplate rabbitTemplate;

	@Autowired
	private ProcessedEventRepository processedEvents;

	@Autowired
	private CatalogOfferRepository offerRepository;

	@Autowired
	private CatalogEntryRepository entryRepository;

	@Autowired
	private CategoryRepository categoryRepository;

	@Autowired
	private ImageRepository imageRepository;

	@MockitoSpyBean
	private PrintableMenuPdfWriter writer;

	@Value("${menu.rabbitmq.inventory.availability-routing-key}")
	private String routingKey;

	private AvailabilityEvents events;

	private String imageId;

	/** REC-DISP. */
	private UUID recDisp;

	/** REC-NODISP. */
	private UUID recNoDisp;

	@DynamicPropertySource
	static void inventory(DynamicPropertyRegistry registry) {
		InventoryStub.register(registry);
	}

	@BeforeEach
	void setUp() throws Exception {
		InventoryStub.INSTANCE.reset();
		InventoryStub.INSTANCE.add(BEEF);
		offerRepository.deleteAll();
		entryRepository.deleteAll();
		categoryRepository.deleteAll();
		imageRepository.deleteAll();
		events = new AvailabilityEvents(rabbitTemplate, processedEvents, routingKey);
		imageId = upload("image/png", image("png", 20, 20));
		recDisp = recipe("Hamburguesa");
		events.publish(recDisp, true);
		recNoDisp = recipe("Pastel");
		events.publish(recNoDisp, false);
	}

	// ---------- RF-CONS-06: generación ----------

	@Test
	@DisplayName("TC-CONS-06-CA1 — La carta imprimible requiere «Imprimir carta»")
	void printingRequiresItsPermission() throws Exception {
		for (String token : List.of(TestTokens.CATALOG, TestTokens.allBut("menu:catalog:print"))) {
			mockMvc.perform(get(PRINTABLE).header(HttpHeaders.AUTHORIZATION, bearer(token))
					.accept(MediaType.APPLICATION_PDF))
					.andExpect(status().isForbidden()).andExpect(jsonPath("$.error.message").isNotEmpty())
					.andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION)).andExpect(conformsToContract());
		}
		verify(writer, never()).write(any(), any(), any());

		mockMvc.perform(get(PRINTABLE)
				.header(HttpHeaders.AUTHORIZATION, bearer(TestTokens.with("menu:catalog:print")))
				.accept(MediaType.APPLICATION_PDF))
				.andExpect(status().isOk()).andExpect(content().contentType(MediaType.APPLICATION_PDF))
				.andExpect(conformsToContract());
	}

	@Test
	@DisplayName("TC-CONS-06-CA2 — La carta refleja el catálogo en el momento de la solicitud")
	void reflectsTheCurrentCatalog() throws Exception {
		String offer = pricedOffer(activeEntry("CONS Carta"), "Individual", "180.0");

		String before = text(pdf());
		assertContains(before, "CONS Carta", "Individual MXN 180.00");

		String etag = etag(OFFERS + "/" + offer);
		String newEtag = patchOffer(offer, "{\"basePrice\": 195.0}").andExpect(status().isOk())
				.andExpect(jsonPath("$.data.basePrice").value(195.0)).andReturn().getResponse()
				.getHeader(HttpHeaders.ETAG);
		assertNotEquals(etag, newEtag);

		String after = text(pdf());
		assertContains(after, "Individual MXN 195.00");
		assertFalse(after.contains("180.00"), after);
	}

	@Test
	@DisplayName("TC-CONS-06-CA3 — Cada solicitud genera una carta nueva que no se guarda")
	void everyRequestGeneratesANewMenu() throws Exception {
		String offer = pricedOffer(activeEntry("CONS Carta"), "Individual", "180");

		String first = text(pdf());
		patchOffer(offer, "{\"presentationTag\": \"Individual nueva\"}").andExpect(status().isOk());
		String second = text(pdf());

		assertFalse(first.contains("Individual nueva"), first);
		assertContains(second, "Individual nueva");
		verify(writer, times(2)).write(any(), any(), any());
	}

	@Test
	@DisplayName("TC-CONS-06-CA4 — Generar la carta no modifica el catálogo")
	void printingDoesNotModifyTheCatalog() throws Exception {
		String entry = activeEntry("CONS Carta", category("Bebidas"));
		String offer = pricedOffer(entry, "Individual", "180");
		List<String> paths = List.of("/api/v1/menu/categories", ENTRIES, OFFERS, "/api/v1/menu/recipes",
				ENTRIES + "/" + entry, OFFERS + "/" + offer, "/api/v1/menu/recipes/" + recDisp);
		List<String> before = representations(paths);

		pdf();

		assertEquals(before, representations(paths));
	}

	// ---------- RF-CONS-07: contenido ----------

	@Test
	@DisplayName("TC-CONS-07-CA1 — Solo entradas activas con ofertas activas y solo sus ofertas activas")
	void onlyWhatIsActive() throws Exception {
		String included = activeEntry("CONS Incluida");
		pricedOffer(included, "Tag Activa", "10");
		offer(included, "Tag Inactiva", "10", imageId, plainSlot());
		offer(activeEntry("CONS Sin Ofertas Activas"), "Individual", "10", imageId, plainSlot());
		String inactive = activeEntry("CONS Entrada Inactiva");
		pricedOffer(inactive, "Individual", "10");
		entryStatus(inactive, "INACTIVE");
		String archived = activeEntry("CONS Entrada Archivada");
		pricedOffer(archived, "Individual", "10");
		entryStatus(archived, "ARCHIVED");

		String text = text(pdf());

		assertContains(text, "CONS Incluida", "Tag Activa");
		assertLacks(text, "Tag Inactiva", "CONS Sin Ofertas Activas", "CONS Entrada Inactiva",
				"CONS Entrada Archivada");
	}

	@Test
	@DisplayName("TC-CONS-07-CA2 — La disponibilidad no interviene ni se muestra")
	void availabilityPlaysNoPart() throws Exception {
		String unavailable = activeEntry("CONS No Disponible");
		activeOffer(unavailable, "Rebanada", "10", imageId,
				slot("Plato", recipeOption("Pastel", recNoDisp)));
		activeOffer(activeEntry("CONS Disponible"), "Sencilla", "10", imageId, plainSlot());
		mockMvc.perform(get(ENTRIES + "/" + unavailable)).andExpect(jsonPath("$.data.isAvailable").value(false));

		String text = text(pdf());

		assertContains(text, "CONS No Disponible", "Rebanada", "CONS Disponible", "Sencilla");
		String rest = text.replace("CONS No Disponible", "").replace("CONS Disponible", "")
				.toLowerCase(Locale.ROOT);
		assertLacks(rest, "disponible", "agotado");
	}

	@Test
	@DisplayName("TC-CONS-07-CA3 — Cada entrada muestra nombre comercial, descripción e imagen")
	void anEntryShowsItsNameDescriptionAndImage() throws Exception {
		byte[] jpeg = image("jpeg", 800, 600);
		assertTrue(jpeg.length < 1024 * 1024);
		String entry = entry("CONS Hamburguesa Clásica", "Carne de res con queso cheddar",
				upload("image/jpeg", jpeg));
		entryStatus(entry, "ACTIVE");
		pricedOffer(entry, "Individual", "180");

		byte[] pdf = pdf();

		assertContains(text(pdf), "CONS Hamburguesa Clásica", "Carne de res con queso cheddar");
		// Embedded downscaled to 480 px on its longest side.
		assertTrue(imageSizes(pdf).contains("480x360"), imageSizes(pdf).toString());
	}

	@Test
	@DisplayName("TC-CONS-07-CA4 — Cada oferta muestra su etiqueta, precio base e imagen bajo su entrada")
	void anOfferShowsItsTagPriceAndImageUnderItsEntry() throws Exception {
		String entry = activeEntry("CONS Hamburguesa Clásica");
		activeOffer(entry, "Individual", "180.0", upload("image/png", image("png", 300, 200)), plainSlot());
		activeOffer(entry, "Doble", "240.0", upload("image/webp", WEBP), plainSlot());
		pricedOffer(activeEntry("CONS Zeta"), "Otra", "10");

		byte[] pdf = pdf();
		String text = text(pdf);

		assertInOrder(text, "CONS Hamburguesa Clásica", "Doble MXN 240.00", "Individual MXN 180.00", "CONS Zeta");
		List<String> sizes = imageSizes(pdf);
		// The 20 x 20 px image of both entries, and one per offer of the first one (the WebP is 1 x 1 px).
		assertTrue(sizes.containsAll(List.of("20x20", "300x200", "1x1")), sizes.toString());
	}

	@Test
	@DisplayName("TC-CONS-07-CA5 — La carta no muestra la composición")
	void theCompositionIsNotShown() throws Exception {
		activeOffer(activeEntry("CONS Combo"), "Combo", "10", imageId,
				slot("Grupo Turquesa", recipeOption("Opción Turquesa", recDisp)));

		String text = text(pdf());

		assertContains(text, "CONS Combo", "Combo MXN 10.00");
		assertLacks(text, "Grupo Turquesa", "Opción Turquesa", "Turquesa");
	}

	@Test
	@DisplayName("TC-CONS-07-CA6 — El encabezado muestra el nombre del menú, la fecha y la moneda")
	void theHeader() throws Exception {
		pricedOffer(activeEntry("CONS Carta"), "Individual", "180");
		ZoneId zone = ZoneId.of("America/Merida");

		LocalDate start = LocalDate.now(zone);
		String text = text(pdf());
		LocalDate end = LocalDate.now(zone);

		String head = text.substring(0, text.indexOf("CONS Carta"));
		assertContains(head, "Menú", "Moneda: MXN");
		assertTrue(head.contains(start.toString()) || head.contains(end.toString()), head);
	}

	// ---------- RF-CONS-08: organización ----------

	@Test
	@DisplayName("TC-CONS-08-CA1 — Una sección por categoría en orden alfabético")
	void sectionsInAlphabeticalOrder() throws Exception {
		for (String name : List.of("Postres", "Antojitos", "Bebidas")) {
			pricedOffer(activeEntry("CONS " + name.charAt(0), category(name)), "Individual", "10");
		}

		List<String> lines = lines(pdf());

		assertEquals(List.of("Antojitos", "Bebidas", "Postres"),
				lines.stream().filter(List.of("Antojitos", "Bebidas", "Postres")::contains).toList());
	}

	@Test
	@DisplayName("TC-CONS-08-CA2a — Se omite la sección de una categoría sin entradas incluidas")
	void aCategoryWithoutIncludedEntriesIsOmitted() throws Exception {
		pricedOffer(activeEntry("CONS Agua", category("Bebidas")), "Individual", "10");
		pricedOffer(entry("CONS Verde", category("Ensaladas")), "Individual", "10");
		category("Sopas");

		String text = text(pdf());

		assertContains(text, "Bebidas");
		assertLacks(text, "Ensaladas", "Sopas");
	}

	@Test
	@DisplayName("TC-CONS-08-CA2b — Se omite la sección «sin categoría» sin entradas incluidas")
	void theUncategorizedSectionIsOmitted() throws Exception {
		pricedOffer(activeEntry("CONS Agua", category("Bebidas")), "Individual", "10");
		offer(activeEntry("CONS Suelta"), "Individual", "10", imageId, plainSlot());

		List<String> lines = lines(pdf());

		assertTrue(lines.contains("Bebidas"), lines.toString());
		assertFalse(lines.contains(UNCATEGORIZED), lines.toString());
	}

	@Test
	@DisplayName("TC-CONS-08-CA3 — Las entradas sin categorías van en «sin categoría», al final")
	void uncategorizedEntriesGoLast() throws Exception {
		pricedOffer(activeEntry("CONS Agua", category("Bebidas")), "Individual", "10");
		pricedOffer(activeEntry("CONS Flan", category("Postres")), "Individual", "10");
		pricedOffer(activeEntry("CONS Sin Categoría"), "Individual", "10");

		assertInOrder(String.join("\n", lines(pdf())), "Bebidas", "CONS Agua", "Postres", "CONS Flan",
				"\n" + UNCATEGORIZED + "\n", "CONS Sin Categoría");
	}

	@Test
	@DisplayName("TC-CONS-08-CA4 — Las entradas de cada sección van en orden alfabético")
	void entriesInAlphabeticalOrder() throws Exception {
		UUID drinks = category("Bebidas");
		for (String name : List.of("Malteada", "Agua de Jamaica", "Café")) {
			pricedOffer(activeEntry(name, drinks), "Individual", "10");
		}

		assertInOrder(text(pdf()), "Bebidas", "Agua de Jamaica", "Café", "Malteada");
	}

	@Test
	@DisplayName("TC-CONS-08-CA5 — Una entrada con varias categorías figura en cada sección")
	void anEntryAppearsInEachOfItsCategories() throws Exception {
		pricedOffer(activeEntry("CONS Limonada", category("Bebidas"), category("Promociones")), "Vaso", "10");

		assertInOrder(text(pdf()), "Bebidas", "CONS Limonada", "Vaso", "Promociones", "CONS Limonada", "Vaso");
	}

	@Test
	@DisplayName("TC-CONS-08-CA6 — Las ofertas de cada entrada van en orden alfabético por etiqueta")
	void offersInAlphabeticalOrder() throws Exception {
		String entry = activeEntry("CONS Refresco");
		for (String tag : List.of("Mediano", "Chico", "Grande")) {
			pricedOffer(entry, tag, "10");
		}

		assertInOrder(text(pdf()), "CONS Refresco", "Chico", "Grande", "Mediano");
	}

	// ---------- Encabezados y errores ----------

	@Test
	@DisplayName("Un Accept que no admite application/pdf recibe 406 con error.message, sin generar la carta")
	void anIncompatibleAcceptIsRejected() throws Exception {
		for (String accept : List.of("application/json", "text/html", "application/pdf;q=0",
				"application/pdf;q=0, */*", "application/pdf;version=1.4", "not a media type")) {
			mockMvc.perform(get(PRINTABLE).header(HttpHeaders.ACCEPT, accept))
					.andExpect(status().isNotAcceptable())
					.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
					.andExpect(jsonPath("$.error.message").isNotEmpty())
					.andExpect(header().doesNotExist(HttpHeaders.CONTENT_DISPOSITION))
					.andExpect(header().doesNotExist(HttpHeaders.ETAG))
					.andExpect(conformsToContract());
		}
		verify(writer, never()).write(any(), any(), any());
	}

	@Test
	@DisplayName("Un Accept compatible, o ninguno, recibe el PDF aun con If-None-Match, sin ETag ni 304")
	void compatibleAcceptsAndConditionalRequests() throws Exception {
		mockMvc.perform(get(PRINTABLE)).andExpect(status().isOk())
				.andExpect(content().contentType(MediaType.APPLICATION_PDF));
		for (String accept : List.of("*/*", "application/*", "text/html, application/pdf;q=0.5",
				"application/pdf;version=1.4;q=0, application/*")) {
			mockMvc.perform(get(PRINTABLE).header(HttpHeaders.ACCEPT, accept)
					.header(HttpHeaders.IF_NONE_MATCH, "*"))
					.andExpect(status().isOk()).andExpect(content().contentType(MediaType.APPLICATION_PDF))
					.andExpect(header().doesNotExist(HttpHeaders.ETAG)).andExpect(conformsToContract());
		}
	}

	// ---------- Ayudantes ----------

	/** A successful download with TK-ADMIN, validated against the contract. */
	private byte[] pdf() throws Exception {
		byte[] pdf = mockMvc.perform(get(PRINTABLE).accept(MediaType.APPLICATION_PDF))
				.andExpect(status().isOk()).andExpect(content().contentType(MediaType.APPLICATION_PDF))
				.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
				.andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"carta.pdf\""))
				.andExpect(header().doesNotExist(HttpHeaders.ETAG))
				.andExpect(conformsToContract()).andReturn().getResponse().getContentAsByteArray();
		assertArrayEquals("%PDF-".getBytes(), Arrays.copyOf(pdf, 5));
		return pdf;
	}

	private static List<String> lines(byte[] pdf) throws IOException {
		try (PDDocument document = Loader.loadPDF(pdf)) {
			PDFTextStripper stripper = new PDFTextStripper();
			stripper.setSortByPosition(true);
			return stripper.getText(document).lines().map(String::strip).toList();
		}
	}

	/** The text in reading order, with every run of white space as a single space. */
	private static String text(byte[] pdf) throws IOException {
		return String.join(" ", lines(pdf)).replaceAll("\\s+", " ");
	}

	/** The size, in pixels, of every distinct image embedded in each page. */
	private static List<String> imageSizes(byte[] pdf) throws IOException {
		try (PDDocument document = Loader.loadPDF(pdf)) {
			List<String> sizes = new ArrayList<>();
			for (var page : document.getPages()) {
				PDResources resources = page.getResources();
				for (COSName name : resources.getXObjectNames()) {
					if (resources.getXObject(name) instanceof PDImageXObject image) {
						sizes.add(image.getWidth() + "x" + image.getHeight());
					}
				}
			}
			return sizes;
		}
	}

	private static void assertContains(String text, String... expected) {
		for (String value : expected) {
			assertTrue(text.contains(value), "Missing '" + value + "' in: " + text);
		}
	}

	private static void assertLacks(String text, String... unexpected) {
		for (String value : unexpected) {
			assertFalse(text.contains(value), "Unexpected '" + value + "' in: " + text);
		}
	}

	private static void assertInOrder(String text, String... expected) {
		int from = 0;
		for (String value : expected) {
			int at = text.indexOf(value, from);
			assertTrue(at >= 0, "Missing or out of order '" + value + "' in: " + text);
			// A value that starts with a line break may share it with the end of the previous one.
			from = at + value.strip().length();
		}
	}

	/** The body and ETag of each resource. */
	private List<String> representations(List<String> paths) throws Exception {
		List<String> representations = new ArrayList<>();
		for (String path : paths) {
			var response = mockMvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse();
			representations.add(response.getHeader(HttpHeaders.ETAG) + " " + response.getContentAsString());
		}
		return representations;
	}

	private String etag(String path) throws Exception {
		return mockMvc.perform(get(path)).andReturn().getResponse().getHeader(HttpHeaders.ETAG);
	}

	private UUID category(String name) {
		return categoryRepository.save(new Category(1L, name, "Descripción de la categoría")).getId();
	}

	private static byte[] image(String format, int width, int height) throws IOException {
		try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
			ImageIO.write(new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), format, output);
			return output.toByteArray();
		}
	}

	private String upload(String contentType, byte[] data) throws Exception {
		String json = mockMvc
				.perform(multipart("/api/v1/menu/media/images")
						.file(new MockMultipartFile("file", "image", contentType, data))
						.header("Idempotency-Key", UUID.randomUUID()))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		return JsonPath.read(json, "$.data.id");
	}

	private UUID recipe(String name) throws Exception {
		String json = mockMvc.perform(post("/api/v1/menu/recipes").header("Idempotency-Key", UUID.randomUUID())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\": \"" + name + "\", \"description\": \"Receta\", \"instructions\": \"Preparar\", "
						+ "\"ingredients\": [{\"inventoryItemId\": \"" + BEEF.id() + "\", \"quantity\": 150}]}"))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		return UUID.fromString(JsonPath.read(json, "$.data.id"));
	}

	/** A new entry, INACTIVE. */
	private String entry(String name, UUID... categories) throws Exception {
		return entry(name, "Descripción de " + name, imageId, categories);
	}

	private String entry(String name, String description, String image, UUID... categories) throws Exception {
		String ids = Arrays.stream(categories).map(id -> "\"" + id + "\"").collect(Collectors.joining(", "));
		String json = mockMvc.perform(post(ENTRIES).header("Idempotency-Key", UUID.randomUUID())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"brandName\": \"" + name + "\", \"description\": \"" + description + "\", \"imageId\": \""
						+ ownImage(image) + "\", \"categoryIds\": [" + ids + "]}"))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		return JsonPath.read(json, "$.data.id");
	}

	private String activeEntry(String name, UUID... categories) throws Exception {
		String id = entry(name, categories);
		entryStatus(id, "ACTIVE");
		return id;
	}

	private void entryStatus(String entry, String status) throws Exception {
		mockMvc.perform(patch(ENTRIES + "/" + entry).header(HttpHeaders.IF_MATCH, etag(ENTRIES + "/" + entry))
				.contentType(MediaType.APPLICATION_JSON).content("{\"status\": \"" + status + "\"}"))
				.andExpect(status().isOk());
	}

	private static String recipeOption(String name, UUID recipe) {
		return "{\"displayName\": \"" + name + "\", \"sourceType\": \"RECIPE\", \"recipeId\": \"" + recipe
				+ "\", \"status\": \"ACTIVE\"}";
	}

	private static String slot(String name, String option) {
		return "{\"name\": \"" + name + "\", \"quantity\": 1, \"options\": [" + option + "]}";
	}

	private String plainSlot() {
		return slot("Plato", recipeOption("Hamburguesa", recDisp));
	}

	/**
	 * Each entry and offer needs its own image, so the default one is replaced with a copy without owner; any other
	 * image is returned as is.
	 */
	private String ownImage(String image) {
		if (!imageId.equals(image)) {
			return image;
		}
		byte[] data = imageRepository.findDataById(UUID.fromString(imageId)).orElseThrow();
		return imageRepository.save(new Image("image/png", data)).getId().toString();
	}

	/** A new offer, INACTIVE. */
	private String offer(String entry, String tag, String price, String image, String slot) throws Exception {
		String json = mockMvc.perform(post(ENTRIES + "/" + entry + "/offers").header("Idempotency-Key", UUID.randomUUID())
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"presentationTag\": \"" + tag + "\", \"basePrice\": " + price + ", \"imageId\": \""
						+ ownImage(image) + "\",\"composition\": {\"slots\": [" + slot + "]}}"))
				.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
		return JsonPath.read(json, "$.data.id");
	}

	private String activeOffer(String entry, String tag, String price, String image, String slot) throws Exception {
		String id = offer(entry, tag, price, image, slot);
		patchOffer(id, "{\"status\": \"ACTIVE\"}").andExpect(status().isOk());
		return id;
	}

	/** An ACTIVE offer with the default image and one available option. */
	private String pricedOffer(String entry, String tag, String price) throws Exception {
		return activeOffer(entry, tag, price, imageId, plainSlot());
	}

	private ResultActions patchOffer(String offer, String body) throws Exception {
		return mockMvc.perform(patch(OFFERS + "/" + offer).header("Idempotency-Key", UUID.randomUUID())
				.header(HttpHeaders.IF_MATCH, etag(OFFERS + "/" + offer)).contentType(MediaType.APPLICATION_JSON)
				.content(body));
	}

}
