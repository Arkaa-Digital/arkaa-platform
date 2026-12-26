package com.arkaa.compact;

import com.arkaa.compact.runtime.CompactMigrations;
import java.io.IOException;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.core.env.SimpleCommandLinePropertySource;
import org.springframework.core.env.StandardEnvironment;

@SpringBootApplication(
    excludeName = {
      "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
      "org.springframework.modulith.events.jdbc.JdbcEventPublicationAutoConfiguration",
      "org.springframework.modulith.events.config.EventPublicationAutoConfiguration"
    })
public class CompactApplication {

  public static void main(String[] args) throws IOException {
    // CORE-051: with arkaa.compact.migrate=true the runtime migrates its schemas and stops,
    // serving nothing; a failed migration ends the process with an error.
    var settings = new StandardEnvironment();
    settings.getPropertySources().addFirst(new SimpleCommandLinePropertySource(args));
    if (CompactMigrations.requested(settings)) {
      CompactMigrations.migrate(settings);
      return;
    }
    SpringApplication.run(CompactApplication.class, args);
  }
}
