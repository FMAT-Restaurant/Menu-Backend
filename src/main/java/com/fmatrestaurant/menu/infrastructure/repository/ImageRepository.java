package com.fmatrestaurant.menu.infrastructure.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.fmatrestaurant.menu.domain.model.Image;

import jakarta.persistence.LockModeType;

public interface ImageRepository extends JpaRepository<Image, UUID> {

	/**
	 * Loads the image and locks its row until the end of the transaction, so its replacements are checked and
	 * applied one at a time.
	 */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	Optional<Image> findWithLockById(UUID id);

	/** Pairs of id and version of the images, without loading their files. */
	@Query("select i.id, i.version from Image i where i.id in :ids")
	List<Object[]> findVersionsByIds(@Param("ids") Collection<UUID> ids);

	/** Only the file of the image, without managing the entity. */
	@Query("select i.data from Image i where i.id = :id")
	Optional<byte[]> findDataById(@Param("id") UUID id);

}
