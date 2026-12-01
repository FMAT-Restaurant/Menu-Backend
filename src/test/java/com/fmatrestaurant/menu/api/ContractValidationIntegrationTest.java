package com.fmatrestaurant.menu.api;

import static com.fmatrestaurant.menu.api.ContractValidation.conformsToContract;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.UUID;

import javax.imageio.ImageIO;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import com.fmatrestaurant.menu.TestcontainersConfiguration;
import com.fmatrestaurant.menu.TestSecurityConfiguration;
import com.fmatrestaurant.menu.application.service.CategoryService;
import com.fmatrestaurant.menu.infrastructure.repository.CatalogEntryRepository;
import com.fmatrestaurant.menu.infrastructure.repository.CatalogOfferRepository;
import com.fmatrestaurant.menu.infrastructure.repository.CategoryRepository;

/** Integration coverage for the response validator and the documented pagination errors. Requires Docker. */
@Import({ TestcontainersConfiguration.class, TestSecurityConfiguration.class })
@SpringBootTest(properties = "spring.jpa.hibernate.ddl-auto=create-drop")
@AutoConfigureMockMvc
class ContractValidationIntegrationTest {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private CategoryService categoryService;

	@Autowired
	private CategoryRepository categoryRepository;

	@Autowired
	private CatalogEntryRepository entryRepository;

	@Autowired
	private CatalogOfferRepository offerRepository;

	@BeforeEach
	void setUp() {
		offerRepository.deleteAll();
		entryRepository.deleteAll();
		categoryRepository.deleteAll();
	}

	@Test
	@DisplayName("La página de categorías (listMenuCategories) cumple el contrato")
	void categoryPageConformsToTheContract() throws Exception {
		categoryService.create("Bebidas", "Frías y calientes");
		categoryService.create("Postres", null);

		mockMvc.perform(get(ApiVersioning.BASE + "/menu/categories"))
				.andExpect(status().isOk())
				.andExpect(conformsToContract());
	}

	@Test
	@DisplayName("La carga de una imagen (uploadMenuImage) cumple el contrato")
	void imageUploadConformsToTheContract() throws Exception {
		mockMvc.perform(multipart(ApiVersioning.BASE + "/menu/media/images")
				.file(new MockMultipartFile("file", "image.png", MediaType.IMAGE_PNG_VALUE, png()))
				.header("Idempotency-Key", UUID.randomUUID()))
				.andExpect(status().isCreated())
				.andExpect(conformsToContract());
	}

	@Test
	@DisplayName("Una respuesta que el contrato no declara no pasa la validación")
	void rejectsAResponseTheContractDoesNotDeclare() {
		var result = mock(MvcResult.class);
		var response = new MockHttpServletResponse();
		response.setStatus(HttpStatus.METHOD_NOT_ALLOWED.value());
		when(result.getRequest()).thenReturn(new MockHttpServletRequest("GET", ApiVersioning.BASE + "/menu/categories"));
		when(result.getResponse()).thenReturn(response);

		var contract = conformsToContract();
		assertThrows(AssertionError.class, () -> contract.match(result));
	}

	@ParameterizedTest
	@ValueSource(strings = { "/categories", "/entries", "/offers", "/recipes", "/recipes/%s/revisions" })
	@DisplayName("Los listados documentan el 422 de paginación inválida")
	void invalidPaginationConformsToTheContract(String resource) throws Exception {
		String path = ApiVersioning.BASE + "/menu" + resource.formatted(UUID.randomUUID());
		for (String parameter : new String[] { "page", "pageSize" }) {
			mockMvc.perform(get(path).param(parameter, "0"))
					.andExpect(status().isUnprocessableContent())
					.andExpect(jsonPath("$.error.details.violations[0].path").value(parameter));
		}
	}

	private static byte[] png() throws IOException {
		try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
			ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", output);
			return output.toByteArray();
		}
	}

}
