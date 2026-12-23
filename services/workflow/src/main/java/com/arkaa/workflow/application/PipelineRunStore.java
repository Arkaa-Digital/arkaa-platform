package com.arkaa.workflow.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public interface PipelineRunStore {
  enum Status {
    PENDING,
    RUNNING,
    FAILED,
    COMPLETED
  }

  record Scope(UUID tenantId, UUID facilityId, UUID actorId) {
    public Scope {
      Objects.requireNonNull(tenantId, "tenantId");
      Objects.requireNonNull(facilityId, "facilityId");
      Objects.requireNonNull(actorId, "actorId");
    }
  }

  record Claim(
      Scope scope,
      UUID runId,
      UUID leaseId,
      int step,
      String definition,
      List<Map<String, Object>> rows) {
    public Claim {
      rows = List.copyOf(PipelineDefinition.Compiled.runtimeRows(rows));
    }

    @Override
    public String toString() {
      return "Claim[runId=" + runId + ", step=" + step + "]";
    }
  }

  record Run(UUID id, String pipelineCode, int pipelineVersion, Status status) {}

  /** Queue or return the idempotent run request for a published version in this scope. */
  Optional<Run> start(Scope scope, String code, int version, UUID request);

  /** Read a run of this scope; stores that cannot read runs reveal none. */
  default Optional<Run> find(Scope scope, UUID runId) {
    return Optional.empty();
  }

  Optional<Claim> claim(Scope scope, UUID runId, Instant now, Instant expires);

  /** Commit the checkpoint only while this claimant still holds the lease. */
  boolean save(Claim claim, List<Map<String, Object>> rows, UUID fileId, boolean last);

  void fail(Claim claim, String code);
}
