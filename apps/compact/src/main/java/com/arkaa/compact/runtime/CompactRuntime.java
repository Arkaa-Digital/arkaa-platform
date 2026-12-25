package com.arkaa.compact.runtime;

import com.arkaa.auth.AuthApplication;
import com.arkaa.configuration.ConfigurationApplication;
import com.arkaa.document.DocumentApplication;
import com.arkaa.organisation.OrganisationApplication;
import com.arkaa.patient.PatientApplication;
import com.arkaa.workflow.WorkflowApplication;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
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

  CompactRuntime(ConfigurableEnvironment environment) throws IOException {
    var manifest =
        CompactManifest.read(Path.of(environment.getRequiredProperty("arkaa.compact.manifest")));
    try {
      for (var service : manifest.services()) {
        running.put(service, start(service, environment));
      }
    } catch (RuntimeException failure) {
      close();
      throw failure;
    }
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

  private static ServletWebServerApplicationContext start(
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
    if (service == CompactManifest.Service.ORGANISATION) {
      options.add("--arkaa.events.schema=organisation_service");
      options.add("--arkaa.events.topic=organisation.events");
    }
    if (service == CompactManifest.Service.PATIENT) {
      options.add("--arkaa.events.schema=patient_service");
      options.add("--arkaa.events.topic=patient.events");
    }
    var builder = new SpringApplicationBuilder(application).registerShutdownHook(false);
    if (service == CompactManifest.Service.AUDIT) {
      builder.environment(serviceEnvironment(environment, "arkaa.audit."));
    }
    if (service == CompactManifest.Service.AUTH) {
      builder.environment(serviceEnvironment(environment, "arkaa.auth."));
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

  @Override
  public void close() {
    running.values().forEach(ConfigurableApplicationContext::close);
    running.clear();
  }
}
