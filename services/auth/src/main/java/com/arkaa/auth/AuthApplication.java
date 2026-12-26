package com.arkaa.auth;

import com.arkaa.auth.adapter.out.catalog.ModulePermissions;
import com.arkaa.auth.adapter.out.discovery.PublicDiscovery;
import com.arkaa.auth.adapter.out.identity.DirectoryAccounts;
import com.arkaa.auth.adapter.out.identity.DirectoryHttpReader;
import com.arkaa.auth.adapter.out.identity.IdentityDirectory;
import com.arkaa.auth.adapter.out.identity.ReconciliationJob;
import com.arkaa.auth.adapter.out.persistence.EncryptedProviderSecrets;
import com.arkaa.auth.adapter.out.persistence.IdentityConfigurationStore;
import com.arkaa.auth.adapter.out.persistence.PermissionAccounts;
import com.arkaa.auth.application.EffectivePermissions;
import com.arkaa.auth.application.FacilityAssignments;
import com.arkaa.auth.application.IdentityProviders;
import com.arkaa.auth.application.IdentitySettings;
import com.arkaa.auth.application.TenantAdministration;
import com.arkaa.auth.application.UserDirectory;
import com.arkaa.auth.domain.ClientSecret;
import com.arkaa.platform.export.ExportIdCheck;
import com.arkaa.platform.security.ServiceCredentials;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.core.env.Environment;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.client.RestClient;

@SpringBootApplication
@EnableConfigurationProperties(AuthApplication.DirectorySettings.class)
@EnableScheduling
public class AuthApplication {
  @Bean
  java.time.Clock authClock() {
    return java.time.Clock.systemUTC();
  }

  public static void main(String[] args) {
    SpringApplication.run(AuthApplication.class, args);
  }

  @Bean
  PermissionAccounts permissionAccounts(DataSource source) {
    return new PermissionAccounts(source);
  }

  @Bean
  EffectivePermissions permissions(PermissionAccounts accounts, IdentityDirectory identity) {
    return new EffectivePermissions(accounts, identity);
  }

  @Bean
  IdentityConfigurationStore identityConfigurationStore(DataSource source) {
    return new IdentityConfigurationStore(source);
  }

  @Bean
  IdentitySettings identitySettings(IdentityConfigurationStore store) {
    return new IdentitySettings(store);
  }

  /**
   * Provider secrets are kept only when a 256-bit key is configured; without one, adding a provider
   * is refused before anything is stored.
   */
  @Bean
  IdentityProviders.SecretVault providerSecrets(
      DataSource source,
      @Value("${arkaa.auth.identity.provider-secret-key:}") String key,
      @Value("${arkaa.auth.identity.provider-secret-key-reference:}") String reference) {
    if (key.isBlank()) {
      return new IdentityProviders.SecretVault() {
        @Override
        public void keep(UUID tenant, UUID actor, UUID provider, ClientSecret secret) {
          throw new IdentityProviders.SecretsUnavailable();
        }

        @Override
        public void discard(UUID tenant, UUID provider) {}

        @Override
        public boolean ready() {
          return false;
        }
      };
    }
    return new EncryptedProviderSecrets(
        source, java.util.Base64.getDecoder().decode(key), reference);
  }

  @Bean
  IdentityProviders identityProviders(
      IdentityConfigurationStore store, IdentityProviders.SecretVault secrets) {
    return new IdentityProviders(store, secrets, new PublicDiscovery(), store);
  }

  @Bean
  TenantAdministration tenantAdministration(
      FacilityAssignments assignments, EffectivePermissions permissions) {
    return new TenantAdministration(assignments, permissions);
  }

  @Bean
  ReconciliationJob reconciliationJob(
      IdentityDirectory identity, PermissionAccounts accounts, DirectorySettings settings) {
    return new ReconciliationJob(identity, accounts, settings.realms().keySet(), settings.actor());
  }

  /**
   * CORE-049: user pages that carry an export id are served only after the audit service confirms
   * it, asked with the auth service's own service credential. Without a configured audit address
   * or service client every export id is refused (fail closed).
   */
  @Bean
  UserDirectory.ExportGate userExports(
      Environment environment,
      SslBundles sslBundles,
      @Value("${arkaa.auth.audit-service.url:}") String audit,
      @Value("${arkaa.auth.audit-service.ssl-bundle:}") String sslBundle,
      @Value("${arkaa.auth.service-credentials.token-endpoint:}") String tokenEndpoint,
      @Value("${arkaa.auth.service-credentials.client-id:}") String clientId) {
    if (audit.isBlank() || tokenEndpoint.isBlank() || clientId.isBlank()) {
      return (tenant, facility, exportId, user, entityType) -> false;
    }
    var tokens =
        new ServiceCredentials(
            URI.create(tokenEndpoint),
            clientId,
            () -> environment.getProperty("arkaa.auth.service-credentials.secret"));
    var trust = sslBundle.isBlank() ? null : sslBundles.getBundle(sslBundle).createSslContext();
    var check = new ExportIdCheck(URI.create(audit), tokens::token, trust);
    return check::permits;
  }

  @Bean
  UserDirectory userDirectory(
      DirectorySettings settings,
      IdentityConfigurationStore store,
      UserDirectory.ExportGate userExports) {
    var transport = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    var factory = new JdkClientHttpRequestFactory(transport);
    factory.setReadTimeout(Duration.ofSeconds(5));
    return new UserDirectory(
        new DirectoryAccounts(RestClient.builder().requestFactory(factory), settings.realms()),
        store,
        userExports,
        store);
  }

  @Bean
  IdentityDirectory identityDirectory(DirectorySettings settings) {
    var transport = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    var factory = new JdkClientHttpRequestFactory(transport);
    factory.setReadTimeout(Duration.ofSeconds(5));
    var upstream =
        new DirectoryHttpReader(RestClient.builder().requestFactory(factory), settings.realms());
    Map<UUID, URI> endpoints =
        settings.realms().entrySet().stream()
            .collect(
                Collectors.toUnmodifiableMap(
                    Map.Entry::getKey, entry -> entry.getValue().accounts()));
    return new IdentityDirectory(endpoints, upstream);
  }

  @Bean
  ApplicationRunner registerPermissions(DirectorySettings settings, PermissionAccounts accounts) {
    return args -> {
      for (var item : settings.moduleManifests().entrySet()) {
        var permissions = new HashSet<String>();
        permissions.addAll(
            java.util.Set.of(
                "AUD.LOG.VIEW",
                "AUD.LOG.EXPORT",
                "TEN.ORG.EXPORT",
                "IAM.USER.EXPORT",
                "CFG.SETTINGS.EXPORT",
                "CFG.NUM.EXPORT",
                "MDM.MASTER.EXPORT",
                "HUB.S03.EXPORT",
                "PAT.PATIENT.EXPORT"));
        for (Path path : item.getValue()) {
          permissions.addAll(ModulePermissions.read(Files.readString(path)));
        }
        accounts.registerPermissions(item.getKey(), settings.actor(), permissions);
      }
    };
  }

  @ConfigurationProperties("arkaa.auth.identity")
  public record DirectorySettings(
      Map<UUID, DirectoryHttpReader.Realm> realms,
      UUID actor,
      Map<UUID, List<Path>> moduleManifests) {
    public DirectorySettings {
      realms = realms == null ? Map.of() : Map.copyOf(realms);
      moduleManifests =
          moduleManifests == null
              ? Map.of()
              : moduleManifests.entrySet().stream()
                  .collect(
                      Collectors.toUnmodifiableMap(
                          Map.Entry::getKey, entry -> List.copyOf(entry.getValue())));
      if (!realms.keySet().containsAll(moduleManifests.keySet())) {
        throw new IllegalArgumentException("Permission manifests require a configured tenant");
      }
      if (!realms.isEmpty() && actor == null) {
        throw new IllegalArgumentException(
            "An audit actor is required for identity reconciliation");
      }
    }

    @Override
    public Map<UUID, List<Path>> moduleManifests() {
      return Map.copyOf(moduleManifests);
    }
  }
}
