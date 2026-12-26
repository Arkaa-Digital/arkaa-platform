package com.arkaa.organisation;

import com.arkaa.organisation.adapter.out.persistence.OrganisationStore;
import com.arkaa.organisation.adapter.out.persistence.OrganisationTenants;
import com.arkaa.organisation.application.Organisation;
import com.arkaa.organisation.application.OrganisationAdministration.ExportGate;
import com.arkaa.platform.events.EventMaintenance;
import com.arkaa.platform.events.EventingConfiguration;
import com.arkaa.platform.export.ExportIdCheck;
import com.arkaa.platform.persistence.PersistenceConfiguration;
import com.arkaa.platform.security.ResourceServerConfiguration;
import com.arkaa.platform.security.ServiceCredentials;
import java.net.URI;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcOperations;

@SpringBootApplication
@Import({
  PersistenceConfiguration.class,
  ResourceServerConfiguration.class,
  EventingConfiguration.class
})
public class OrganisationApplication {
  public static void main(String[] args) {
    SpringApplication.run(OrganisationApplication.class, args);
  }

  @Bean
  Clock organisationClock() {
    return Clock.systemUTC();
  }

  @Bean
  Organisation organisation(JdbcOperations jdbc) {
    return new OrganisationStore(jdbc);
  }

  @Bean
  EventMaintenance.TenantSource organisationTenants(JdbcOperations jdbc) {
    return new OrganisationTenants(jdbc);
  }

  /**
   * CORE-049: facility pages that carry an export id are served only after the audit service
   * confirms it, asked with the organisation service's own service credential. Without a configured
   * audit address or service client every export id is refused (fail closed).
   */
  @Bean
  ExportGate organisationExports(
      Environment environment,
      SslBundles sslBundles,
      @Value("${arkaa.organisation.audit-service.url:}") String audit,
      @Value("${arkaa.organisation.audit-service.ssl-bundle:}") String sslBundle,
      @Value("${arkaa.organisation.service-credentials.token-endpoint:}") String tokenEndpoint,
      @Value("${arkaa.organisation.service-credentials.client-id:}") String clientId) {
    if (audit.isBlank() || tokenEndpoint.isBlank() || clientId.isBlank()) {
      return (tenant, facility, exportId, userId, entityType) -> false;
    }
    var tokens =
        new ServiceCredentials(
            URI.create(tokenEndpoint),
            clientId,
            () -> environment.getProperty("arkaa.organisation.service-credentials.secret"));
    var trust = sslBundle.isBlank() ? null : sslBundles.getBundle(sslBundle).createSslContext();
    var check = new ExportIdCheck(URI.create(audit), tokens::token, trust);
    return check::permits;
  }
}
