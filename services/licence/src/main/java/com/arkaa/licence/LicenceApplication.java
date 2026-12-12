package com.arkaa.licence;

import com.arkaa.licence.storage.EntitlementStore;
import java.time.Clock;
import java.time.Duration;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

@SpringBootApplication
public class LicenceApplication {
  public static void main(String[] args) {
    SpringApplication.run(LicenceApplication.class, args);
  }

  @Bean
  EntitlementStore entitlements(
      DataSource source,
      @Value("${arkaa.licence.suspension-window:P30D}") Duration suspensionWindow) {
    return new EntitlementStore(source, suspensionWindow);
  }

  @Bean
  Clock licenceClock() {
    return Clock.systemUTC();
  }
}
