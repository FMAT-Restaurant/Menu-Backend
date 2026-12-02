package com.fmatrestaurant.menu.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fmatrestaurant.menu.WebSliceSecurityConfiguration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.fmatrestaurant.menu.api.controller.CategoryController;
import com.fmatrestaurant.menu.api.mock.InventoryMockController;
import com.fmatrestaurant.menu.application.service.CategoryService;

/**
 * The mock with the real MVC configuration, API versioning included: it is an independent service, so its
 * routes outside {@code /api} carry no version and must not be rejected for lacking one.
 */
// A Menu controller declares v1, as in the full application; alone, the mock would not make v1 a known version.
@WebMvcTest(controllers = { InventoryMockController.class, CategoryController.class })
@Import({ ApiVersioningConfiguration.class, ApiExceptionHandler.class, WebSliceSecurityConfiguration.class })
@ActiveProfiles("local")
class InventoryMockRoutingTest {

	private static final String ID = "665f1a2b3c4d5e6f7a8b9c01";

	@Autowired
	private MockMvc mvc;

	@MockitoBean
	private CategoryService categories;

	@Test
	void theDetailRouteIsServedWithAndWithoutTheVersionPrefix() throws Exception {
		for (String path : new String[] {"/items/{id}", "/api/v1/items/{id}"}) {
			mvc.perform(get(path, ID)).andExpect(status().isOk()).andExpect(jsonPath("$._id").value(ID));
			mvc.perform(get(path, "missing")).andExpect(status().isNotFound())
					.andExpect(jsonPath("$.message").value("Item con id 'missing' no encontrado"));
		}
	}

	@Test
	void theListRouteIsServedWithoutTheVersionPrefix() throws Exception {
		mvc.perform(get("/items")).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(10));
	}
}
