package com.arkaa.organisation;

import com.arkaa.organisation.adapter.out.persistence.OrganisationStore;
import com.arkaa.organisation.application.Organisation;
import com.arkaa.platform.events.EventingConfiguration;
import com.arkaa.platform.persistence.PersistenceConfiguration;
import com.arkaa.platform.security.ResourceServerConfiguration;
import java.time.Clock;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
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
}
