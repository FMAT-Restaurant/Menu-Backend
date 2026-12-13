package com.fmatrestaurant.menu.api.controller;

import com.fmatrestaurant.menu.api.MenuApi;
import java.io.IOException;
import java.util.Map;
import java.util.UUID;

import com.fmatrestaurant.menu.api.Revisions;
import com.fmatrestaurant.menu.api.dto.DataResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.multipart.MultipartFile;

import com.fmatrestaurant.menu.application.service.ImageService;
import com.fmatrestaurant.menu.domain.model.Image;

@MenuApi(ImageController.PATH)
public class ImageController {

	/** Relative to the API version. */
	static final String PATH = "/menu/media/images";

	private final ImageService imageService;

	public ImageController(ImageService imageService) {
		this.imageService = imageService;
	}

	@PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ResponseEntity<DataResponse<ImageResponse>> upload(@RequestPart("file") MultipartFile file)
			throws IOException {
		Image image = imageService.upload(file.getContentType(), file.getBytes());
		return respond(HttpStatus.CREATED, image);
	}

	/**
	 * getMenuImage: the image and its current ETag, to send in If-Match when the file is replaced. It is public, without
	 * token nor permissions; clients show images from the public {@code url} ({@link PublicImageController}).
	 * Spring answers 304 when If-None-Match matches the ETag of the response.
	 */
	@GetMapping("/{imageId}")
	public ResponseEntity<DataResponse<ImageResponse>> get(@PathVariable UUID imageId) {
		return respond(HttpStatus.OK, imageService.get(imageId));
	}

	/** replaceMenuImageFile: the id stays, while the URLs and the ETag change. */
	@PutMapping(path = "/{imageId}", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ResponseEntity<DataResponse<ImageResponse>> replace(@PathVariable UUID imageId,
			@RequestHeader(HttpHeaders.IF_MATCH) String ifMatch, @RequestPart("file") MultipartFile file)
			throws IOException {
		Image image = imageService.replace(imageId, expectedVersion(imageId, ifMatch), file.getContentType(),
				file.getBytes());
		return respond(HttpStatus.OK, image);
	}

	private static ResponseEntity<DataResponse<ImageResponse>> respond(HttpStatus status, Image image) {
		return ResponseEntity.status(status)
				.eTag(etag(image.getId(), image.getVersion()))
				.body(new DataResponse<>(ImageResponse.of(image.getId(), image.getVersion())));
	}

	private static long expectedVersion(UUID imageId, String ifMatch) {
		String tag = ifMatch.strip();
		if (tag.equals(etag(imageId, 0))) {
			return 0;
		}
		long version = Revisions.strongVersion(tag);
		return version > 0 && tag.equals(etag(imageId, version)) ? version : -1;
	}

	private static String etag(UUID imageId, long version) {
		// The initial tag also appears in upload responses saved before replacements were supported.
		return version == 0 ? "\"" + imageId + "\"" : Revisions.strong(version, imageId.toString().replace("-", ""));
	}

	/**
	 * What the ETag of a resource adds for its image, whose replacement changes the URLs in the representation
	 * without a new version of the resource; empty while the file was never replaced.
	 */
	static String etagSuffix(UUID imageId, Map<UUID, Long> versions) {
		long version = versions.getOrDefault(imageId, 0L);
		return version == 0 ? "" : "i" + version;
	}

	/** {@code url} and {@code thumbnailUrl} are the public file, readable without permissions nor token. */
	public record ImageResponse(UUID id, String url, String thumbnailUrl) {

		static ImageResponse of(UUID id, long version) {
			String url = PublicImageController.url(id, version);
			// ponytail: no thumbnails are generated yet, the original is served for both.
			return new ImageResponse(id, url, url);
		}

		/** @param versions the current versions of at least this image, from {@link ImageService#versions} */
		static ImageResponse of(UUID id, Map<UUID, Long> versions) {
			return of(id, versions.getOrDefault(id, 0L).longValue());
		}

	}

}
