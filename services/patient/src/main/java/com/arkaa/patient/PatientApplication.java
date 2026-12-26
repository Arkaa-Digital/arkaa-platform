package com.arkaa.patient;

import com.arkaa.patient.adapter.out.document.DocumentRenderer;
import com.arkaa.patient.adapter.out.document.DocumentServiceClient;
import com.arkaa.patient.adapter.out.document.ServiceDocumentCredentials;
import com.arkaa.patient.adapter.out.persistence.FacilityNames;
import com.arkaa.patient.adapter.out.persistence.PatientStore;
import com.arkaa.patient.adapter.out.persistence.PrintedDocumentStore;
import com.arkaa.patient.adapter.out.persistence.RegistrationStore;
import com.arkaa.patient.adapter.out.privacy.IdentifierProtector;
import com.arkaa.patient.application.PatientOperations;
import com.arkaa.patient.application.PatientRegistration;
import com.arkaa.patient.application.RegistrationDocuments;
import com.arkaa.patient.application.RegistrationDocuments.DocumentServiceUnavailable;
import com.arkaa.platform.events.EventPublisher;
import com.arkaa.platform.events.EventingConfiguration;
import com.arkaa.platform.export.ExportIdCheck;
import com.arkaa.platform.persistence.PersistenceConfiguration;
import com.arkaa.platform.security.ResourceServerConfiguration;
import java.net.URI;
import java.time.Clock;
import java.util.Base64;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootApplication
@Import({
  PersistenceConfiguration.class,
  ResourceServerConfiguration.class,
  EventingConfiguration.class
})
public class PatientApplication {
  public static void main(String[] args) {
    SpringApplication.run(PatientApplication.class, args);
  }

  @Bean
  PatientStore patientStore(
      JdbcClient jdbc,
      @Value("${arkaa.patient.key-version}") String version,
      @Value("${arkaa.patient.encryption-key}") String encryption,
      @Value("${arkaa.patient.search-key}") String search) {
    var decoder = Base64.getDecoder();
    var protector =
        new IdentifierProtector(version, decoder.decode(encryption), decoder.decode(search));
    return new PatientStore(jdbc, protector);
  }

  /**
   * CORE-049: list pages that carry an export id are served only after the audit service confirms
   * it, asked with the patient service's own service credential. Without a configured audit address
   * every export id is refused (fail closed).
   */
  @Bean
  PatientOperations operations(
      PatientStore store,
      DocumentServiceClient.Credentials credentials,
      @Value("${arkaa.patient.pipeline-actor:}") String pipeline,
      @Value("${arkaa.patient.audit-service.url:}") String audit,
      @Value("${arkaa.patient.audit-service.ssl-bundle:}") String sslBundle,
      SslBundles sslBundles) {
    var importer = pipeline.isBlank() ? null : UUID.fromString(pipeline);
    if (audit.isBlank()) return new PatientOperations(store, Clock.systemUTC(), importer);
    var trust = sslBundle.isBlank() ? null : sslBundles.getBundle(sslBundle).createSslContext();
    var check =
        new ExportIdCheck(URI.create(audit), () -> credentials.forDocuments(null, null), trust);
    return new PatientOperations(store, Clock.systemUTC(), importer, check::permits);
  }

  @Bean
  PatientRegistration registration(JdbcClient jdbc, PatientStore store, EventPublisher events) {
    return new PatientRegistration(new RegistrationStore(jdbc), store, events, Clock.systemUTC());
  }

  /**
   * CORE-045: the document service is called only with the patient service's own client-credentials
   * token, never the user's; without a configured client every print answers
   * DOCUMENT_SERVICE_UNAVAILABLE and records nothing. The secret is read from the secret settings
   * on every renewal.
   */
  @Bean
  DocumentServiceClient.Credentials documentCredentials(
      Environment environment,
      @Value("${arkaa.patient.service-credentials.token-endpoint:}") String tokenEndpoint,
      @Value("${arkaa.patient.service-credentials.client-id:}") String clientId) {
    return ServiceDocumentCredentials.of(
        tokenEndpoint,
        clientId,
        () -> environment.getProperty("arkaa.patient.service-credentials.secret"));
  }

  @Bean
  RegistrationDocuments registrationDocuments(
      JdbcClient jdbc,
      PlatformTransactionManager transactions,
      EventPublisher events,
      DocumentServiceClient.Credentials credentials,
      @Value("${arkaa.patient.document-service.url:}") String address,
      @Value("${arkaa.patient.document-service.download-host:}") String downloadHost,
      @Value("${arkaa.patient.document-service.ssl-bundle:}") String sslBundle,
      SslBundles sslBundles) {
    var store = new PrintedDocumentStore(jdbc);
    DocumentRenderer.Generator generator;
    if (address.isBlank()) {
      generator =
          (tenant, facility, key, request) -> {
            throw new DocumentServiceUnavailable();
          };
    } else {
      var trust = sslBundle.isBlank() ? null : sslBundles.getBundle(sslBundle).createSslContext();
      var client = new DocumentServiceClient(URI.create(address), downloadHost, credentials, trust);
      generator = client::generate;
    }
    var renderer = new DocumentRenderer(store::printable, new FacilityNames(jdbc), generator);
    return new RegistrationDocuments(
        store, renderer, new TransactionTemplate(transactions), events, Clock.systemUTC());
  }
}
