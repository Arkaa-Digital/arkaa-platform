package com.arkaa.compact.runtime;

import com.arkaa.auth.AuthApplication;
import com.arkaa.configuration.ConfigurationApplication;
import com.arkaa.document.DocumentApplication;
import com.arkaa.organisation.OrganisationApplication;
import com.arkaa.patient.PatientApplication;
import com.arkaa.workflow.WorkflowApplication;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.env.EnumerablePropertySource;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty("arkaa.compact.manifest")
public final class CompactRuntime implements AutoCloseable {
  private final EnumMap<CompactManifest.Service, ServletWebServerApplicationContext> running =
      new EnumMap<>(CompactManifest.Service.class);
  private final InternalTls tls;
  private final HttpClient client;

  CompactRuntime(ConfigurableEnvironment environment) throws IOException {
    var manifest =
        CompactManifest.read(Path.of(environment.getRequiredProperty("arkaa.compact.manifest")));
    tls = InternalTls.from(environment);
    if (tls == null && manifest.services().contains(CompactManifest.Service.DOCUMENT)) {
      // Calls between services are HTTPS-only (CORE-046): no document service on plain HTTP.
      throw new IllegalStateException(
          "The document service needs arkaa.compact.internal-tls.key-store in the compact runtime");
    }
    var transport = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2));
    if (tls != null) {
      transport.sslContext(tls.context());
    }
    client = transport.build();
    try {
      for (var service : manifest.services()) {
        running.put(service, start(service, environment));
      }
    } catch (RuntimeException failure) {
      close();
      throw failure;
    }
  }

  /** The client for the internal routes; it trusts only the internal TLS certificate. */
  HttpClient client() {
    return client;
  }

  /** The base address of a running service, HTTPS when internal TLS is configured. */
  String address(int port) {
    return (tls == null ? "http" : "https") + "://127.0.0.1:" + port;
  }

  int port(String module) {
    var service =
        switch (module) {
          case "auth" -> CompactManifest.Service.AUTH;
          case "audit" -> CompactManifest.Service.AUDIT;
          case "organisation" -> CompactManifest.Service.ORGANISATION;
          case "configuration" -> CompactManifest.Service.CONFIGURATION;
          case "workflow" -> CompactManifest.Service.WORKFLOW;
          case "patient" -> CompactManifest.Service.PATIENT;
          case "document" -> CompactManifest.Service.DOCUMENT;
          default -> throw new IllegalArgumentException("Unknown compact service route");
        };
    var application = running.get(service);
    var server = application == null ? null : application.getWebServer();
    return server == null ? -1 : server.getPort();
  }

  private ServletWebServerApplicationContext start(
      CompactManifest.Service service, ConfigurableEnvironment environment) {
    Class<?> application =
        switch (service) {
          case AUTH -> AuthApplication.class;
          case AUDIT -> com.arkaa.audithost.AuditHost.class;
          case ORGANISATION -> OrganisationApplication.class;
          case CONFIGURATION -> ConfigurationApplication.class;
          case WORKFLOW -> WorkflowApplication.class;
          case PATIENT -> PatientApplication.class;
          case DOCUMENT -> DocumentApplication.class;
        };
    String prefix = "arkaa.compact.services." + service.name().toLowerCase(Locale.ROOT) + ".";
    var options =
        new ArrayList<>(
            List.of(
                "--spring.config.name=compact-service",
                "--server.address=127.0.0.1",
                "--server.port=0",
                "--spring.main.register-shutdown-hook=false",
                "--spring.datasource.url=" + environment.getRequiredProperty(prefix + "url"),
                "--spring.datasource.username="
                    + environment.getRequiredProperty(prefix + "username"),
                "--spring.datasource.password="
                    + environment.getRequiredProperty(prefix + "password"),
                "--spring.jpa.open-in-view=false",
                "--spring.modulith.events.jdbc.schema-initialization.enabled=false",
                "--spring.security.oauth2.resourceserver.jwt.issuer-uri="
                    + environment.getRequiredProperty(
                        "spring.security.oauth2.resourceserver.jwt.issuer-uri"),
                "--arkaa.security.audience="
                    + environment.getProperty("arkaa.security.audience", "arkaa-platform")));
    if (tls != null) {
      options.add("--server.ssl.bundle=compact-internal");
      options.add(
          "--spring.ssl.bundle.jks.compact-internal.keystore.location=file:" + tls.keyStore());
      options.add("--spring.ssl.bundle.jks.compact-internal.keystore.password=" + tls.password());
      options.add("--spring.ssl.bundle.jks.compact-internal.keystore.type=" + tls.type());
      // A trust-only bundle for outbound calls; the server bundle keeps no trust store, so the
      // internal routes never ask callers for a certificate.
      String trust = "--spring.ssl.bundle.jks.compact-internal-trust.truststore.";
      options.add(trust + "location=file:" + tls.keyStore());
      options.add(trust + "password=" + tls.password());
      options.add(trust + "type=" + tls.type());
    }
    options.addAll(serviceClients(service));
    var audit = running.get(CompactManifest.Service.AUDIT);
    var auditServer = audit == null ? null : audit.getWebServer();
    String internalAudit =
        tls == null || auditServer == null ? null : address(auditServer.getPort());
    if (service == CompactManifest.Service.AUTH) {
      options.addAll(
          exportCheck(
              "auth",
              environment.getProperty("arkaa.auth.audit-service.url", ""),
              internalAudit));
    }
    if (service == CompactManifest.Service.ORGANISATION) {
      options.add("--arkaa.events.schema=organisation_service");
      options.add("--arkaa.events.topic=organisation.events");
      options.addAll(
          exportCheck(
              "organisation",
              environment.getProperty("arkaa.organisation.audit-service.url", ""),
              internalAudit));
    }
    if (service == CompactManifest.Service.PATIENT) {
      options.add("--arkaa.events.schema=patient_service");
      options.add("--arkaa.events.topic=patient.events");
      var document = running.get(CompactManifest.Service.DOCUMENT);
      var documentServer = document == null ? null : document.getWebServer();
      String configured = environment.getProperty("arkaa.patient.document-service.url", "");
      if (documentServer != null && configured.isBlank()) {
        options.add("--arkaa.patient.document-service.url=" + address(documentServer.getPort()));
        options.add("--arkaa.patient.document-service.ssl-bundle=compact-internal-trust");
      }
      options.addAll(
          exportCheck(
              "patient",
              environment.getProperty("arkaa.patient.audit-service.url", ""),
              internalAudit));
    }
    var builder = new SpringApplicationBuilder(application).registerShutdownHook(false);
    if (service == CompactManifest.Service.AUDIT) {
      builder.environment(serviceEnvironment(environment, "arkaa.audit."));
    }
    if (service == CompactManifest.Service.AUTH) {
      builder.environment(serviceEnvironment(environment, "arkaa.auth."));
    }
    if (service == CompactManifest.Service.ORGANISATION) {
      // The organisation service credential reaches only the organisation service (CORE-049).
      builder.environment(serviceEnvironment(environment, "arkaa.organisation."));
    }
    if (service == CompactManifest.Service.PATIENT) {
      // Identifier keys reach only the patient service (CORE-040).
      builder.environment(serviceEnvironment(environment, "arkaa.patient."));
    }
    if (service == CompactManifest.Service.DOCUMENT) {
      // Storage and verification settings reach only the document service (CORE-046).
      builder.environment(serviceEnvironment(environment, "arkaa.document."));
    }
    return (ServletWebServerApplicationContext) builder.run(options.toArray(String[]::new));
  }

  /**
   * Service clients each service allow-lists (CORE-045): the audit service lets the patient,
   * organisation and auth services check an export id (CORE-049) and nothing else; every other
   * service allows none here.
   */
  static List<String> serviceClients(CompactManifest.Service service) {
    return service == CompactManifest.Service.AUDIT
        ? List.of(
            "--arkaa.security.service-clients.arkaa-patient-service=AUD.EXPORT.CHECK",
            "--arkaa.security.service-clients.arkaa-organisation-service=AUD.EXPORT.CHECK",
            "--arkaa.security.service-clients.arkaa-auth-service=AUD.EXPORT.CHECK")
        : List.of();
  }

  /**
   * The audit address a service ({@code patient}, {@code organisation} or {@code auth}) checks
   * export ids with (CORE-049): the configured one, else the compact audit service over internal
   * HTTPS. Without either, export ids are refused (fail closed), so no plain HTTP address is ever
   * handed out.
   */
  static List<String> exportCheck(String service, String configured, String internalAudit) {
    if (!configured.isBlank() || internalAudit == null || !internalAudit.startsWith("https://")) {
      return List.of();
    }
    return List.of(
        "--arkaa." + service + ".audit-service.url=" + internalAudit,
        "--arkaa." + service + ".audit-service.ssl-bundle=compact-internal-trust");
  }

  private static ConfigurableEnvironment serviceEnvironment(
      ConfigurableEnvironment parent, String prefix) {
    var configuration = new LinkedHashMap<String, Object>();
    for (var source : parent.getPropertySources()) {
      if (source instanceof EnumerablePropertySource<?> enumerable) {
        for (String name : enumerable.getPropertyNames()) {
          if (name.startsWith(prefix)) {
            configuration.putIfAbsent(name, parent.getRequiredProperty(name));
          }
        }
      }
    }
    var child = new StandardEnvironment();
    child.getPropertySources().addFirst(new MapPropertySource("compactService", configuration));
    return child;
  }

  /**
   * The key store the internal routes are served with (CORE-046). Its certificate is issued by a
   * throw-away CA for 127.0.0.1, as the DEP-004 identity decision; the compact runtime's own routes
   * trust only that certificate, and services calling each other trust the CA through the runtime's
   * trust store.
   */
  record InternalTls(Path keyStore, String password, String type, SSLContext context) {
    static InternalTls from(ConfigurableEnvironment environment) {
      String location = environment.getProperty("arkaa.compact.internal-tls.key-store", "");
      if (location.isBlank()) {
        return null;
      }
      var path = Path.of(location).toAbsolutePath();
      String password =
          environment.getProperty("arkaa.compact.internal-tls.key-store-password", "");
      String type = environment.getProperty("arkaa.compact.internal-tls.key-store-type", "PKCS12");
      try (InputStream data = Files.newInputStream(path)) {
        var store = KeyStore.getInstance(type);
        store.load(data, password.toCharArray());
        var trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        trust.init(store);
        var context = SSLContext.getInstance("TLS");
        context.init(null, trust.getTrustManagers(), null);
        return new InternalTls(path, password, type, context);
      } catch (IOException | GeneralSecurityException failure) {
        throw new IllegalStateException("The internal TLS key store cannot be read", failure);
      }
    }

    @Override
    public String toString() {
      return "InternalTls[" + keyStore + "]";
    }
  }

  @Override
  public void close() {
    running.values().forEach(ConfigurableApplicationContext::close);
    running.clear();
  }
}
