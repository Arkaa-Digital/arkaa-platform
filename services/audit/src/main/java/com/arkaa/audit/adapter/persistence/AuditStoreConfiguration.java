package com.arkaa.audit.adapter.persistence;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
public class AuditStoreConfiguration {
  @Bean
  AuditLog auditLog(JdbcOperations jdbc) {
    return new AuditLog(jdbc);
  }

  @Bean
  AuditIntegrityJob auditIntegrityJob(AuditLog log, AuditIntegrityJob.Scope scope) {
    return new AuditIntegrityJob(log, scope);
  }
}
