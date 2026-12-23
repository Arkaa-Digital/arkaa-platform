package com.arkaa.encounter;

import com.arkaa.encounter.adapter.out.persistence.EncounterStore;
import com.arkaa.encounter.application.EncounterRepository;
import com.arkaa.platform.events.EventingConfiguration;
import com.arkaa.platform.persistence.PersistenceConfiguration;
import com.arkaa.platform.security.ResourceServerConfiguration;
import java.time.Clock;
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
public class EncounterApplication {
  public static void main(String[] args) {
    SpringApplication.run(EncounterApplication.class, args);
  }

  @Bean
  Clock encounterClock() {
    return Clock.systemUTC();
  }

  @Bean
  EncounterRepository encounterRepository(JdbcClient jdbc) {
    return new EncounterStore(jdbc);
  }
}
