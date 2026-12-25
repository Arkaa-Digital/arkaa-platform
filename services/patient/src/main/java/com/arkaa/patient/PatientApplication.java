package com.arkaa.patient;

import com.arkaa.patient.adapter.out.document.DocumentRenderer;
import com.arkaa.patient.adapter.out.document.DocumentServiceClient;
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
import com.arkaa.platform.persistence.PersistenceConfiguration;
import com.arkaa.platform.security.ResourceServerConfiguration;
import java.net.URI;
import java.time.Clock;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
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

  @Bean
  PatientOperations operations(
      PatientStore store, @Value("${arkaa.patient.pipeline-actor:}") String pipeline) {
    return new PatientOperations(
        store, Clock.systemUTC(), pipeline.isBlank() ? null : UUID.fromString(pipeline));
  }

  @Bean
  PatientRegistration registration(JdbcClient jdbc, PatientStore store, EventPublisher events) {
    return new PatientRegistration(new RegistrationStore(jdbc), store, events, Clock.systemUTC());
  }

  /**
   * PAT-101: no credential for the document service until the identity service issues service
   * credentials; without one every print answers DOCUMENT_SERVICE_UNAVAILABLE and records nothing.
   */
  @Bean
  DocumentServiceClient.Credentials documentCredentials() {
    return (tenant, facility) -> Optional.empty();
  }

  @Bean
  RegistrationDocuments registrationDocuments(
      JdbcClient jdbc,
      PlatformTransactionManager transactions,
      EventPublisher events,
      DocumentServiceClient.Credentials credentials,
      @Value("${arkaa.patient.document-service.url:}") String address) {
    var store = new PrintedDocumentStore(jdbc);
    DocumentRenderer.Generator generator;
    if (address.isBlank()) {
      generator =
          (tenant, facility, key, request) -> {
            throw new DocumentServiceUnavailable();
          };
    } else {
      generator = new DocumentServiceClient(URI.create(address), credentials)::generate;
    }
    var renderer = new DocumentRenderer(store::printable, new FacilityNames(jdbc), generator);
    return new RegistrationDocuments(
        store, renderer, new TransactionTemplate(transactions), events, Clock.systemUTC());
  }
}
