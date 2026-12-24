package com.arkaa.patient;

import com.arkaa.patient.adapter.out.persistence.PatientStore;
import com.arkaa.patient.adapter.out.persistence.RegistrationStore;
import com.arkaa.patient.adapter.out.privacy.IdentifierProtector;
import com.arkaa.patient.application.PatientOperations;
import com.arkaa.patient.application.PatientRegistration;
import com.arkaa.platform.events.EventPublisher;
import com.arkaa.platform.events.EventingConfiguration;
import com.arkaa.platform.persistence.PersistenceConfiguration;
import com.arkaa.platform.security.ResourceServerConfiguration;
import java.time.Clock;
import java.util.Base64;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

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
}
