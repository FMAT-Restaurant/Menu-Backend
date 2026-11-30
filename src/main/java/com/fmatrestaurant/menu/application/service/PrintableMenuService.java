package com.fmatrestaurant.menu.application.service;

import java.text.Collator;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import com.fmatrestaurant.menu.application.service.CatalogViewService.ActiveEntry;
import com.fmatrestaurant.menu.domain.model.CatalogOffer;
import com.fmatrestaurant.menu.domain.model.Category;
import com.fmatrestaurant.menu.infrastructure.pdf.PrintableMenuPdfWriter;
import com.fmatrestaurant.menu.infrastructure.pdf.PrintableMenuPdfWriter.Entry;
import com.fmatrestaurant.menu.infrastructure.pdf.PrintableMenuPdfWriter.Header;
import com.fmatrestaurant.menu.infrastructure.pdf.PrintableMenuPdfWriter.Offer;
import com.fmatrestaurant.menu.infrastructure.pdf.PrintableMenuPdfWriter.Section;
import com.fmatrestaurant.menu.infrastructure.repository.ImageRepository;

/**
 * The printable menu (RF-CONS-06 to RF-CONS-08), generated on each request and never stored. Entries, offers,
 * categories and images are read in one REPEATABLE READ transaction, so a concurrent change is either in the whole
 * document or not at all.
 */
@Service
public class PrintableMenuService {

	private static final String UNCATEGORIZED = "Sin categoría";

	private static final Locale SPANISH = Locale.forLanguageTag("es-MX");

	private final CatalogViewService catalog;

	private final ImageRepository imageRepository;

	private final PrintableMenuPdfWriter writer;

	private final String menuName;

	// ponytail: OPEN-001 leaves the origin of the currency open, so it is configuration for now.
	private final String currency;

	private final ZoneId zone;

	public PrintableMenuService(CatalogViewService catalog, ImageRepository imageRepository,
			PrintableMenuPdfWriter writer, @Value("${menu.printable.name:Menú}") String menuName,
			@Value("${menu.printable.currency:MXN}") String currency,
			@Value("${menu.printable.zone:America/Merida}") ZoneId zone) {
		this.catalog = catalog;
		this.imageRepository = imageRepository;
		this.writer = writer;
		this.menuName = menuName;
		this.currency = currency;
		this.zone = zone;
	}

	/** The PDF with the catalog as it is now. */
	@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
	public byte[] generate() {
		return writer.write(new Header(menuName, LocalDate.now(zone), currency), sections(catalog.sellableEntries()),
				this::imageData);
	}

	private byte[] imageData(UUID id) {
		// A projection, so the persistence context does not keep every original file until the end.
		return imageRepository.findDataById(id)
				.orElseThrow(() -> new IllegalStateException("The image " + id + " of the catalog does not exist"));
	}

	/**
	 * One section per category with entries, in alphabetical order, then the entries without categories. Names are
	 * compared with the Spanish collation, so accents and lowercase letters do not alter the alphabetical order.
	 */
	private static List<Section> sections(List<ActiveEntry> sellable) {
		Collator alphabet = Collator.getInstance(SPANISH);
		Comparator<ActiveEntry> byBrand = Comparator
				.comparing((ActiveEntry active) -> active.entry().getBrandName(), alphabet::compare)
				.thenComparing(active -> active.entry().getId());
		Map<Category, List<ActiveEntry>> byCategory = new TreeMap<>(Comparator
				.comparing(Category::getName, alphabet::compare).thenComparing(Category::getId));
		List<ActiveEntry> uncategorized = new ArrayList<>();
		for (ActiveEntry active : sellable.stream().sorted(byBrand).toList()) {
			if (active.entry().getCategories().isEmpty()) {
				uncategorized.add(active);
			}
			active.entry().getCategories()
					.forEach(category -> byCategory.computeIfAbsent(category, _ -> new ArrayList<>()).add(active));
		}
		Comparator<CatalogOffer> byTag = Comparator.comparing(CatalogOffer::getPresentationTag, alphabet::compare)
				.thenComparing(CatalogOffer::getId);
		List<Section> sections = new ArrayList<>();
		byCategory.forEach((category, entries) -> sections.add(section(category.getName(), entries, byTag)));
		if (!uncategorized.isEmpty()) {
			sections.add(section(UNCATEGORIZED, uncategorized, byTag));
		}
		return sections;
	}

	private static Section section(String title, List<ActiveEntry> entries, Comparator<CatalogOffer> byTag) {
		return new Section(title, entries.stream()
				.map(active -> new Entry(active.entry().getBrandName(), active.entry().getDescription(),
						active.entry().getImageId(), active.offers().stream().sorted(byTag)
								.map(offer -> new Offer(offer.getPresentationTag(), offer.getBasePrice(),
										offer.getImageId()))
								.toList()))
				.toList());
	}

}
