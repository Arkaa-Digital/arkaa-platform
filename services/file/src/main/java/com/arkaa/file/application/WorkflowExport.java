package com.arkaa.file.application;

import java.util.Objects;
import java.util.UUID;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** Accepts export commands after the worker credential is verified. */
public final class WorkflowExport {
  private static final JsonMapper JSON =
      JsonMapper.builder().enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();

  /** Scope derived exclusively from the verified worker credential. */
  public record Grant(
      UUID tenant, UUID facility, UUID worker, UUID originalActor, UUID run, int step) {
    public Grant {
      Objects.requireNonNull(tenant, "tenant");
      Objects.requireNonNull(facility, "facility");
      Objects.requireNonNull(worker, "worker");
      Objects.requireNonNull(originalActor, "originalActor");
      Objects.requireNonNull(run, "run");
      if (step < 0) {
        throw new IllegalArgumentException("Workflow step must be nonnegative");
      }
    }
  }

  public record Key(UUID tenant, UUID facility, UUID run, int step) {}

  public record Write(Key key, UUID worker, UUID originalActor, String payload) {
    @Override
    public String toString() {
      return "Workflow export write";
    }
  }

  @FunctionalInterface
  public interface Store {
    /**
     * Reuse an identical write, reject conflicting content and commit the audit before returning.
     */
    UUID storeAudited(Write write);
  }

  private final Store store;

  public WorkflowExport(Store store) {
    this.store = Objects.requireNonNull(store, "store");
  }

  public UUID store(Grant grant, UUID run, int step, String payload) {
    if (grant == null || !grant.run().equals(run) || grant.step() != step) {
      throw new SecurityException("Workflow export scope does not match the requested operation");
    }
    validatePayload(payload);
    var key = new Key(grant.tenant(), grant.facility(), grant.run(), grant.step());
    return Objects.requireNonNull(
        store.storeAudited(new Write(key, grant.worker(), grant.originalActor(), payload)),
        "Stored file identifier");
  }

  private static void validatePayload(String payload) {
    if (payload == null || payload.isBlank()) {
      throw new IllegalArgumentException("Workflow export requires an array of rows");
    }
    try {
      var rows = JSON.readTree(payload);
      if (!rows.isArray() || rows.valueStream().anyMatch(row -> !row.isObject())) {
        throw new IllegalArgumentException("Workflow export requires an array of rows");
      }
    } catch (JacksonException invalid) {
      throw new IllegalArgumentException("Workflow export requires valid JSON");
    }
  }
}
