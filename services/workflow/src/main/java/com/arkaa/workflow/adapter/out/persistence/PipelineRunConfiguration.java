package com.arkaa.workflow.adapter.out.persistence;

import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.workflow.application.PipelineRunStore;
import com.arkaa.workflow.application.PipelineRunStore.Scope;
import com.arkaa.workflow.application.PipelineRuns;
import java.util.Base64;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Pipeline runs are served only when a 256-bit checkpoint key is configured. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "arkaa.workflow.run-checkpoint-key")
class PipelineRunConfiguration {
  static final String RUN_PERMISSION = "HUB.PIPELINE.RUN";

  @Bean
  JdbcPipelineRuns pipelineRunStore(
      JdbcClient jdbc, @Value("${arkaa.workflow.run-checkpoint-key}") String key) {
    return new JdbcPipelineRuns(jdbc, new EncryptedRunCheckpoint(Base64.getDecoder().decode(key)));
  }

  @Bean
  PipelineRuns pipelineRuns(PipelineRunStore pipelineRunStore) {
    return new PipelineRuns(pipelineRunStore, PipelineRunConfiguration::requestMayRun);
  }

  /** The caller holds the run permission at tenant scope and acts only as themselves. */
  static boolean requestMayRun(Scope scope) {
    var request = RequestDataScope.require();
    return request.permissions().get(RUN_PERMISSION) == RequestDataScope.Scope.TENANT
        && request.tenant().tenantId().equals(scope.tenantId())
        && request.facility().facilityId().equals(scope.facilityId())
        && request.actorId().equals(scope.actorId());
  }
}
