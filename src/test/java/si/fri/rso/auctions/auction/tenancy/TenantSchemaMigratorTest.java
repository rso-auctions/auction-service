package si.fri.rso.auctions.auction.tenancy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agroal.api.AgroalDataSource;
import io.quarkus.test.junit.QuarkusTest;
import jakarta.inject.Inject;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import liquibase.exception.LiquibaseException;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.Test;

@QuarkusTest
class TenantSchemaMigratorTest {

  @Inject TenantRegistry tenantRegistry;
  @Inject TenantSchemaMigrator migrator;
  @Inject AgroalDataSource dataSource;
  @Inject SessionFactory sessionFactory;

  @Test
  void everyTenantHasItsOwnMigratedSchema() throws SQLException {
    for (String tenantId : tenantRegistry.ids()) {
      assertTrue(tableExists(TenantRegistry.schemaFor(tenantId), "auction_summaries"), "tenant " + tenantId);
    }
  }

  @Test
  void entitiesMatchTheMigratedSchemaOfEveryTenant() {
    // Replaces schema-management=validate, which cannot work with schema-per-tenant: it runs at boot, before the
    // tenant schemas exist, and against the default schema.
    for (String tenantId : tenantRegistry.ids()) {
      sessionFactory.getSchemaManager().forSchema(TenantRegistry.schemaFor(tenantId)).validateMappedObjects();
    }
  }

  @Test
  void migratingAgainChangesNothing() throws SQLException, LiquibaseException {
    Map<String, Integer> before = new HashMap<>();
    for (String tenantId : tenantRegistry.ids()) {
      before.put(tenantId, countAppliedChangeSets(tenantId));
    }

    migrator.migrateAll();

    for (String tenantId : tenantRegistry.ids()) {
      assertEquals(before.get(tenantId), countAppliedChangeSets(tenantId), "change sets in tenant " + tenantId);
    }
  }

  @Test
  void bootSchemaHoldsNoTenantTables() throws SQLException {
    assertFalse(tableExists(SchemaTenantResolver.BOOT_SCHEMA, "auction_summaries"));
  }

  private boolean tableExists(String schema, String table) throws SQLException {
    try (Connection connection = dataSource.getConnection();
        PreparedStatement statement =
            connection.prepareStatement(
                "select 1 from information_schema.tables where table_schema = ? and table_name = ?")) {
      statement.setString(1, schema);
      statement.setString(2, table);
      try (ResultSet result = statement.executeQuery()) {
        return result.next();
      }
    }
  }

  private int countAppliedChangeSets(String tenantId) throws SQLException {
    try (Connection connection = dataSource.getConnection();
        Statement statement = connection.createStatement();
        ResultSet result =
            statement.executeQuery(
                "select count(*) from " + TenantRegistry.schemaFor(tenantId) + ".databasechangelog")) {
      result.next();
      return result.getInt(1);
    }
  }
}
