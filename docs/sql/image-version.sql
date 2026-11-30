-- Run once before starting the updated backend against an existing PostgreSQL database.
-- JPA creates the column automatically for fresh databases.
-- Existing images start at version 0, so their public URLs do not change.
BEGIN;
ALTER TABLE image ADD COLUMN IF NOT EXISTS version bigint NOT NULL DEFAULT 0;
COMMIT;
