package com.arkaa.workflow;

import com.arkaa.platform.persistence.PersistenceConfiguration;
import com.arkaa.platform.security.ResourceServerConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@Import({PersistenceConfiguration.class, ResourceServerConfiguration.class})
public class WorkflowApplication {
  public static void main(String[] args) {
    SpringApplication.run(WorkflowApplication.class, args);
  }
}
