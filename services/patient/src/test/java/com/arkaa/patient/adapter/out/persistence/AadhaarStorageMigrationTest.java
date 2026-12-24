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

/** PAT-101 decision Q1: only the masked last four Aadhaar digits and the keyed lookup are kept. */
@Testcontainers
class AadhaarStorageMigrationTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static JdbcTemplate db;

  @BeforeAll
  static void migrate() {
    var source =
        new DriverManagerDataSource(
            DATABASE.getJdbcUrl(), DATABASE.getUsername(), DATABASE.getPassword());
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
}
