package com.fmatrestaurant.menu.infrastructure.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.fmatrestaurant.menu.domain.model.Image;

public interface ImageRepository extends JpaRepository<Image, UUID> {

	/** Only the file of the image, without managing the entity. */
	@Query("select i.data from Image i where i.id = :id")
	Optional<byte[]> findDataById(@Param("id") UUID id);

}
