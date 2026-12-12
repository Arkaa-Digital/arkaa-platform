package com.arkaa.workflow;

import com.arkaa.platform.persistence.PersistenceConfiguration;
import com.arkaa.platform.security.ResourceServerConfiguration;
import com.arkaa.workflow.application.TaskInbox;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

@SpringBootApplication
@Import({PersistenceConfiguration.class, ResourceServerConfiguration.class})
public class WorkflowApplication {
  @Bean
  TaskInbox taskInbox(TaskInbox.Store store) {
    return new TaskInbox(store);
  }

  public static void main(String[] args) {
    SpringApplication.run(WorkflowApplication.class, args);
  }
}
