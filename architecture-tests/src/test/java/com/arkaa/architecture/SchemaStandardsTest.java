package com.arkaa.architecture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.auth.adapter.out.persistence.PermissionAccounts;
import com.arkaa.patient.adapter.out.persistence.PatientStore;
import com.arkaa.patient.adapter.out.persistence.RegistrationExportReader;
import com.arkaa.patient.adapter.out.privacy.IdentifierProtector;
import com.arkaa.patient.application.Directory;
import com.arkaa.patient.application.RegistrationExport;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class SchemaStandardsTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final List<String> SCHEMAS =
      List.of(
          "audit_service",
          "auth_service",
          "configuration_service",
          "document_service",
          "encounter_service",
          "file_service",
          "licence_service",
          "notification_service",
          "order_service",
          "organisation_service",
          "practitioner_service",
          "patient_service",
          "workflow_service");

  @Test
  void migrations_freshServiceSchemas_followDatabaseStandards() throws IOException {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    var jdbc = new JdbcTemplate(source);
    String provisioning =
        Files.readString(Path.of("..", "config", "provision-service-schemas.sql"));
    jdbc.execute(provisioning);
    for (String schema : SCHEMAS) {
      var owner = new PGSimpleDataSource();
      owner.setURL(DATABASE.getJdbcUrl());
      owner.setUser(DATABASE.getUsername());
      owner.setPassword(DATABASE.getPassword());
      owner.setOptions("-c role=" + schema + "_owner");
      ServiceMigrations.migrate(owner, schema);
      assertEquals(
          0,
          jdbc.queryForObject(
              """
              SELECT count(*) FROM %s.flyway_schema_history
              WHERE type = 'SQL' AND script !~ '^V[0-9]{12}__[a-z]+_[a-z0-9_]+[.]sql$'
              """
                  .formatted(schema),
              Integer.class),
          schema);
      assertTrue(
          violations(jdbc, schema).isEmpty(),
          () -> schema + " has schema violations: " + violations(jdbc, schema));
    }
    jdbc.execute(provisioning);
    verifyIdentityScope(jdbc);
    verifyPatientScope(source);
    assertEquals(
        5,
        jdbc.queryForObject(
            """
            SELECT count(*) FROM information_schema.tables
            WHERE table_schema = 'patient_service' AND table_name IN
              ('patient_master', 'patient_relation', 'patient_flag', 'patient_document', 'patient_registration')
            """,
            Integer.class));
    // PAT-101 decision Q1: the full Aadhaar number is never stored, not even encrypted.
    assertEquals(
        3,
        jdbc.queryForObject(
            """
            SELECT count(*) FROM information_schema.columns
            WHERE table_schema = 'patient_service' AND data_type = 'bytea'
              AND ((table_name = 'patient_master' AND column_name IN
                    ('aadhaar_number', 'pan_number', 'passport_number'))
                   OR (table_name = 'patient_document' AND column_name = 'document_number'))
            """,
            Integer.class));
    for (String schema : SCHEMAS) {
      String app = schema + "_app";
      assertEquals(
          Boolean.FALSE,
          jdbc.queryForObject(
              "SELECT rolsuper OR rolbypassrls OR rolcreatedb OR rolcreaterole FROM pg_roles WHERE rolname = ?",
              Boolean.class,
              app),
          app);
      assertEquals(
          Boolean.FALSE,
          jdbc.queryForObject(
              "SELECT has_schema_privilege(?, ?, 'CREATE')", Boolean.class, app, schema),
          app);
      assertEquals(
          0,
          jdbc.queryForObject(
              """
              SELECT count(*) FROM pg_namespace
              WHERE nspname LIKE '%_service' AND nspname <> ?
                AND has_schema_privilege(?, nspname, 'USAGE')
              """,
              Integer.class, schema, app),
          app);
      assertEquals(
          Boolean.FALSE,
          jdbc.queryForObject(
              "SELECT has_table_privilege(?, ?, 'SELECT')",
              Boolean.class,
              app,
              schema + ".flyway_schema_history"),
          app);
    }

    for (String table : List.of("department_location", "credential_approval")) {
      assertEquals(
          Boolean.FALSE,
          jdbc.queryForObject(
              "SELECT has_table_privilege('practitioner_service_app', ?, 'INSERT,UPDATE,DELETE')",
              Boolean.class,
              "practitioner_service." + table));
    }

    assertEquals(
        Boolean.FALSE,
        jdbc.queryForObject(
            "SELECT has_table_privilege('encounter_service_app', 'encounter_service.patient_reference', 'INSERT,UPDATE,DELETE')",
            Boolean.class));
    assertEquals(
        Boolean.FALSE,
        jdbc.queryForObject(
            "SELECT has_table_privilege('order_service_app', 'order_service.encounter_reference', 'INSERT,UPDATE,DELETE')",
            Boolean.class));
    var references =
        List.of(
            new String[] {"encounter_service", "patient_reference", "encounter"},
            new String[] {"order_service", "encounter_reference", "service_order"},
            new String[] {"patient_service", "facility_label", "patient_master"});
    for (String[] reference : references) {
      String role = reference[0] + "_reference";
      assertEquals(
          List.of(true, true, true, true, false, false, false),
          List.of(
              privilege(jdbc, role, reference[0] + "." + reference[1], "SELECT"),
              privilege(jdbc, role, reference[0] + "." + reference[1], "INSERT"),
              privilege(jdbc, role, reference[0] + "." + reference[1], "UPDATE"),
              privilege(jdbc, role, reference[0] + ".processed_event", "INSERT"),
              privilege(jdbc, role, reference[0] + "." + reference[1], "DELETE,TRUNCATE"),
              privilege(jdbc, role, reference[0] + "." + reference[2], "SELECT,INSERT,UPDATE"),
              privilege(jdbc, role, reference[0] + ".outbox_event", "SELECT,INSERT,UPDATE")),
          role);
    }
    assertEquals(
        Boolean.TRUE,
        jdbc.queryForObject(
            "SELECT has_table_privilege('file_service_app', 'file_service.file_store', 'INSERT')",
            Boolean.class));
    assertEquals(
        Boolean.TRUE,
        jdbc.queryForObject(
            "SELECT has_function_privilege('document_service_app', 'document_service.verify_document(text)', 'EXECUTE')",
            Boolean.class));
    var documentApp = new PGSimpleDataSource();
    documentApp.setURL(DATABASE.getJdbcUrl());
    documentApp.setUser(DATABASE.getUsername());
    documentApp.setPassword(DATABASE.getPassword());
    documentApp.setOptions("-c role=document_service_app");
    new JdbcTemplate(documentApp)
        .execute(
            (org.springframework.jdbc.core.ConnectionCallback<Void>)
                connection -> {
                  connection.setAutoCommit(false);
                  try (var statement = connection.createStatement()) {
                    statement.execute(
                        "SET LOCAL app.document_verification_code = 'fixture-context'");
                    try (var result =
                        statement.executeQuery(
                            "SELECT count(*) FROM document_service.verify_document('missing_fixture_code')")) {
                      assertTrue(result.next());
                      assertEquals(0, result.getInt(1));
                    }
                    try (var result =
                        statement.executeQuery("SHOW app.document_verification_code")) {
                      assertTrue(result.next());
                      assertEquals("fixture-context", result.getString(1));
                    }
                  } finally {
                    connection.rollback();
                  }
                  return null;
                });
    assertEquals(
        2,
        jdbc.queryForObject(
            """
            SELECT count(*) FROM information_schema.columns
            WHERE table_schema = 'document_service' AND column_name = 'version'
              AND table_name IN ('document_template_master', 'generated_document')
              AND data_type = 'bigint' AND column_default = '0'
            """,
            Integer.class));
    assertEquals(
        2,
        jdbc.queryForObject(
            """
            SELECT count(*) FROM information_schema.triggers
            WHERE trigger_schema = 'document_service' AND trigger_name IN (
                'tg_document_template_master__guard_audit', 'tg_generated_document__guard_audit')
            """,
            Integer.class));
    assertEquals(
        Boolean.FALSE,
        jdbc.queryForObject(
            "SELECT has_table_privilege('audit_service_app', 'audit_service.audit_log', 'UPDATE')",
            Boolean.class));
    jdbc.update(
        "update configuration_service.global_indicator set is_shared = false where indicator_code = 'GI-0001'");
    assertEquals(
        1L,
        jdbc.queryForObject(
            "select version from configuration_service.global_indicator where indicator_code = 'GI-0001'",
            Long.class));
    assertThrows(
        DataAccessException.class,
        () -> jdbc.update("update configuration_service.global_indicator set created_at = now()"));
  }

  private static void verifyIdentityScope(JdbcTemplate admin) {
    var tenant = new UUID(0, 100);
    var subject = new UUID(0, 101);
    var user = new UUID(0, 102);
    var role = new UUID(0, 103);
    var permission = new UUID(0, 104);
    var facility = new UUID(0, 105);
    admin.update(
        """
        INSERT INTO auth_service.user_master (id, tenant_id, identity_subject, enabled, created_by, updated_by)
        VALUES (?, ?, ?, true, ?, ?)
        """,
        user,
        tenant,
        subject,
        subject,
        subject);
    admin.update(
        """
        INSERT INTO auth_service.role_master (id, tenant_id, code, created_by, updated_by)
        VALUES (?, ?, 'DEMO', ?, ?)
        """,
        role,
        tenant,
        subject,
        subject);
    admin.update(
        """
        INSERT INTO auth_service.permission_master (id, tenant_id, code, created_by, updated_by)
        VALUES (?, ?, 'TEN.ORG.VIEW', ?, ?)
        """,
        permission,
        tenant,
        subject,
        subject);
    admin.update(
        """
        INSERT INTO auth_service.role_permission_map
            (id, tenant_id, role_id, permission_id, created_by, updated_by)
        VALUES (?, ?, ?, ?, ?, ?)
        """,
        new UUID(0, 106),
        tenant,
        role,
        permission,
        subject,
        subject);
    admin.update(
        """
        INSERT INTO auth_service.user_role_map
            (id, tenant_id, facility_id, user_id, role_id, created_by, updated_by)
        VALUES (?, ?, ?, ?, ?, ?, ?)
        """,
        new UUID(0, 107),
        tenant,
        facility,
        user,
        role,
        subject,
        subject);
    var app = new PGSimpleDataSource();
    app.setURL(DATABASE.getJdbcUrl());
    app.setUser(DATABASE.getUsername());
    app.setPassword(DATABASE.getPassword());
    app.setOptions("-c role=auth_service_app");
    var accounts = new PermissionAccounts(app);
    assertEquals(List.of(facility), accounts.assigned(tenant, subject));
    assertTrue(accounts.assigned(tenant, user).isEmpty());
    assertTrue(accounts.assigned(new UUID(0, 108), subject).isEmpty());
    admin.update("UPDATE auth_service.user_role_map SET active=false WHERE tenant_id=?", tenant);
    assertTrue(accounts.assigned(tenant, subject).isEmpty());
    assertTrue(accounts.find(tenant, facility, subject).isEmpty());
    admin.update("UPDATE auth_service.user_role_map SET active=true WHERE tenant_id=?", tenant);
    assertEquals(
        Set.of("TEN.ORG.VIEW"),
        accounts.find(tenant, facility, subject).orElseThrow().grants().getFirst().permissions());
    assertTrue(accounts.find(new UUID(0, 108), facility, subject).isEmpty());
    assertTrue(accounts.find(tenant, new UUID(0, 109), subject).isEmpty());
    assertEquals(List.of(subject), accounts.activeSubjects(tenant, new UUID(0, 0), 50));
    assertTrue(accounts.activeSubjects(tenant, subject, 50).isEmpty());
    accounts.disable(new UUID(0, 108), subject, subject);
    assertTrue(accounts.find(tenant, facility, subject).isPresent());
    accounts.disable(tenant, subject, subject);
    accounts.disable(tenant, subject, subject);
    assertTrue(accounts.assigned(tenant, subject).isEmpty());
    assertEquals(
        1L,
        admin.queryForObject(
            """
            SELECT version FROM auth_service.user_master WHERE tenant_id = ? AND id = ?
            """,
            Long.class,
            tenant,
            user));
    assertTrue(accounts.find(tenant, facility, subject).isEmpty());
  }

  private static void verifyPatientScope(PGSimpleDataSource source) {
    new JdbcTemplate(source)
        .execute(
            (org.springframework.jdbc.core.ConnectionCallback<Void>)
                connection -> {
                  var tenant = java.util.UUID.randomUUID();
                  var facility = java.util.UUID.randomUUID();
                  var actor = java.util.UUID.randomUUID();
                  connection.setAutoCommit(false);
                  try (var settings =
                      connection.prepareStatement("SELECT set_config('app.tenant_id', ?, true)")) {
                    try (var statement = connection.createStatement()) {
                      statement.execute("SET LOCAL ROLE patient_service_app");
                    }
                    settings.setString(1, tenant.toString());
                    settings.execute();
                    try (var insert =
                        connection.prepareStatement(
                            """
                            INSERT INTO patient_service.patient_master
                              (id, tenant_id, facility_id, registered_facility_id, uhid, first_name, age_years,
                               gender, primary_mobile, registration_source, status, created_by, updated_by)
                            VALUES (?, ?, ?, ?, 'FIXTURE', 'Fixture', 30, 'OTHER', '0000000000',
                                    'COUNTER', 'ACTIVE', ?, ?)
                            """)) {
                      insert.setObject(1, java.util.UUID.randomUUID());
                      insert.setObject(2, tenant);
                      insert.setObject(3, facility);
                      insert.setObject(4, facility);
                      insert.setObject(5, actor);
                      insert.setObject(6, actor);
                      assertEquals(1, insert.executeUpdate());
                    }
                    assertEquals(1, visiblePatients(connection));
                    try (var statement = connection.createStatement();
                        var rows =
                            statement.executeQuery(
                                "SELECT disclosure_classification FROM patient_service.patient_master")) {
                      assertTrue(rows.next());
                      assertEquals("UNKNOWN", rows.getString(1));
                    }
                    var beforeClassification = connection.setSavepoint();
                    try (var statement = connection.createStatement()) {
                      var failure =
                          assertThrows(
                              java.sql.SQLException.class,
                              () ->
                                  statement.executeUpdate(
                                      """
                                      UPDATE patient_service.patient_master
                                      SET disclosure_classification = 'STANDARD'
                                      """));
                      assertEquals("42501", failure.getSQLState());
                    }
                    connection.rollback(beforeClassification);
                    try (var statement = connection.createStatement()) {
                      statement.execute("SET LOCAL ROLE patient_service_owner");
                      statement.executeUpdate(
                          "UPDATE patient_service.patient_master SET disclosure_classification = 'STANDARD'");
                      statement.execute("SET LOCAL ROLE patient_service_app");
                      var reader =
                          new RegistrationExportReader(
                              org.springframework.jdbc.core.simple.JdbcClient.create(
                                  new JdbcTemplate(
                                      new org.springframework.jdbc.datasource
                                          .SingleConnectionDataSource(connection, true))));
                      var scope = new RegistrationExport.Scope(tenant, facility, actor);
                      var secondKey = new byte[32];
                      secondKey[0] = 1;
                      var store =
                          new PatientStore(
                              org.springframework.jdbc.core.simple.JdbcClient.create(
                                  new JdbcTemplate(
                                      new org.springframework.jdbc.datasource
                                          .SingleConnectionDataSource(connection, true))),
                              new IdentifierProtector("test", new byte[32], secondKey));
                      var context =
                          new Directory.Context(
                              tenant, facility, actor, java.util.UUID.randomUUID());
                      var all =
                          new Directory.Filter(
                              "ALL", null, null, null, null, null, null, null, 10, null);
                      var duplicate = new Directory.Duplicate(null, "fixture", null);
                      var listed = store.search(context, all);
                      assertEquals(1, listed.size());
                      assertEquals(
                          30, store.candidates(context, duplicate).getFirst().scored().score());
                      store.audit(context, "EXPORT", List.of(listed.getFirst().id()));
                      assertTrue(
                          store
                              .search(
                                  new Directory.Context(
                                      tenant, java.util.UUID.randomUUID(), actor, context.key()),
                                  all)
                              .isEmpty());
                      var projected = reader.read(scope, null, 1);
                      assertEquals(
                          List.of(
                              new RegistrationExport.Demographic(
                                  "Fixture", null, null, null, "OTHER")),
                          projected.rows());
                      assertTrue(reader.read(scope, projected.next(), 1).rows().isEmpty());
                      assertTrue(
                          reader
                              .read(
                                  new RegistrationExport.Scope(
                                      java.util.UUID.randomUUID(), facility, actor),
                                  null,
                                  1)
                              .rows()
                              .isEmpty());
                      try (var page =
                          connection.prepareStatement(
                              "SELECT * FROM patient_service.fn_registration_export_page(?, NULL, NULL, ?)")) {
                        page.setObject(1, facility);
                        page.setInt(2, 1);
                        try (var rows = page.executeQuery()) {
                          assertTrue(rows.next());
                          assertEquals("Fixture", rows.getString("first_name"));
                          assertEquals(7, rows.getMetaData().getColumnCount());
                        }
                        page.setObject(1, java.util.UUID.randomUUID());
                        try (var rows = page.executeQuery()) {
                          assertFalse(rows.next());
                        }
                        page.setObject(1, facility);
                        page.setInt(2, 101);
                        try (var rows = page.executeQuery()) {
                          assertFalse(rows.next());
                        }
                        statement.executeUpdate(
                            "UPDATE patient_service.patient_master SET is_vip = true");
                        assertTrue(store.search(context, all).isEmpty());
                        assertTrue(store.candidates(context, duplicate).isEmpty());
                        page.setInt(2, 1);
                        try (var rows = page.executeQuery()) {
                          assertFalse(rows.next());
                        }
                        var imported =
                            new com.arkaa.patient.application.ImportRow(
                                "NEW",
                                "Synthetic",
                                "OTHER",
                                "6000000000",
                                java.time.LocalDate.of(2000, 1, 1),
                                null,
                                "ZZZZZ0042X",
                                null);
                        assertFalse(store.allocated(context, imported));
                        store.ingest(context, imported);
                        assertTrue(store.search(context, all).isEmpty());
                        statement.execute("SET LOCAL ROLE patient_service_owner");
                        statement.executeUpdate(
                            "UPDATE patient_service.patient_master SET disclosure_classification='STANDARD' WHERE uhid='NEW'");
                        statement.execute("SET LOCAL ROLE patient_service_app");
                        var byPan =
                            new Directory.Filter(
                                "PAN",
                                "zzzzz0042x",
                                "ACTIVE",
                                null,
                                null,
                                "OTHER",
                                false,
                                null,
                                10,
                                null);
                        var found = store.search(context, byPan);
                        assertEquals(1, found.size());
                        assertFalse(found.getFirst().csv().contains(imported.pan()));
                        assertTrue(
                            store
                                .search(
                                    context,
                                    new Directory.Filter(
                                        "ALL",
                                        null,
                                        null,
                                        null,
                                        null,
                                        null,
                                        null,
                                        List.of(listed.getFirst().id()),
                                        10,
                                        null))
                                .isEmpty());
                      }
                    }
                    settings.setString(1, java.util.UUID.randomUUID().toString());
                    settings.execute();
                    assertEquals(0, visiblePatients(connection));
                  } finally {
                    connection.rollback();
                  }
                  return null;
                });
  }

  private static int visiblePatients(java.sql.Connection connection) throws java.sql.SQLException {
    try (var statement = connection.createStatement();
        var rows = statement.executeQuery("SELECT count(*) FROM patient_service.patient_master")) {
      rows.next();
      return rows.getInt(1);
    }
  }

  private static List<String> violations(JdbcTemplate jdbc, String schema) {
    return jdbc.queryForList(
        """
        WITH tables AS (
          SELECT c.oid, c.relname, c.relrowsecurity, c.relforcerowsecurity
          FROM pg_catalog.pg_class c JOIN pg_catalog.pg_namespace n ON n.oid = c.relnamespace
          WHERE n.nspname = ? AND c.relkind IN ('r', 'p') AND NOT c.relispartition
            AND c.relname <> 'flyway_schema_history'
        ), business AS (
          SELECT * FROM tables WHERE relname NOT IN ('outbox_event', 'processed_event', 'event_publication')
        ), required AS (
          SELECT b.*, required.name
          FROM business b CROSS JOIN unnest(ARRAY[
            'id','tenant_id','facility_id','created_at','created_by',
            'updated_at','updated_by','version','deleted_at','deleted_by'
          ]) AS required(name)
          WHERE b.relname <> 'audit_log'
             OR required.name IN ('id','tenant_id','facility_id','created_at','created_by')
        )
        SELECT r.relname || ': missing column ' || r.name
        FROM required r
        WHERE NOT EXISTS (
          SELECT 1 FROM pg_catalog.pg_attribute a
          WHERE a.attrelid = r.oid AND a.attname = r.name AND NOT a.attisdropped
        )
        UNION ALL
        SELECT t.relname || ': missing forced row security or tenant policy'
        FROM tables t
        WHERE NOT t.relrowsecurity OR NOT t.relforcerowsecurity
          OR NOT EXISTS (
            SELECT 1 FROM pg_catalog.pg_policy p
            WHERE p.polrelid = t.oid AND p.polname = 'rls_' || t.relname || '__tenant_isolation'
          )
        UNION ALL
        SELECT t.relname || ': unexpected constraint name ' || c.conname
        FROM tables t JOIN pg_catalog.pg_constraint c ON c.conrelid = t.oid
        WHERE CASE c.contype
          WHEN 'p' THEN c.conname <> 'pk_' || t.relname
          WHEN 'u' THEN left(c.conname, length(t.relname) + 5) <> 'uk_' || t.relname || '__'
          WHEN 'f' THEN left(c.conname, length(t.relname) + 5) <> 'fk_' || t.relname || '__'
          WHEN 'c' THEN left(c.conname, length(t.relname) + 5) <> 'ck_' || t.relname || '__'
          ELSE false
        END
        UNION ALL
        SELECT t.relname || ': unexpected index name ' || i.relname
        FROM tables t
        JOIN pg_catalog.pg_index idx ON idx.indrelid = t.oid
        JOIN pg_catalog.pg_class i ON i.oid = idx.indexrelid
        WHERE NOT idx.indisprimary
          AND left(i.relname, length(t.relname) + 5) <> ALL (ARRAY[
            'uk_' || t.relname || '__', 'ix_' || t.relname || '__', 'gx_' || t.relname || '__'
          ])
        ORDER BY 1
        """,
        String.class,
        schema);
  }

  private static boolean privilege(JdbcTemplate jdbc, String role, String table, String rights) {
    return Boolean.TRUE.equals(
        jdbc.queryForObject(
            "SELECT has_table_privilege(?, ?, ?)", Boolean.class, role, table, rights));
  }
}
