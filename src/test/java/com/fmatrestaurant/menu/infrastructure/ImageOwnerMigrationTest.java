package com.fmatrestaurant.menu.infrastructure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Verifies the backfill of image owners without touching a deployed database. */
class ImageOwnerMigrationTest {

	private static final String ENTRY_IMAGE = "00000000-0000-0000-0000-000000000001";

	private static final String OFFER_IMAGE = "00000000-0000-0000-0000-000000000002";

	private static final String UNUSED_IMAGE = "00000000-0000-0000-0000-000000000003";

	private static final String ENTRY = "10000000-0000-0000-0000-000000000001";

	private static final String OFFER = "20000000-0000-0000-0000-000000000001";

	@Test
	void assignsTheOwnersAndRejectsSharedImagesWithoutChanges() throws Exception {
		String script = Files.readString(Path.of("docs/sql/image-owner.sql"));
		try (var postgres = new PostgreSQLContainer("postgres:18.6")) {
			postgres.start();
			try (var connection = DriverManager.getConnection(postgres.getJdbcUrl(),
					postgres.getUsername(), postgres.getPassword()); var statement = connection.createStatement()) {
				statement.execute("CREATE TABLE image (id uuid PRIMARY KEY)");
				statement.execute("CREATE TABLE catalog_entry (id uuid PRIMARY KEY, image_id uuid NOT NULL)");
				statement.execute("CREATE TABLE catalog_offer (id uuid PRIMARY KEY, entry_id uuid NOT NULL, "
						+ "image_id uuid NOT NULL)");
				statement.execute("INSERT INTO image VALUES ('" + ENTRY_IMAGE + "'), ('" + OFFER_IMAGE + "'), ('"
						+ UNUSED_IMAGE + "')");
				statement.execute("INSERT INTO catalog_entry VALUES ('" + ENTRY + "', '" + ENTRY_IMAGE + "')");
				statement.execute("INSERT INTO catalog_offer VALUES ('" + OFFER + "', '" + ENTRY + "', '"
						+ ENTRY_IMAGE + "')");

				SQLException shared = assertThrows(SQLException.class, () -> statement.execute(script));
				for (String detail : new String[] { ENTRY_IMAGE, "ENTRY " + ENTRY, "OFFER " + OFFER }) {
					assertTrue(shared.getMessage().contains(detail), shared.getMessage());
				}
				statement.execute("ROLLBACK");
				assertEquals(0, count(statement, "information_schema.columns WHERE table_name = 'image' "
						+ "AND column_name IN ('owner_type', 'owner_id')"));

				statement.execute("UPDATE catalog_offer SET image_id = '" + OFFER_IMAGE + "'");
				statement.execute(script);
				// Running it again changes nothing.
				statement.execute(script);

				assertEquals(1, count(statement, "image WHERE id = '" + ENTRY_IMAGE
						+ "' AND owner_type = 'ENTRY' AND owner_id = '" + ENTRY + "'"));
				assertEquals(1, count(statement, "image WHERE id = '" + OFFER_IMAGE
						+ "' AND owner_type = 'OFFER' AND owner_id = '" + OFFER + "'"));
				assertEquals(1, count(statement, "image WHERE id = '" + UNUSED_IMAGE
						+ "' AND owner_type IS NULL AND owner_id IS NULL"));
				assertThrows(SQLException.class, () -> statement.execute(
						"UPDATE image SET owner_type = 'ENTRY' WHERE id = '" + UNUSED_IMAGE + "'"));
			}
		}
	}

	private static int count(Statement statement, String fromClause) throws SQLException {
		try (var result = statement.executeQuery("SELECT count(*) FROM " + fromClause)) {
			assertTrue(result.next());
			return result.getInt(1);
		}
	}

}
