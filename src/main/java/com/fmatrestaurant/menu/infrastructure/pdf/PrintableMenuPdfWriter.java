package com.fmatrestaurant.menu.infrastructure.pdf;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import javax.imageio.ImageIO;

import org.openpdf.text.Document;
import org.openpdf.text.DocumentException;
import org.openpdf.text.Font;
import org.openpdf.text.Image;
import org.openpdf.text.PageSize;
import org.openpdf.text.Paragraph;
import org.openpdf.text.Rectangle;
import org.openpdf.text.pdf.BaseFont;
import org.openpdf.text.pdf.PdfPCell;
import org.openpdf.text.pdf.PdfPTable;
import org.openpdf.text.pdf.PdfWriter;
import org.springframework.stereotype.Component;

import com.drew.imaging.ImageMetadataReader;
import com.drew.imaging.ImageProcessingException;
import com.drew.metadata.exif.ExifDirectoryBase;
import com.drew.metadata.exif.ExifIFD0Directory;

/**
 * Lays out the printable menu with OpenPDF, in the order it receives it. Images are decoded with ImageIO, the same
 * decoder that accepted the upload (WebP included), and embedded as downscaled JPEG with the EXIF orientation applied.
 *
 * <p>Everything, headings included, is added as a table: OpenPDF writes tables and loose paragraphs to different
 * layers of the page, and mixing them would break the reading order of the text.
 */
@Component
public class PrintableMenuPdfWriter {

	/** Longest side, in pixels, of an embedded image; enough to print it at its size on the page. */
	private static final int MAX_IMAGE_SIDE = 480;

	private static final float ENTRY_IMAGE_SIZE = 90;

	private static final float OFFER_IMAGE_SIZE = 55;

	private static final float[] COLUMNS = { 1, 4 };

	private static final BaseFont BOLD = font("liberation/LiberationSans-Bold.ttf");

	private static final BaseFont REGULAR = font("liberation/LiberationSans-Regular.ttf");

	private static final Font TITLE = new Font(BOLD, 20);

	private static final Font SECTION = new Font(BOLD, 15);

	private static final Font BRAND = new Font(BOLD, 12);

	private static final Font TEXT = new Font(REGULAR, 10);

	public record Header(String menuName, LocalDate date, String currency) {
	}

	public record Section(String title, List<Entry> entries) {
	}

	public record Entry(String brandName, String description, UUID imageId, List<Offer> offers) {
	}

	public record Offer(String presentationTag, BigDecimal basePrice, UUID imageId) {
	}

	/** @param imageData the file of each image; asked once per image */
	public byte[] write(Header header, List<Section> sections, Function<UUID, byte[]> imageData) {
		ByteArrayOutputStream output = new ByteArrayOutputStream();
		Map<UUID, Image> images = new HashMap<>();
		Function<UUID, Image> image = id -> images.computeIfAbsent(id, key -> embeddable(imageData.apply(key)));
		try {
			Document document = new Document(PageSize.A4, 40, 40, 40, 40);
			PdfWriter writer = PdfWriter.getInstance(document, output);
			document.open();
			document.add(line(header.menuName(), TITLE));
			document.add(line("Fecha de generación: " + header.date().format(DateTimeFormatter.ISO_LOCAL_DATE)
					+ "    Moneda: " + header.currency(), TEXT));
			for (Section section : sections) {
				writeSection(document, writer, section, header.currency(), image);
			}
			document.close();
		} catch (DocumentException e) {
			throw new IllegalStateException("The printable menu could not be generated", e);
		}
		return output.toByteArray();
	}

	private static void writeSection(Document document, PdfWriter writer, Section section, String currency,
			Function<UUID, Image> images) throws DocumentException {
		PdfPTable heading = line(section.title(), SECTION);
		PdfPTable firstEntry = table(currency, section.entries().getFirst(), images);
		float pageWidth = document.right() - document.left();
		heading.setTotalWidth(pageWidth);
		firstEntry.setTotalWidth(pageWidth);
		float firstRowHeight = heading.getTotalHeight() + heading.spacingAfter() + firstEntry.getRowHeight(0);
		if (firstRowHeight > document.top() - document.bottom()) {
			firstEntry.setSplitLate(false);
		} else if (firstRowHeight > writer.getVerticalPosition(true) - document.bottom()) {
			document.newPage();
		}
		document.add(heading);
		document.add(firstEntry);
		for (Entry entry : section.entries().subList(1, section.entries().size())) {
			document.add(table(currency, entry, images));
		}
	}

	private static PdfPTable line(String text, Font font) {
		PdfPTable table = new PdfPTable(1);
		table.setWidthPercentage(100);
		table.setSpacingAfter(6);
		table.addCell(textCell(new Paragraph(text, font)));
		return table;
	}

	/** The entry followed by its offers. The table can continue on subsequent pages. */
	private static PdfPTable table(String currency, Entry entry, Function<UUID, Image> images) {
		PdfPTable table = new PdfPTable(COLUMNS);
		table.setWidthPercentage(100);
		table.setSpacingAfter(12);
		table.addCell(imageCell(images.apply(entry.imageId()), ENTRY_IMAGE_SIZE));
		table.addCell(textCell(new Paragraph(entry.brandName(), BRAND), new Paragraph(entry.description(), TEXT)));
		for (Offer offer : entry.offers()) {
			table.addCell(imageCell(images.apply(offer.imageId()), OFFER_IMAGE_SIZE));
			table.addCell(textCell(new Paragraph(offer.presentationTag(), TEXT),
					new Paragraph(currency + " " + price(offer.basePrice()), TEXT)));
		}
		return table;
	}

	/** At least two decimals, and never rounded: OPEN-001 leaves the precision open. */
	private static String price(BigDecimal price) {
		BigDecimal exact = price.stripTrailingZeros();
		return (exact.scale() < 2 ? exact.setScale(2) : exact).toPlainString();
	}

	private static PdfPCell textCell(Paragraph... paragraphs) {
		PdfPCell cell = new PdfPCell();
		cell.setBorder(Rectangle.NO_BORDER);
		for (Paragraph paragraph : paragraphs) {
			cell.addElement(paragraph);
		}
		return cell;
	}

	private static PdfPCell imageCell(Image source, float size) {
		Image image = Image.getInstance(source);
		image.scaleToFit(size, size);
		PdfPCell cell = new PdfPCell(image, false);
		cell.setBorder(Rectangle.NO_BORDER);
		cell.setPadding(4);
		return cell;
	}

	private static BaseFont font(String resource) {
		try {
			return BaseFont.createFont(resource, BaseFont.IDENTITY_H, BaseFont.EMBEDDED);
		} catch (DocumentException | IOException e) {
			throw new IllegalStateException("The printable menu font could not be loaded", e);
		}
	}

	/** Decodes the file, scales it down and re-encodes it as JPEG over white, as JPEG has no transparency. */
	private static Image embeddable(byte[] file) {
		try {
			BufferedImage source = ImageIO.read(new ByteArrayInputStream(file));
			if (source == null) {
				throw new IllegalStateException("A stored image could not be decoded");
			}
			int orientation = orientation(file);
			boolean transposed = orientation >= 5 && orientation <= 8;
			int orientedWidth = transposed ? source.getHeight() : source.getWidth();
			int orientedHeight = transposed ? source.getWidth() : source.getHeight();
			double scale = Math.min(1.0, (double) MAX_IMAGE_SIDE / Math.max(orientedWidth, orientedHeight));
			int width = Math.max(1, (int) Math.round(orientedWidth * scale));
			int height = Math.max(1, (int) Math.round(orientedHeight * scale));
			BufferedImage target = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
			Graphics2D graphics = target.createGraphics();
			try {
				graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
						RenderingHints.VALUE_INTERPOLATION_BILINEAR);
				graphics.setColor(Color.WHITE);
				graphics.fillRect(0, 0, width, height);
				graphics.scale((double) width / orientedWidth, (double) height / orientedHeight);
				graphics.drawImage(source, orientationTransform(orientation, source.getWidth(), source.getHeight()),
						null);
			} finally {
				graphics.dispose();
			}
			ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
			ImageIO.write(target, "jpeg", jpeg);
			return Image.getInstance(jpeg.toByteArray());
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		} catch (DocumentException e) {
			throw new IllegalStateException("A stored image could not be embedded", e);
		}
	}

	private static int orientation(byte[] file) {
		try {
			ExifIFD0Directory exif = ImageMetadataReader.readMetadata(new ByteArrayInputStream(file), file.length)
					.getFirstDirectoryOfType(ExifIFD0Directory.class);
			Integer orientation = exif == null ? null : exif.getInteger(ExifDirectoryBase.TAG_ORIENTATION);
			return orientation == null ? 1 : orientation;
		} catch (ImageProcessingException | IOException _) {
			// The file already decoded successfully. Optional metadata does not prevent embedding it.
			return 1;
		}
	}

	private static AffineTransform orientationTransform(int orientation, double width, double height) {
		return switch (orientation) {
			case 2 -> new AffineTransform(-1, 0, 0, 1, width, 0);
			case 3 -> new AffineTransform(-1, 0, 0, -1, width, height);
			case 4 -> new AffineTransform(1, 0, 0, -1, 0, height);
			case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
			case 6 -> new AffineTransform(0, 1, -1, 0, height, 0);
			case 7 -> new AffineTransform(0, -1, -1, 0, height, width);
			case 8 -> new AffineTransform(0, -1, 1, 0, 0, width);
			default -> new AffineTransform();
		};
	}

}
