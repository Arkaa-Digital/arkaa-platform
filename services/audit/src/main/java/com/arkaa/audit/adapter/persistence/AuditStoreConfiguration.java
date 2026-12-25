package com.arkaa.audit.adapter.persistence;

import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class AuditStoreConfiguration {
  @Bean
  AuditRelay auditRelay(JdbcOperations jdbc, AuditLog log) {
    return new AuditRelay(jdbc, log);
  }

  @Bean
  @ConditionalOnProperty("arkaa.audit.producers")
  AuditDelivery auditDelivery(
      AuditRelay relay,
      AuditIntegrityJob.Scope scope,
      @org.springframework.beans.factory.annotation.Value("${arkaa.audit.producers}")
          java.util.List<String> producers) {
    return new AuditDelivery(relay, scope, producers);
  }

  @Bean
  AuditLog auditLog(JdbcOperations jdbc) {
    return new AuditLog(jdbc);
  }

  @Bean
  AuditIntegrityJob auditIntegrityJob(AuditLog log, AuditIntegrityJob.Scope scope) {
    return new AuditIntegrityJob(log, scope);
  }

  @Bean
  @ConditionalOnProperty(
      prefix = "arkaa.audit.partition-provisioner",
      name = "enabled",
      havingValue = "true")
  AuditPartitionProvisioner auditPartitionProvisioner(
      @Qualifier("auditPartitionMigrationDataSource") DataSource migrations) {
    return new AuditPartitionProvisioner(new JdbcTemplate(migrations));
  }
}
