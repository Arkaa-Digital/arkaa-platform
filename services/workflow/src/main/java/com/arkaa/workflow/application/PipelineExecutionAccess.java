package com.arkaa.workflow.application;

import com.arkaa.workflow.application.PipelineRunStore.Scope;

@FunctionalInterface
public interface PipelineExecutionAccess {
  /** Confirm the original actor still has execution access in the run's tenant and facility. */
  boolean permits(Scope scope);
}
