package com.arkaa.patient.adapter.out.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.platform.persistence.ServiceMigrations;
import java.util.List;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * PAT-101 schema: decision Q1 (only the masked last four Aadhaar digits and the keyed lookup are
 * kept) and the printed documents table with tenant isolation and numbered reprints.
 */
@Testcontainers
class PatientMigrationTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static JdbcTemplate db;

  @BeforeAll
  static void migrate() {
    var source =
        new DriverManagerDataSource(
            DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
    new JdbcTemplate(source).execute("create role patient_service_app nologin");
    ServiceMigrations.migrate(source, "patient_service");
    db = new JdbcTemplate(source);
  }

  @Test
  void theFullAadhaarNumberCannotBeStored() {
    var columns =
        db.queryForList(
            """
            select column_name from information_schema.columns
            where table_schema = 'patient_service' and table_name = 'patient_master'
              and column_name like 'aadhaar%'
            """,
            String.class);
    assertFalse(columns.contains("aadhaar_number"), columns.toString());
    assertTrue(
        columns.containsAll(
            List.of("aadhaar_blind_index", "aadhaar_key_version", "aadhaar_masked")));
  }

  @Test
  void anAadhaarDocumentNeverKeepsItsNumber() {
    var rule =
        db.queryForObject(
            """
            select pg_get_constraintdef(c.oid) from pg_constraint c
            join pg_namespace n on n.oid = c.connamespace
            where n.nspname = 'patient_service'
              and c.conname = 'ck_patient_document__no_aadhaar_number'
            """,
            String.class);
    assertTrue(rule.contains("'AADHAAR'"), rule);
    assertTrue(rule.contains("document_number IS NULL"), rule);
    assertEquals(
        Boolean.TRUE,
        db.queryForObject(
            """
            select c.relforcerowsecurity from pg_class c
            join pg_namespace n on n.oid = c.relnamespace
            where n.nspname = 'patient_service' and c.relname = 'patient_document'
            """,
            Boolean.class));
  }

  @Test
  void theMaskedDigitsAndLookupAreKeptTogether() {
    var rule =
        db.queryForObject(
            """
            select pg_get_constraintdef(c.oid) from pg_constraint c
            join pg_class t on t.oid = c.conrelid
            join pg_namespace n on n.oid = t.relnamespace
            where n.nspname = 'patient_service'
              and c.conname = 'ck_patient_master__aadhaar_protection'
            """,
            String.class);
    assertFalse(rule.contains("aadhaar_number"), rule);
    assertTrue(rule.contains("octet_length(aadhaar_blind_index) = 32"), rule);
    assertEquals(
        1,
        db.queryForObject(
            """
            select count(*) from pg_constraint c
            join pg_namespace n on n.oid = c.connamespace
            where n.nspname = 'patient_service'
              and c.conname = 'ck_patient_master__aadhaar_protection'
            """,
            Integer.class));
  }

  @Test
  void printedDocumentsAreIsolatedPerTenant() {
    var security =
        db.queryForMap(
            """
            select c.relrowsecurity as enabled, c.relforcerowsecurity as forced from pg_class c
            join pg_namespace n on n.oid = c.relnamespace
            where n.nspname = 'patient_service' and c.relname = 'patient_printed_document'
            """);
    assertEquals(true, security.get("enabled"));
    assertEquals(true, security.get("forced"));
    assertEquals(
        1,
        db.queryForObject(
            """
            select count(*) from pg_policies where schemaname = 'patient_service'
              and policyname = 'rls_patient_printed_document__tenant_isolation'
            """,
            Integer.class));
  }

  @Test
  void aReprintNeedsAReasonAndIsNumberedOncePerDocumentType() {
    var rules =
        db.queryForList(
            """
            select c.conname from pg_constraint c join pg_class t on t.oid = c.conrelid
            where t.relname = 'patient_printed_document'
            """,
            String.class);
    assertTrue(rules.contains("ck_patient_printed_document__reprint_reason"), rules.toString());
    assertTrue(rules.contains("fk_patient_printed_document__patient"), rules.toString());
    var reprint =
        db.queryForObject(
            """
            select pg_get_constraintdef(c.oid) from pg_constraint c
            where c.conname = 'ck_patient_printed_document__reprint_reason'
            """,
            String.class);
    assertTrue(reprint.contains("reason_text IS NOT NULL"), reprint);
    var indexes =
        db.queryForList(
            "select indexname from pg_indexes where tablename = 'patient_printed_document'",
            String.class);
    assertTrue(indexes.contains("uk_patient_printed_document__reprint"), indexes.toString());
  }
}
