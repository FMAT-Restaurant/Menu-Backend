package com.fmatrestaurant.menu.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fmatrestaurant.menu.api.mock.InventoryMockController;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class InventoryMockControllerTest {

	private static final String ID = "665f1a2b3c4d5e6f7a8b9c01";
	private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new InventoryMockController())
			.setControllerAdvice(new ApiExceptionHandler()).build();

	@Test
	void returnsThePaginatedInventoryCollectionAtBothPaths() throws Exception {
		for (String path : new String[] {"/items", "/api/v1/items"}) {
			mvc.perform(get(path))
					.andExpect(status().isOk())
					.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
					.andExpect(jsonPath("$.items.length()").value(10))
					.andExpect(jsonPath("$.items[0]._id").value(ID))
					.andExpect(jsonPath("$.total").value(10))
					.andExpect(jsonPath("$.page").value(1))
					.andExpect(jsonPath("$.limit").value(20))
					.andExpect(jsonPath("$.totalPages").value(1));
		}
	}

	@Test
	void matchesObjectIdsAndUsesAnItemSpecificNotFoundResponse() throws Exception {
		mvc.perform(get("/items/{id}", "665F1A2B3C4D5E6F7A8B9C01"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$._id").value(ID))
				.andExpect(jsonPath("$.name").value("Carne de res"))
				.andExpect(jsonPath("$.unit").value("kg"))
				.andExpect(jsonPath("$.availableStock").value(0));
		for (String id : new String[] {"invalid-id", "665f1a2b3c4d5e6f7a8b9c99"}) {
			mvc.perform(get("/api/v1/items/{id}", id)).andExpect(status().isNotFound())
					.andExpect(jsonPath("$.statusCode").value(404))
					.andExpect(jsonPath("$.message").value("Item con id '" + id + "' no encontrado"));
		}
	}

	@Test
	void filtersBeforePaginatingAndClampsToTheLastPage() throws Exception {
		mvc.perform(get("/items").param("q", " CARNE ").param("page", "9").param("limit", "1"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items.length()").value(1))
				.andExpect(jsonPath("$.items[0].name").value("Carne de cerdo"))
				.andExpect(jsonPath("$.page").value(2))
				.andExpect(jsonPath("$.total").value(2));
		mvc.perform(get("/items").param("q", "missing"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.items.length()").value(0));
	}

	@Test
	void rejectsInvalidPageAndLimit() throws Exception {
		for (String value : new String[] {"0", "", "1.5", "not-a-number", "999999999999"}) {
			mvc.perform(get("/items").param("page", value)).andExpect(status().isBadRequest());
			mvc.perform(get("/items").param("limit", value)).andExpect(status().isBadRequest());
		}
		mvc.perform(get("/items").param("limit", "101")).andExpect(status().isBadRequest());
	}

	@Test
	void isRegisteredOnlyInTheLocalProfile() {
		ApplicationContextRunner runner = new ApplicationContextRunner()
				.withUserConfiguration(InventoryMockController.class);
		runner.run(context -> assertEquals(0, context.getBeansOfType(InventoryMockController.class).size()));
		runner.withPropertyValues("spring.profiles.active=local")
				.run(context -> assertEquals(1, context.getBeansOfType(InventoryMockController.class).size()));
	}
}
