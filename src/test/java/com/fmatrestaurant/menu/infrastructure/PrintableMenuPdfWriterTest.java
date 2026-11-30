package com.fmatrestaurant.menu.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import javax.imageio.ImageIO;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import com.fmatrestaurant.menu.infrastructure.pdf.PrintableMenuPdfWriter;
import com.fmatrestaurant.menu.infrastructure.pdf.PrintableMenuPdfWriter.Entry;
import com.fmatrestaurant.menu.infrastructure.pdf.PrintableMenuPdfWriter.Header;
import com.fmatrestaurant.menu.infrastructure.pdf.PrintableMenuPdfWriter.Offer;
import com.fmatrestaurant.menu.infrastructure.pdf.PrintableMenuPdfWriter.Section;

class PrintableMenuPdfWriterTest {

	private static final Header MENU = new Header("Menú", LocalDate.of(2026, 11, 30), "MXN");

	@Test
	void anEntryWithManyOffersStartsOnTheFirstPageAndContinuesOnTheNext() throws Exception {
		UUID imageId = UUID.randomUUID();
		ByteArrayOutputStream image = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), "png", image);
		byte[] imageData = image.toByteArray();
		List<Offer> offers = IntStream.rangeClosed(1, 16)
				.mapToObj(number -> new Offer("Tamaño " + number, BigDecimal.TEN, imageId)).toList();
		byte[] pdf = new PrintableMenuPdfWriter().write(MENU,
				List.of(new Section("Antojitos", List.of(new Entry("Hamburguesa clásica", "Con queso", imageId, offers)))),
				_ -> imageData);

		try (var document = Loader.loadPDF(pdf)) {
			assertTrue(document.getNumberOfPages() > 1);
			PDFTextStripper stripper = new PDFTextStripper();
			stripper.setEndPage(1);
			assertTrue(stripper.getText(document).contains("Hamburguesa clásica"));
			stripper.setStartPage(2);
			stripper.setEndPage(document.getNumberOfPages());
			assertTrue(stripper.getText(document).contains("Tamaño 16"));
		}
	}

	@Test
	void aSectionStartsOnTheSamePageAsItsFirstEntry() throws Exception {
		UUID imageId = UUID.randomUUID();
		ByteArrayOutputStream image = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB), "png", image);
		byte[] imageData = image.toByteArray();
		List<Offer> offers = IntStream.rangeClosed(1, 8)
				.mapToObj(number -> new Offer("Tamaño " + number, BigDecimal.TEN, imageId)).toList();
		List<Section> sections = List.of(
				new Section("Antojitos", List.of(new Entry("Hamburguesa", "Con queso", imageId, offers))),
				new Section("Bebidas", List.of(new Entry("Agua de limón", "Limón fresco", imageId, offers.subList(0, 1)))));
		byte[] pdf = new PrintableMenuPdfWriter().write(MENU, sections, _ -> imageData);

		try (var document = Loader.loadPDF(pdf)) {
			assertEquals(2, document.getNumberOfPages());
			PDFTextStripper stripper = new PDFTextStripper();
			stripper.setEndPage(1);
			String firstPage = stripper.getText(document);
			assertTrue(firstPage.contains("Tamaño 8"), firstPage);
			assertFalse(firstPage.contains("Bebidas"), firstPage);
			stripper.setStartPage(2);
			stripper.setEndPage(2);
			String secondPage = stripper.getText(document);
			assertTrue(secondPage.contains("Bebidas") && secondPage.contains("Agua de limón"), secondPage);
		}
	}

	@Test
	void aPhotoWithExifOrientationPrintsUpright() throws Exception {
		BufferedImage pixels = new BufferedImage(60, 30, BufferedImage.TYPE_INT_RGB);
		var graphics = pixels.createGraphics();
		try {
			graphics.setColor(Color.RED);
			graphics.fillRect(0, 0, 30, 30);
			graphics.setColor(Color.BLUE);
			graphics.fillRect(30, 0, 30, 30);
		} finally {
			graphics.dispose();
		}
		ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
		ImageIO.write(pixels, "jpeg", jpeg);
		byte[] unrotated = jpeg.toByteArray();
		jpeg.reset();
		jpeg.write(unrotated, 0, 2);
		// EXIF APP1 segment with orientation 6 (90 degrees clockwise).
		jpeg.write(HexFormat.of().parseHex("ffe100224578696600004d4d002a00000008000101120003000000010006000000000000"));
		jpeg.write(unrotated, 2, unrotated.length - 2);
		byte[] imageData = jpeg.toByteArray();
		UUID imageId = UUID.randomUUID();
		Entry entry = new Entry("Agua de limón", "Limón fresco", imageId, List.of());
		byte[] pdf = new PrintableMenuPdfWriter().write(MENU, List.of(new Section("Bebidas", List.of(entry))),
				_ -> imageData);

		try (var document = Loader.loadPDF(pdf)) {
			var resources = document.getPage(0).getResources();
			var image = (PDImageXObject) resources.getXObject(resources.getXObjectNames().iterator().next());
			assertEquals(30, image.getWidth());
			assertEquals(60, image.getHeight());
			BufferedImage extracted = image.getImage();
			assertTrue(new Color(extracted.getRGB(15, 10)).getRed() > 200);
			assertTrue(new Color(extracted.getRGB(15, 50)).getBlue() > 200);
		}
	}

}
