package com.fmatrestaurant.menu.application.service;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.fmatrestaurant.menu.application.exception.ImageNotFoundException;
import com.fmatrestaurant.menu.application.exception.ImageOwnerArchivedException;
import com.fmatrestaurant.menu.application.exception.StaleImageException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.fmatrestaurant.menu.domain.model.EntryStatus;
import com.fmatrestaurant.menu.domain.model.Image;
import com.fmatrestaurant.menu.domain.exception.InvalidFieldException;
import com.fmatrestaurant.menu.infrastructure.repository.CatalogEntryRepository;
import com.fmatrestaurant.menu.infrastructure.repository.ImageRepository;

/**
 * Upload, retrieval and replacement of catalog images. The backend validates the file and assigns its id.
 */
@Service
public class ImageService {

	private final ImageRepository imageRepository;

	private final CatalogEntryRepository entryRepository;

	public ImageService(ImageRepository imageRepository, CatalogEntryRepository entryRepository) {
		this.imageRepository = imageRepository;
		this.entryRepository = entryRepository;
	}

	/**
	 * @throws InvalidFieldException if the file is not a valid image
	 */
	@Transactional
	public Image upload(String declaredContentType, byte[] data) {
		return imageRepository.save(new Image(declaredContentType, data));
	}

	/**
	 * @throws ImageNotFoundException if the image does not exist
	 */
	@Transactional(readOnly = true)
	public Image get(UUID id) {
		return imageRepository.findById(id).orElseThrow(() -> new ImageNotFoundException(id));
	}

	/**
	 * Replaces the file of the image, which keeps its id; the previous file is discarded (RF-IMG-05). The image and
	 * then the entries that own it stay locked until commit, so of two concurrent replacements with the same version
	 * only one is accepted, and an owner cannot be archived in between.
	 *
	 * @param expectedVersion the version the client read
	 * @throws ImageNotFoundException if the image does not exist
	 * @throws StaleImageException if the file was replaced since the expected version
	 * @throws ImageOwnerArchivedException if the image belongs to an ARCHIVED entry or to an offer of one
	 * @throws InvalidFieldException if the file is not a valid image
	 */
	@Transactional
	public Image replace(UUID id, long expectedVersion, String declaredContentType, byte[] data) {
		Image image = imageRepository.findWithLockById(id).orElseThrow(() -> new ImageNotFoundException(id));
		if (image.getVersion() != expectedVersion) {
			throw new StaleImageException(id);
		}
		if (entryRepository.findImageOwnersWithLock(id).stream()
				.anyMatch(entry -> entry.getStatus() == EntryStatus.ARCHIVED)) {
			throw new ImageOwnerArchivedException(id);
		}
		image.replace(declaredContentType, data);
		return image;
	}

	/** The current version of each image, by id; unknown ids are left out. */
	@Transactional(readOnly = true)
	public Map<UUID, Long> versions(Collection<UUID> ids) {
		if (ids.isEmpty()) {
			return Map.of();
		}
		return imageRepository.findVersionsByIds(ids).stream()
				.collect(Collectors.toMap(row -> (UUID) row[0], row -> (Long) row[1]));
	}

}
