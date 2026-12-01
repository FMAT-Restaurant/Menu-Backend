package com.fmatrestaurant.menu.api;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import org.springframework.http.HttpMethod;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultMatcher;

import com.atlassian.oai.validator.OpenApiInteractionValidator;
import com.atlassian.oai.validator.mockmvc.MockMvcResponse;
import com.atlassian.oai.validator.model.Request;
import com.atlassian.oai.validator.report.LevelResolver;
import com.atlassian.oai.validator.report.SimpleValidationReportFormat;
import com.atlassian.oai.validator.report.ValidationReport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import com.fmatrestaurant.menu.application.exception.DeletionNotAllowedException;
import com.fmatrestaurant.menu.application.exception.ImageAlreadyAssociatedException;
import com.fmatrestaurant.menu.application.exception.RecipeInUseException;
import com.fmatrestaurant.menu.domain.exception.ArchivedEntryException;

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

	private static final Pattern IMAGE_FILE = Pattern.compile(BASE_PATH + "/menu/media/images/[^/]+/file");

	private static final Pattern ENTRY_OFFERS = Pattern.compile(BASE_PATH + "/menu/entries/[^/]+/offers");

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

	private static final OpenApiInteractionValidator OFFER_CREATION_VALIDATOR =
			validator(contractWithOpenOfferCreationStatus(), LevelResolver.create().build());

	private ContractValidation() {
	}

	/** Fails when the response is not one the contract declares for the operation of the request. */
	public static ResultMatcher conformsToContract() {
		return result -> assertValid(result, validate(result));
	}

	/** Domain error codes are deferred. The test contract makes that single field optional for this check. */
	static ResultMatcher conformsToContractWithoutDomainCode() {
		return result -> {
			jsonPath("$.error.code").doesNotHaveJsonPath().match(result);
			assertValid(result, validate(result, UNCODED_CONFLICT_VALIDATOR));
		};
	}

	static ResultMatcher integrationResponsesConformToContract() {
		return result -> {
			MockHttpServletRequest request = result.getRequest();
			String path = request.getRequestURI();
			// The public file URL is returned by Menu but its HTTP exchange is outside the OpenAPI document.
			if (!path.startsWith(BASE_PATH + "/menu/") || HttpMethod.OPTIONS.matches(request.getMethod())
					|| IMAGE_FILE.matcher(path).matches()) {
				return;
			}
			var failure = result.getResolvedException();
			if (result.getResponse().getStatus() == 409 && (failure instanceof DeletionNotAllowedException
					|| failure instanceof ImageAlreadyAssociatedException || failure instanceof RecipeInUseException
					|| failure instanceof ArchivedEntryException)) {
				conformsToContractWithoutDomainCode().match(result);
				return;
			}
			conformsToContract().match(result);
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
		return validate(result, validatorFor(result));
	}

	private static OpenApiInteractionValidator validatorFor(MvcResult result) {
		int status = result.getResponse().getStatus();
		if (status == 422) {
			return UNPROCESSABLE_VALIDATOR;
		}
		if (status == 201 && HttpMethod.POST.matches(result.getRequest().getMethod())
				&& ENTRY_OFFERS.matcher(result.getRequest().getRequestURI()).matches()) {
			return OFFER_CREATION_VALIDATOR;
		}
		return VALIDATOR;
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
			removeRequiredDomainCode(contract,
					"/components/schemas/DomainConflictEnvelope/properties/error/required");
			removeRequiredDomainCode(contract, "/components/responses/ResourceInUse/content/application~1json"
					+ "/schema/properties/error/required");
			return mapper.writeValueAsString(contract);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static void removeRequiredDomainCode(JsonNode contract, String pointer) {
		var required = (ArrayNode) contract.requiredAt(pointer);
		for (int i = 0; i < required.size(); i++) {
			if ("code".equals(required.get(i).asText())) {
				required.remove(i);
				return;
			}
		}
		throw new IllegalStateException("The domain conflict must require error.code at " + pointer);
	}

	/** Atlassian closes the partial allOf schema, which only adds the constraint on status. */
	private static String contractWithOpenOfferCreationStatus() {
		try {
			var mapper = new YAMLMapper();
			var contract = mapper.readTree(servedContract());
			var statusConstraint = (ObjectNode) contract.requiredAt("/paths/~1menu~1entries~1{entryId}~1offers"
					+ "/post/responses/201/content/application~1json/schema/allOf/1/properties/data/allOf/1");
			statusConstraint.put("additionalProperties", true);
			return mapper.writeValueAsString(contract);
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
