package com.arkaa.audithost;

import com.arkaa.audit.AuditApi;
import com.arkaa.audit.adapter.persistence.AuditIntegrityJob;
import com.arkaa.audit.adapter.persistence.AuditStoreConfiguration;
import com.arkaa.auth.adapter.out.identity.DirectoryAccounts;
import com.arkaa.auth.adapter.out.identity.DirectoryHttpReader;
import com.arkaa.auth.application.UserDirectory;
import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.persistence.PersistenceConfiguration;
import com.arkaa.platform.security.DirectoryNames;
import com.arkaa.platform.security.ResourceServerConfiguration;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
@EnableAutoConfiguration
@Import({
  AuditApi.class,
  AuditStoreConfiguration.class,
  ResourceServerConfiguration.class,
  PersistenceConfiguration.class
})
@EnableConfigurationProperties(AuditHost.Settings.class)
public class AuditHost {
  @ConfigurationProperties("arkaa.audit.identity")
  public record Settings(Map<UUID, DirectoryHttpReader.Realm> realms, UUID actor)
      implements AuditIntegrityJob.Scope {
    public Settings {
      realms = realms == null ? Map.of() : Map.copyOf(realms);
      if (!realms.isEmpty() && actor == null)
        throw new IllegalArgumentException("Missing audit actor");
    }

    public UUID actorId() {
      return actor;
    }

    public Iterable<TenantContext> tenants() {
      return realms.keySet().stream().map(TenantContext::new).toList();
    }

    public void chainBroken(TenantContext tenant, List<UUID> rows) {
      System.getLogger(AuditHost.class.getName())
          .log(
              System.Logger.Level.ERROR,
              "Audit integrity failure for tenant {0}, affected events {1}",
              tenant.tenantId(),
              rows.size());
    }
  }

  @Bean
  DirectoryNames directoryNames(Settings settings) {
    var transport = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    var factory = new JdkClientHttpRequestFactory(transport);
    factory.setReadTimeout(Duration.ofSeconds(5));
    var accounts =
        new DirectoryAccounts(RestClient.builder().requestFactory(factory), settings.realms());
    return (tenant, user) ->
        settings.realms().containsKey(tenant)
            ? accounts.find(tenant, user).map(UserDirectory.Account::name).orElse("Former user")
            : "Former user";
  }
}
