package com.arkaa.platform.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.kernel.domain.TenantContext;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.Map;
import java.util.UUID;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.orm.jpa.LocalContainerEntityManagerFactoryBean;
import org.springframework.orm.jpa.SharedEntityManagerCreator;
import org.springframework.orm.jpa.vendor.HibernateJpaVendorAdapter;
import org.springframework.transaction.support.TransactionTemplate;

class TenantPersistenceTest extends PostgresTestBase {
  private static final UUID TENANT_A = UUID.randomUUID();
  private static final UUID TENANT_B = UUID.randomUUID();
  private static final UUID ACTOR_A = UUID.randomUUID();
  private static final UUID ACTOR_B = UUID.randomUUID();

  @Test
  void migrate_legacySchemaName_rejectsBeforeConnecting() {
    assertThrows(
        IllegalArgumentException.class, () -> ServiceMigrations.migrate(null, "testservice"));
  }

  @Test
  void scopesRawJdbcOnTheJpaTransactionAndAuditsJpaUpdates() throws Exception {
    try (var owner = source(POSTGRES.getUsername(), POSTGRES.getPassword());
        var app = source("app_runtime", "synthetic-test-password")) {
      ServiceMigrations.migrate(owner, "test_service");
      var ddl = new JdbcTemplate(owner);
      assertEquals(
          "rls_audited_sample__tenant_isolation",
          ddl.queryForObject(
              """
              SELECT policyname FROM pg_catalog.pg_policies
              WHERE schemaname = 'test_service' AND tablename = 'audited_sample'
              """,
              String.class));
      ddl.execute("CREATE ROLE app_runtime LOGIN PASSWORD 'synthetic-test-password'");
      ddl.execute("GRANT USAGE ON SCHEMA test_service TO app_runtime");
      ddl.execute("GRANT SELECT, INSERT, UPDATE ON test_service.audited_sample TO app_runtime");

      var factory = entityManagerFactory(app);
      try {
        var manager = new PersistenceConfiguration().transactionManager(factory.getObject());
        manager.afterPropertiesSet();
        var transactions = new TransactionTemplate(manager);
        var em = SharedEntityManagerCreator.createSharedEntityManager(factory.getObject());
        var sql = new JdbcTemplate(app);
        var id = UUID.randomUUID();
        PersistenceContext.run(
            new TenantContext(TENANT_B),
            ACTOR_B,
            () -> transactions.executeWithoutResult(status -> em.persist(new Sample(id))));
        PersistenceContext.run(
            new TenantContext(TENANT_A),
            ACTOR_A,
            () ->
                transactions.executeWithoutResult(status -> {
                  assertEquals(0, count(sql));
                  assertEquals(
                      0, sql.update("UPDATE test_service.audited_sample SET name = 'hidden'"));
                }));
        assertEquals(0, count(sql), "completed transactions must clear the connection's tenant");

        PersistenceContext.run(
            new TenantContext(TENANT_B),
            ACTOR_A,
            () ->
                transactions.executeWithoutResult(status -> {
                  assertEquals(1, count(sql));
                  var row = em.find(Sample.class, id);
                  assertEquals(ACTOR_B, row.createdBy());
                  assertNotNull(row.createdAt());
                  row.name = "updated";
                  em.flush();
                  assertEquals(ACTOR_A, row.updatedBy());
                  assertTrue(row.updatedAt().compareTo(row.createdAt()) >= 0);
                  assertEquals(1L, row.version());
                }));
      } finally {
        factory.destroy();
      }
    }
  }

  private static int count(JdbcTemplate sql) {
    return sql.queryForObject("SELECT count(*) FROM test_service.audited_sample", Integer.class);
  }

  private static SingleConnectionDataSource source(String username, String password) {
    return new SingleConnectionDataSource(POSTGRES.getJdbcUrl(), username, password, true);
  }

  private static LocalContainerEntityManagerFactoryBean entityManagerFactory(DataSource source) {
    var factory = new LocalContainerEntityManagerFactoryBean();
    factory.setDataSource(source);
    factory.setPackagesToScan(Sample.class.getPackageName());
    factory.setJpaVendorAdapter(new HibernateJpaVendorAdapter());
    factory.setJpaPropertyMap(Map.of("hibernate.cache.use_second_level_cache", false));
    factory.afterPropertiesSet();
    return factory;
  }

  @Entity
  @Table(schema = "test_service", name = "audited_sample")
  static class Sample extends AuditedEntity {
    @Id private UUID id;
    private String name;

    protected Sample() {}

    Sample(UUID id) {
      this.id = id;
      this.name = "original";
    }
  }
}
