package com.fmatrestaurant.menu.api;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcBuilderCustomizer;
import org.springframework.context.annotation.Bean;

/** Validates responses in the MockMvc integration suites that use Testcontainers. */
@TestConfiguration(proxyBeanMethods = false)
public class ContractValidationConfiguration {

	@Bean
	MockMvcBuilderCustomizer validateContractResponses() {
		return builder -> builder.alwaysExpect(ContractValidation.integrationResponsesConformToContract());
	}

}
