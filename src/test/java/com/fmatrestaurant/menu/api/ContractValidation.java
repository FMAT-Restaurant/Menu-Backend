package com.fmatrestaurant.menu.api;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultMatcher;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.mockmvc.MockMvcResponse;
import com.atlassian.oai.validator.model.Request;
import com.atlassian.oai.validator.report.LevelResolver;
import com.atlassian.oai.validator.report.SimpleValidationReportFormat;
import com.atlassian.oai.validator.report.ValidationReport;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;

/**
 * Validates the responses of the integration tests against the served contract ({@code static/openapi.yaml}).
 * Only the response is checked: the tests send invalid requests on purpose, and authentication is the job of
 * the API Gateway (BE-12).
 *
 * <pre>
 * mockMvc.perform(get("/api/v1/menu/categories")).andExpect(conformsToContract());
 * </pre>
 */
public final class ContractValidation {

	/** The contract paths are relative to its server URL. */
	private static final String BASE_PATH = "/api/v1";

	private static final OpenApiInteractionValidator VALIDATOR = validator(LevelResolver.create().build());

	/**
	 * For 422 only: ValidationError is an {@code allOf}, and the {@code additionalProperties: false} that the
	 * library injects makes each part reject the fields of the other, so no response could match it.
	 */
	private static final OpenApiInteractionValidator UNPROCESSABLE_VALIDATOR = validator(LevelResolver.create()
			.withLevel("validation.schema.additionalProperties", ValidationReport.Level.IGNORE)
			.build());

	private static final OpenApiInteractionValidator UNCODED_CONFLICT_VALIDATOR =
			validator(contractWithOptionalDomainCode(), LevelResolver.create().build());

	private ContractValidation() {
	}

	/** Fails when the response is not one the contract declares for the operation of the request. */
	public static ResultMatcher conformsToContract() {
		return result -> assertValid(result, validate(result));
	}

	/** BE-18 defers error.code. The test contract makes that single field optional for this check. */
	static ResultMatcher conformsToContractWithoutDomainCode() {
		return result -> {
			jsonPath("$.error.code").doesNotHaveJsonPath().match(result);
			assertValid(result, validate(result, UNCODED_CONFLICT_VALIDATOR));
		};
	}

	private static void assertValid(MvcResult result, ValidationReport report) {
		if (report.hasErrors()) {
			MockHttpServletRequest request = result.getRequest();
			throw new AssertionError("The response of " + request.getMethod() + " " + request.getRequestURI()
					+ " does not conform to the contract:\n" + SimpleValidationReportFormat.getInstance().apply(report));
		}
	}

	/** The contract violations of the response of a request. */
	public static ValidationReport validate(MvcResult result) {
		OpenApiInteractionValidator validator = result.getResponse().getStatus() == 422 ? UNPROCESSABLE_VALIDATOR
				: VALIDATOR;
		return validate(result, validator);
	}

	private static ValidationReport validate(MvcResult result, OpenApiInteractionValidator validator) {
		MockHttpServletRequest request = result.getRequest();
		return validator.validateResponse(request.getRequestURI(), Request.Method.valueOf(request.getMethod()),
				MockMvcResponse.of(result.getResponse()));
	}

	private static OpenApiInteractionValidator validator(LevelResolver levels) {
		return validator(servedContract(), levels);
	}

	private static OpenApiInteractionValidator validator(String contract, LevelResolver levels) {
		return OpenApiInteractionValidator.createForInlineApiSpecification(contract)
				.withBasePathOverride(BASE_PATH)
				.withLevelResolver(levels)
				.build();
	}

	private static String contractWithOptionalDomainCode() {
		try {
			var mapper = new YAMLMapper();
			var contract = mapper.readTree(servedContract());
			var required = (ArrayNode) contract.requiredAt(
					"/components/schemas/DomainConflictEnvelope/properties/error/required");
			for (int i = 0; i < required.size(); i++) {
				if ("code".equals(required.get(i).asText())) {
					required.remove(i);
					return mapper.writeValueAsString(contract);
				}
			}
			throw new IllegalStateException("DomainConflictEnvelope must require error.code");
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static String servedContract() {
		try (InputStream contract = ContractValidation.class.getResourceAsStream("/static/openapi.yaml")) {
			if (contract == null) {
				throw new IllegalStateException("static/openapi.yaml is not on the classpath");
			}
			return new String(contract.readAllBytes(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

}
