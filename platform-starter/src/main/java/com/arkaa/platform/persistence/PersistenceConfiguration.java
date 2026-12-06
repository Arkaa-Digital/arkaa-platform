package com.arkaa.platform.persistence;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.sql.SQLException;
import org.hibernate.Session;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.orm.jpa.vendor.HibernateJpaDialect;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.EnableTransactionManagement;

@Configuration(proxyBeanMethods = false)
@EnableTransactionManagement
public class PersistenceConfiguration {
  @Bean
  public JpaTransactionManager transactionManager(EntityManagerFactory factory) {
    return new JpaTransactionManager(factory) {
      @Override
      public void afterPropertiesSet() {
        super.afterPropertiesSet();
        // The factory's default dialect is applied during initialization.
        setJpaDialect(new TenantJpaDialect());
      }
    };
  }

  private static final class TenantJpaDialect extends HibernateJpaDialect {
    @Override
    public Object beginTransaction(EntityManager entityManager, TransactionDefinition definition)
        throws SQLException {
      var context = PersistenceContext.require();
      var transaction = super.beginTransaction(entityManager, definition);
      entityManager
          .unwrap(Session.class)
          .doWork(connection -> {
            try (var statement =
                connection.prepareStatement(
                    "select pg_catalog.set_config('app.tenant_id', ?, true), pg_catalog.set_config('app.actor_id', ?, true)")) {
              statement.setString(1, context.tenant().tenantId().toString());
              statement.setString(2, context.actorId().toString());
              statement.execute();
            }
          });
      return transaction;
    }
  }
}
