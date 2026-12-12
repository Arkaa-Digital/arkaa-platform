package com.arkaa.configuration;

import com.arkaa.configuration.adapter.out.persistence.GlobalIndicatorStore;
import com.arkaa.platform.persistence.PersistenceConfiguration;
import com.arkaa.platform.security.ResourceServerConfiguration;
import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcOperations;

@SpringBootApplication
@Import({PersistenceConfiguration.class, ResourceServerConfiguration.class})
public class ConfigurationApplication {
  public static void main(String[] args) {
    SpringApplication.run(ConfigurationApplication.class, args);
  }

  @Bean
  Clock configurationClock() {
    return Clock.systemUTC();
  }

  @Bean
  GlobalIndicatorStore indicatorStore(
      JdbcOperations jdbc,
      Clock clock,
      @Value("${arkaa.configuration.include-demo:false}") boolean includeDemo) {
    return new GlobalIndicatorStore(jdbc, clock, includeDemo);
  }
}
