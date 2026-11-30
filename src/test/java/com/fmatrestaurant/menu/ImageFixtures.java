package com.fmatrestaurant.menu;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import javax.imageio.ImageIO;
import javax.imageio.spi.IIORegistry;
import javax.imageio.spi.ImageReaderSpi;

import com.fmatrestaurant.menu.domain.model.Image;

/** The image files of the verification cases (IMG-*), generated with {@code ImageIO}. */
public final class ImageFixtures {

	static {
		keepOnlyTheProductionWebpReader();
	}

	private ImageFixtures() {
	}

	/** IMG-PNG-OK: a valid PNG. */
	public static byte[] png() {
		return encode("png", 24, 24);
	}

	/** A valid JPEG. */
	public static byte[] jpeg() {
		return encode("jpg", 32, 32);
	}

	/** IMG-WEBP-OK: a valid WebP. */
	public static byte[] webp() {
		return encode("webp", 28, 28);
	}

	/** IMG-GIF: a valid GIF. */
	public static byte[] gif() {
		return encode("gif", 24, 24);
	}

	/** IMG-11MIB: a JPEG of more than 10485760 bytes. */
	public static byte[] tooBig() {
		return Arrays.copyOf(jpeg(), Image.MAX_BYTES + 1);
	}

	/** IMG-4097: a PNG of 4097 x 100 px. */
	public static byte[] tooWide() {
		return encode("png", Image.MAX_DIMENSION + 1, 100);
	}

	/** IMG-FALSO: a text file, to be declared as {@code image/jpeg}. */
	public static byte[] text() {
		return "This is not an image.".getBytes(StandardCharsets.UTF_8);
	}

	/** IMG-CORRUPTO: a truncated JPEG that cannot be decoded. */
	public static byte[] truncatedJpeg() {
		byte[] jpeg = encode("jpg", 64, 64);
		return Arrays.copyOf(jpeg, jpeg.length / 2);
	}

	private static byte[] encode(String format, int width, int height) {
		BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		Graphics2D graphics = image.createGraphics();
		graphics.setColor(Color.ORANGE);
		graphics.fillRect(0, 0, width / 2, height);
		graphics.dispose();
		try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
			if (!ImageIO.write(image, format, output)) {
				throw new IllegalStateException("ImageIO cannot write " + format);
			}
			return output.toByteArray();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/**
	 * The test dependency that writes WebP also registers a reader. It is removed so that the application reads
	 * WebP with the same reader as in production.
	 */
	private static void keepOnlyTheProductionWebpReader() {
		IIORegistry registry = IIORegistry.getDefaultInstance();
		List<ImageReaderSpi> foreign = new ArrayList<>();
		registry.getServiceProviders(ImageReaderSpi.class, false).forEachRemaining(provider -> {
			if (Arrays.asList(provider.getFormatNames()).contains("webp")
					&& !provider.getClass().getName().startsWith("com.twelvemonkeys.")) {
				foreign.add(provider);
			}
		});
		foreign.forEach(registry::deregisterServiceProvider);
	}

}
