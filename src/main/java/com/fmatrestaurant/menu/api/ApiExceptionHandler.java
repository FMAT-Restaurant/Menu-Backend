package com.fmatrestaurant.menu.api;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.fmatrestaurant.menu.application.exception.InventoryItemNotFoundException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.accept.InvalidApiVersionException;
import org.springframework.web.accept.MissingApiVersionException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.client.RestClientException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fmatrestaurant.menu.application.exception.CatalogEntryNotFoundException;
import com.fmatrestaurant.menu.application.exception.CatalogOfferNotFoundException;
import com.fmatrestaurant.menu.application.exception.CategoryNotFoundException;
import com.fmatrestaurant.menu.application.exception.DeletionNotAllowedException;
import com.fmatrestaurant.menu.application.exception.ImageAlreadyAssociatedException;
import com.fmatrestaurant.menu.application.exception.ImageNotFoundException;
import com.fmatrestaurant.menu.application.exception.ImageOwnerArchivedException;
import com.fmatrestaurant.menu.application.exception.RecipeInUseException;
import com.fmatrestaurant.menu.application.exception.RecipeNotFoundException;
import com.fmatrestaurant.menu.application.exception.StaleCatalogEntryException;
import com.fmatrestaurant.menu.application.exception.StaleCatalogOfferException;
import com.fmatrestaurant.menu.application.exception.StaleImageException;
import com.fmatrestaurant.menu.application.exception.StaleRecipeException;
import com.fmatrestaurant.menu.domain.model.Image;
import com.fmatrestaurant.menu.domain.exception.ArchivedEntryException;
import com.fmatrestaurant.menu.domain.exception.InvalidCategoryException;
import com.fmatrestaurant.menu.domain.exception.InvalidFieldException;

import tools.jackson.databind.exc.InvalidNullException;
import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.exc.UnrecognizedPropertyException;

/**
 * Translates errors into the error envelopes of the API contract.
 */
@RestControllerAdvice
public class ApiExceptionHandler {

	private static final Logger LOG = LoggerFactory.getLogger(ApiExceptionHandler.class);

	private static final String NOT_FOUND = "The requested resource was not found.";

	@ExceptionHandler({ CatalogEntryNotFoundException.class, CatalogOfferNotFoundException.class,
			CategoryNotFoundException.class, ImageNotFoundException.class, RecipeNotFoundException.class,
			InventoryItemNotFoundException.class })
	ResponseEntity<ErrorEnvelope> notFound(RuntimeException e) {
		return error(HttpStatus.NOT_FOUND, e.getMessage());
	}

	@ExceptionHandler({ NoHandlerFoundException.class, NoResourceFoundException.class })
	ResponseEntity<ErrorEnvelope> routeNotFound() {
		return error(HttpStatus.NOT_FOUND, NOT_FOUND);
	}

	/** A version nobody serves ({@code /api/v2/...}) or none at all ({@code /api/menu/...}). */
	@ExceptionHandler({ InvalidApiVersionException.class, MissingApiVersionException.class })
	ResponseEntity<ErrorEnvelope> unsupportedVersion() {
		return error(HttpStatus.BAD_REQUEST, "Unsupported or missing API version; use " + ApiVersioning.BASE + ".");
	}

	@ExceptionHandler(InvalidFieldException.class)
	ResponseEntity<ErrorEnvelope> invalidField(InvalidFieldException e) {
		return invalid(e.getPath(), e.getMessage());
	}

	@ExceptionHandler(InvalidCategoryException.class)
	ResponseEntity<ErrorEnvelope> invalidCategory(InvalidCategoryException e) {
		return invalid(e.getPath(), e.getMessage());
	}

	/** A value of the wrong type names its field; broken or missing JSON keeps the generic message. */
	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<ErrorEnvelope> unreadableBody(HttpMessageNotReadableException e) {
		if (e.getCause() instanceof MismatchedInputException mismatch && !mismatch.getPath().isEmpty()) {
			String path = mismatch.getPath().stream()
					.map(reference -> "/" + (reference.getPropertyName() != null ? reference.getPropertyName()
							: reference.getIndex()))
					.collect(Collectors.joining());
			if (mismatch instanceof UnrecognizedPropertyException unknown) {
				return invalid(path, "The field " + unknown.getPropertyName() + " is not allowed");
			}
			return invalid(path, mismatch instanceof InvalidNullException ? "The value must not be null"
					: wrongTypeMessage(mismatch.getTargetType()));
		}
		return invalid("/", "The request body is missing, is not valid JSON or has values of the wrong type");
	}

	private static String wrongTypeMessage(Class<?> targetType) {
		if (targetType == UUID.class) {
			return "The value must be a valid UUID";
		}
		if (targetType != null && Collection.class.isAssignableFrom(targetType)) {
			return "The value must be an array";
		}
		if (targetType != null && targetType.isEnum()) {
			return "The value must be one of " + Arrays.toString(targetType.getEnumConstants());
		}
		return "The value has the wrong type";
	}

	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	ResponseEntity<ErrorEnvelope> typeMismatch(MethodArgumentTypeMismatchException e) {
		if (e.getParameter().hasParameterAnnotation(PathVariable.class)) {
			return error(HttpStatus.NOT_FOUND, NOT_FOUND);
		}
		return invalid(e.getName(), "The value " + e.getValue() + " is not valid");
	}

	@ExceptionHandler(MissingServletRequestPartException.class)
	ResponseEntity<ErrorEnvelope> missingPart(MissingServletRequestPartException e) {
		return invalid("/" + e.getRequestPartName(), "The part " + e.getRequestPartName() + " is required");
	}

	@ExceptionHandler(MaxUploadSizeExceededException.class)
	ResponseEntity<ErrorEnvelope> uploadTooLarge() {
		return invalid("/file", "The image must not exceed " + Image.MAX_BYTES / (1024 * 1024) + " MiB");
	}

	@ExceptionHandler({ StaleCatalogEntryException.class, StaleCatalogOfferException.class, StaleRecipeException.class,
			StaleImageException.class, OptimisticLockingFailureException.class })
	ResponseEntity<ErrorEnvelope> stale() {
		return error(HttpStatus.PRECONDITION_FAILED, "The resource has changed since it was read.");
	}

	@ExceptionHandler(RecipeInUseException.class)
	ResponseEntity<ErrorEnvelope> recipeInUse(RecipeInUseException e) {
		return ResponseEntity.status(HttpStatus.CONFLICT)
				.body(new ErrorEnvelope(new ErrorBody(e.getMessage(), Map.of("offerIds", e.getOfferIds()))));
	}

	/** The current state does not allow the deletion or the change; still without a domain error code. */
	@ExceptionHandler({ DeletionNotAllowedException.class, ArchivedEntryException.class,
			ImageAlreadyAssociatedException.class })
	ResponseEntity<ErrorEnvelope> notAllowedInCurrentState(RuntimeException e) {
		return error(HttpStatus.CONFLICT, e.getMessage());
	}

	/** The only domain error code so far; the contract requires it in this answer of replaceMenuImageFile. */
	@ExceptionHandler(ImageOwnerArchivedException.class)
	ResponseEntity<CodedErrorEnvelope> imageOwnerArchived(ImageOwnerArchivedException e) {
		return ResponseEntity.status(HttpStatus.CONFLICT)
				.body(new CodedErrorEnvelope(new CodedError(e.getMessage(), "IMAGE_OWNER_ARCHIVED")));
	}

	/**
	 * Inventory could not confirm the articles (timeout, unavailable, access denied or an invalid answer),
	 * so nothing was saved; the contract does not document this answer yet.
	 */
	@ExceptionHandler(RestClientException.class)
	ResponseEntity<ErrorEnvelope> inventoryUnavailable(RestClientException e) {
		// The client does not see the cause, so it is logged: it is the only trace of a misconfigured base URL.
		LOG.warn("Inventory could not confirm the articles: {}", e.getMessage());
		return error(HttpStatus.BAD_GATEWAY, "The Inventory service could not confirm the articles; try again later.");
	}

	@ExceptionHandler(MissingRequestHeaderException.class)
	ResponseEntity<ErrorEnvelope> missingHeader(MissingRequestHeaderException e) {
		return error(HttpStatus.PRECONDITION_REQUIRED, "The " + e.getHeaderName() + " header is required.");
	}

	private static ResponseEntity<ErrorEnvelope> invalid(String path, String message) {
		ErrorBody body = new ErrorBody("Check the data sent in the request.",
				Map.of("violations", List.of(new Violation(path, message))));
		return ResponseEntity.unprocessableContent().body(new ErrorEnvelope(body));
	}

	private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String message) {
		return ResponseEntity.status(status).body(new ErrorEnvelope(new ErrorBody(message, null)));
	}

	public record ErrorEnvelope(ErrorBody error) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	public record ErrorBody(String message, Map<String, Object> details) {
	}

	record Violation(String path, String message) {
	}

	record CodedErrorEnvelope(CodedError error) {
	}

	record CodedError(String message, String code) {
	}

}
