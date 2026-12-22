package com.arkaa.practitioner;

import com.arkaa.platform.persistence.PersistenceConfiguration;
import com.arkaa.platform.security.ResourceServerConfiguration;
import com.arkaa.practitioner.adapter.out.persistence.PractitionerStore;
import com.arkaa.practitioner.application.PractitionerRepository;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;

@SpringBootApplication
@Import({PersistenceConfiguration.class, ResourceServerConfiguration.class})
public class PractitionerApplication {
  public static void main(String[] args) {
    SpringApplication.run(PractitionerApplication.class, args);
  }

  @Bean
  PractitionerRepository practitionerRepository(JdbcClient jdbc) {
    return new PractitionerStore(jdbc);
  }
}
