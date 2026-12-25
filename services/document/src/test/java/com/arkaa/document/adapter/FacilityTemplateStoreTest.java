package com.arkaa.document.adapter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.document.application.DefaultTemplates;
import com.arkaa.document.application.DocumentService.Template;
import com.arkaa.document.application.FacilityTemplateEvents;
import com.arkaa.document.application.FacilityTemplateEvents.Seed;
import com.arkaa.platform.persistence.ServiceMigrations;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

@Testcontainers
class FacilityTemplateStoreTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  @Test
  void writesTheDefaultsOncePerFacilityAndNeverChangesExistingTemplates() {
    var source = new PGSimpleDataSource();
    source.setURL(DATABASE.getJdbcUrl());
    source.setUser(DATABASE.getUsername());
    source.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(source, "document_service");
    var admin = new JdbcTemplate(source);
    admin.execute("create role template_consumer login password 'synthetic'");
    admin.execute("grant usage on schema document_service to template_consumer");
    admin.execute(
        "grant select, insert on document_service.document_template_master to template_consumer");
    admin.execute("grant select, insert on document_service.processed_event to template_consumer");

    var consumer = new PGSimpleDataSource();
    consumer.setURL(DATABASE.getJdbcUrl());
    consumer.setUser("template_consumer");
    consumer.setPassword("synthetic");
    var store = new FacilityTemplateStore(consumer);

    var tenant = UUID.randomUUID();
    var facility = UUID.randomUUID();
    var seed = seed(tenant, facility, true);
    assertTrue(store.seed(seed));
    assertFalse(store.seed(seed));
    assertTrue(store.seed(seed(tenant, facility, true)));
    assertEquals(
        List.of("PATIENT_CARD:CR80:PUBLISHED:1", "PATIENT_REG_SLIP:A5:PUBLISHED:1"),
        admin.queryForList(
            """
            select template_code || ':' || paper_size || ':' || status || ':' || version_no
            from document_service.document_template_master
            where tenant_id = ? and facility_id = ? and is_default
              and created_by = ? order by template_code
            """,
            String.class,
            tenant,
            facility,
            FacilityTemplateEvents.SYSTEM_ACTOR));

    var closed = UUID.randomUUID();
    assertTrue(store.seed(seed(tenant, closed, false)));
    assertEquals(
        0,
        admin.queryForObject(
            "select count(*) from document_service.document_template_master where facility_id = ?",
            Integer.class,
            closed));
    store.close();
  }

  private static Seed seed(UUID tenant, UUID facility, boolean active) {
    var templates =
        active
            ? DefaultTemplates.all().stream().map(d -> d.forFacility(facility)).toList()
            : List.<Template>of();
    return new Seed(UUID.randomUUID(), tenant, facility, templates);
  }
}
