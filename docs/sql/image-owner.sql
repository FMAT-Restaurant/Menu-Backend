-- Run once before starting the updated backend against an existing PostgreSQL database, after image-version.sql and
-- with the backend stopped. JPA creates the columns automatically for fresh databases.
-- Every image gets as owner the entry or offer that uses it; the images that nothing uses stay without owner.
-- If an image is used by more than one resource, nothing changes and the error lists each case: give all but one of
-- those resources their own image row, update their image_id and run the script again.
BEGIN;
LOCK TABLE image, catalog_entry, catalog_offer IN SHARE ROW EXCLUSIVE MODE;

DO $$
DECLARE
	shared text;
BEGIN
	SELECT string_agg(format('image %s used by %s', image_id, owners), '; ' ORDER BY image_id) INTO shared
	FROM (
		SELECT image_id, string_agg(owner_type || ' ' || owner_id, ', ' ORDER BY owner_type, owner_id) AS owners
		FROM (
			SELECT image_id, 'ENTRY' AS owner_type, id AS owner_id FROM catalog_entry
			UNION ALL
			SELECT image_id, 'OFFER', id FROM catalog_offer
		) AS uses
		GROUP BY image_id
		HAVING count(*) > 1
	) AS ambiguous;
	IF shared IS NOT NULL THEN
		RAISE EXCEPTION 'Ambiguous image ownership, each image must be used by only one resource: %', shared;
	END IF;
END $$;

ALTER TABLE image ADD COLUMN IF NOT EXISTS owner_type varchar(16);
ALTER TABLE image ADD COLUMN IF NOT EXISTS owner_id uuid;

UPDATE image i SET owner_type = 'ENTRY', owner_id = e.id
FROM catalog_entry e
WHERE e.image_id = i.id AND i.owner_id IS NULL;

UPDATE image i SET owner_type = 'OFFER', owner_id = o.id
FROM catalog_offer o
WHERE o.image_id = i.id AND i.owner_id IS NULL;

ALTER TABLE image DROP CONSTRAINT IF EXISTS ck_image_owner;
ALTER TABLE image ADD CONSTRAINT ck_image_owner CHECK (
	(owner_type IS NULL AND owner_id IS NULL)
	OR (owner_type IS NOT NULL AND owner_id IS NOT NULL AND owner_type IN ('ENTRY', 'OFFER')));
ALTER TABLE image DROP CONSTRAINT IF EXISTS uk_image_owner;
ALTER TABLE image ADD CONSTRAINT uk_image_owner UNIQUE (owner_type, owner_id);
COMMIT;
