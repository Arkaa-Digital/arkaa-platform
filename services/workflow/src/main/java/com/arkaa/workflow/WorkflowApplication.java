package com.arkaa.workflow;

import com.arkaa.platform.persistence.PersistenceConfiguration;
import com.arkaa.platform.security.ResourceServerConfiguration;
import com.arkaa.workflow.adapter.out.identity.FacilityRoleReader;
import com.arkaa.workflow.application.FacilityTaskRoles;
import com.arkaa.workflow.application.TaskDecisions;
import com.arkaa.workflow.application.TaskInbox;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Optional;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

@SpringBootApplication
@Import({PersistenceConfiguration.class, ResourceServerConfiguration.class})
public class WorkflowApplication {
  @Bean
  TaskDecisions taskDecisions(
      ObjectProvider<FacilityTaskRoles> directory, TaskDecisions.Store store) {
    return new TaskDecisions(
        directory.getIfAvailable(() -> (tenant, facility, actor) -> Optional.empty()), store);
  }

  @Bean
  TaskInbox taskInbox(TaskInbox.Store store) {
    return new TaskInbox(store);
  }

  @Bean
  @ConditionalOnProperty(name = "arkaa.workflow.identity-address")
  FacilityTaskRoles facilityTaskRoles(
      @Value("${arkaa.workflow.identity-address}") URI address, HttpServletRequest request) {
    var reader = new FacilityRoleReader(address);
    return (tenant, facility, actor) -> {
      var authentication = SecurityContextHolder.getContext().getAuthentication();
      if (!(authentication instanceof JwtAuthenticationToken jwt)
          || !jwt.isAuthenticated()
          || !actor.toString().equalsIgnoreCase(jwt.getToken().getSubject())) {
        return Optional.empty();
      }
      return reader.confirmed(
          tenant, facility, jwt.getToken().getTokenValue(), request.getHeader("X-Facility-Token"));
    };
  }

  public static void main(String[] args) {
    SpringApplication.run(WorkflowApplication.class, args);
  }
}
