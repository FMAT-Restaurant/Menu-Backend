package com.fmatrestaurant.menu.api.controller;

import static com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL;

import java.math.BigDecimal;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fmatrestaurant.menu.api.ApiExceptionHandler.ErrorBody;
import com.fmatrestaurant.menu.api.ApiExceptionHandler.ErrorEnvelope;
import com.fmatrestaurant.menu.api.MenuApi;
import com.fmatrestaurant.menu.application.service.PrintableMenuService;
import com.fmatrestaurant.menu.api.controller.ImageController.ImageResponse;
import com.fmatrestaurant.menu.api.dto.PageMeta;
import com.fmatrestaurant.menu.application.service.CatalogViewService;
import com.fmatrestaurant.menu.application.service.CatalogViewService.CatalogCategories;
import com.fmatrestaurant.menu.application.service.CatalogViewService.CatalogEntryView;
import com.fmatrestaurant.menu.application.service.CatalogViewService.CatalogOfferView;
import com.fmatrestaurant.menu.application.service.CatalogViewService.CatalogPage;
import com.fmatrestaurant.menu.application.service.DerivedAvailability.OfferAvailability;
import com.fmatrestaurant.menu.application.service.ImageService;
import com.fmatrestaurant.menu.domain.model.CatalogEntry;
import com.fmatrestaurant.menu.domain.model.CatalogOffer;
import com.fmatrestaurant.menu.domain.model.Category;
import com.fmatrestaurant.menu.domain.model.CompositionSlot;
import com.fmatrestaurant.menu.domain.model.OfferStatus;
import com.fmatrestaurant.menu.domain.model.SlotOption;

/**
 * The visible catalog (getMenuCatalog, listMenuCatalogCategories), for whoever has "Ver catálogo". It only exposes
 * what the client presents: no administrative status, source or default selection (RF-CONS-02.CA2,
 * RF-COMP-06.CA2). The ETag and the 304 answers come from the body ({@code WebConfiguration}).
 */
@MenuApi("/menu/catalog")
public class CatalogController {

	private static final Comparator<Category> BY_NAME = Comparator.comparing(Category::getName)
			.thenComparing(Category::getId);

	private final CatalogViewService catalog;

	private final PrintableMenuService printableMenu;

	private final ImageService imageService;

	public CatalogController(CatalogViewService catalog, PrintableMenuService printableMenu,
			ImageService imageService) {
		this.catalog = catalog;
		this.printableMenu = printableMenu;
		this.imageService = imageService;
	}

	/**
	 * The printable menu (getPrintableMenu), for whoever has "Imprimir carta". It is never stored and has no ETag:
	 * this path is not in the ETag filter. {@code Accept} is checked here, before generating anything, and not with
	 * {@code produces}: that would admit {@code application/pdf;q=0} and leave the 406 without its error body.
	 */
	@GetMapping("/printable")
	public ResponseEntity<Object> printable(@RequestHeader HttpHeaders headers) {
		if (!acceptsPdf(headers)) {
			// With the Content-Type already set, the error is written even though Accept does not admit JSON.
			return ResponseEntity.status(HttpStatus.NOT_ACCEPTABLE).contentType(MediaType.APPLICATION_JSON)
					.body(new ErrorEnvelope(new ErrorBody("The printable menu is only available as application/pdf.",
							null)));
		}
		return ResponseEntity.ok()
				.contentType(MediaType.APPLICATION_PDF)
				.cacheControl(CacheControl.noStore())
				.header(HttpHeaders.CONTENT_DISPOSITION,
						ContentDisposition.attachment().filename("carta.pdf").build().toString())
				.body(printableMenu.generate());
	}

	/** Whether the most specific range of {@code Accept} that includes PDF admits it; without ranges, any type. */
	private static boolean acceptsPdf(HttpHeaders headers) {
		List<MediaType> accepted;
		try {
			accepted = headers.getAccept();
		} catch (InvalidMediaTypeException _) {
			return false;
		}
		return accepted.isEmpty() || accepted.stream()
				.filter(range -> range.includes(MediaType.APPLICATION_PDF)
						&& range.getParameters().keySet().stream().allMatch("q"::equalsIgnoreCase))
				.max(Comparator.comparingInt(CatalogController::specificity)
						.thenComparingDouble(MediaType::getQualityValue))
				.map(range -> range.getQualityValue() > 0)
				.orElse(false);
	}

	private static int specificity(MediaType range) {
		if (range.isWildcardType()) {
			return 0;
		}
		return range.isWildcardSubtype() ? 1 : 2;
	}

	@GetMapping
	public CatalogEntryPageResponse entries(@RequestParam(required = false) String q,
			@RequestParam(required = false) String categoryId,
			@RequestParam(defaultValue = "1") int page,
			@RequestParam(defaultValue = "12") int pageSize) {
		CatalogPage result = catalog.page(q, categoryId, page, pageSize);
		Map<UUID, Long> imageVersions = imageService.versions(result.entries().stream()
				.flatMap(view -> Stream.concat(Stream.of(view.entry().getImageId()),
						view.offers().stream().map(offer -> offer.offer().getImageId())))
				.toList());
		return new CatalogEntryPageResponse(
				result.entries().stream().map(view -> CatalogViewEntry.of(view, imageVersions)).toList(),
				new PageMeta(page, pageSize, result.page().getTotalElements(), result.page().getTotalPages()));
	}

	@GetMapping("/categories")
	public CatalogCategoryListResponse categories() {
		CatalogCategories result = catalog.categories();
		return new CatalogCategoryListResponse(result.categories().stream()
				.map(category -> new CatalogCategoryResponse(category.category().getId(), category.category().getName(),
						category.category().getDescription(), category.entryCount()))
				.toList(), new Uncategorized(result.uncategorized()));
	}

	public record CatalogEntryPageResponse(List<CatalogViewEntry> data, PageMeta meta) {
	}

	/** An ACTIVE entry; {@code offers} is empty when it has no ACTIVE offer, and then it is not available. */
	public record CatalogViewEntry(UUID id, String brandName, String description, ImageResponse image,
			List<UUID> categoryIds, @JsonProperty("isAvailable") boolean isAvailable, List<CatalogViewOffer> offers) {

		static CatalogViewEntry of(CatalogEntryView view, Map<UUID, Long> imageVersions) {
			CatalogEntry entry = view.entry();
			return new CatalogViewEntry(entry.getId(), entry.getBrandName(), entry.getDescription(),
					ImageResponse.of(entry.getImageId(), imageVersions),
					entry.getCategories().stream().sorted(BY_NAME).map(Category::getId).toList(), view.available(),
					view.offers().stream().map(offer -> CatalogViewOffer.of(offer, imageVersions)).toList());
		}

	}

	/** An ACTIVE offer, a product sold on its own; its visible name is the brand name plus the tag. */
	public record CatalogViewOffer(UUID id, String presentationTag, BigDecimal basePrice, ImageResponse image,
			@JsonProperty("isAvailable") boolean isAvailable, CatalogViewComposition composition) {

		static CatalogViewOffer of(CatalogOfferView view, Map<UUID, Long> imageVersions) {
			CatalogOffer offer = view.offer();
			OfferAvailability available = view.availability();
			return new CatalogViewOffer(offer.getId(), offer.getPresentationTag(), offer.getBasePrice(),
					ImageResponse.of(offer.getImageId(), imageVersions), available.available(), new CatalogViewComposition(
							offer.getSlots().stream().map(slot -> CatalogViewSlot.of(slot, available)).toList()));
		}

	}

	public record CatalogViewComposition(List<CatalogViewSlot> slots) {
	}

	/** Every slot, in the order of its rounds, with its course and only its ACTIVE options, in order. */
	public record CatalogViewSlot(UUID slotId, String name, int quantity, @JsonInclude(NON_NULL) String course,
			@JsonProperty("isAvailable") boolean isAvailable, List<CatalogViewOption> options) {

		static CatalogViewSlot of(CompositionSlot slot, OfferAvailability available) {
			return new CatalogViewSlot(slot.getId(), slot.getName(), slot.getQuantity(), slot.getCourse(),
					available.slot(slot.getId()),
					slot.getOptions().stream().filter(option -> option.getStatus() == OfferStatus.ACTIVE)
							.map(option -> CatalogViewOption.of(option, available)).toList());
		}

	}

	public record CatalogViewOption(UUID optionId, String displayName,
			@JsonProperty("isAvailable") boolean isAvailable) {

		static CatalogViewOption of(SlotOption option, OfferAvailability available) {
			return new CatalogViewOption(option.getId(), option.getDisplayName(), available.option(option.getId()));
		}

	}

	public record CatalogCategoryListResponse(List<CatalogCategoryResponse> data, Uncategorized uncategorized) {
	}

	/** {@code entryCount} counts only the ACTIVE entries, the ones whoever consults the catalog sees. */
	public record CatalogCategoryResponse(UUID id, String name, @JsonInclude(NON_NULL) String description,
			long entryCount) {
	}

	public record Uncategorized(long entryCount) {
	}

}
