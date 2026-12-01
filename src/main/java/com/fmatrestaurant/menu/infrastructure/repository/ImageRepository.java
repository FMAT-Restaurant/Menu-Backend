package com.fmatrestaurant.menu.infrastructure.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.fmatrestaurant.menu.domain.model.Image;
import com.fmatrestaurant.menu.domain.model.ImageOwnerType;

import jakarta.persistence.LockModeType;

public interface ImageRepository extends JpaRepository<Image, UUID> {

	String ENTRY_AND_OFFER_IMAGE_IDS = """
			select id from image
			where (owner_type = 'ENTRY' and owner_id = :entryId)
				or (owner_type = 'OFFER' and owner_id in (select o.id from catalog_offer o where o.entry_id = :entryId))
			order by id
			""";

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

	boolean existsByIdAndOwnerIdIsNotNull(UUID id);

	/**
	 * Assigns the owner only if the image has none. It is a single conditional update, so of two concurrent claims the
	 * second waits for the first to end and, if that one committed, changes nothing.
	 *
	 * @return 1 if the image was claimed, 0 if it already has an owner or does not exist
	 */
	@Modifying(flushAutomatically = true)
	@Query("update Image i set i.ownerType = :ownerType, i.ownerId = :ownerId where i.id = :id and i.ownerId is null")
	int claim(@Param("id") UUID id, @Param("ownerType") ImageOwnerType ownerType, @Param("ownerId") UUID ownerId);

	/**
	 * Locks the image of an offer until the end of the transaction, without loading its file. A deletion takes this
	 * lock before the one of the offer or entry, the order of a replacement, so they cannot deadlock.
	 */
	@Query(value = "select id from image where owner_type = 'OFFER' and owner_id = :offerId for update",
			nativeQuery = true)
	List<UUID> lockOfOffer(@Param("offerId") UUID offerId);

	/** Like {@link #lockOfOffer}, for the images of an entry and of its offers, always in the same order. */
	@Query(value = ENTRY_AND_OFFER_IMAGE_IDS + "for update", nativeQuery = true)
	List<UUID> lockOfEntryAndItsOffers(@Param("entryId") UUID entryId);

	@Query(value = ENTRY_AND_OFFER_IMAGE_IDS, nativeQuery = true)
	List<UUID> findIdsOfEntryAndItsOffers(@Param("entryId") UUID entryId);

	/** Deletes the images of the owners, with their files, without loading them. */
	@Modifying(flushAutomatically = true)
	@Query("delete from Image i where i.ownerType = :ownerType and i.ownerId in :ownerIds")
	void deleteOwnedBy(@Param("ownerType") ImageOwnerType ownerType, @Param("ownerIds") Collection<UUID> ownerIds);

}
