package com.arkaa.workflow.adapter.out.connector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.workflow.application.PipelineConnectors.Operation;
import com.arkaa.workflow.application.PipelineRunStore.Scope;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class TenantFileExportAdapterTest {
  private final Scope scope = new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
  private final Operation operation = new Operation(scope, UUID.randomUUID(), 2, "tenant-file");

  @Test
  void store_usesRunScopeAndAnIdenticalRequestKeyOnRetry() {
    var file = UUID.randomUUID();
    var adapter =
        new TenantFileExportAdapter(
            "tenant-file",
            request -> {
              assertEquals(scope, request.scope());
              assertEquals(operation.runId(), request.run());
              assertEquals(operation.step(), request.step());
              assertEquals(operation.requestKey(), request.requestKey());
              assertEquals("[{\"label\":\"Example\"}]", request.payload());
              return file;
            });

    assertEquals(file, adapter.store(operation, List.of(Map.of("label", "Example"))));
    assertEquals(file, adapter.store(operation, List.of(Map.of("label", "Example"))));
  }

  @Test
  void store_rejectsOtherDestinationsBeforeCallingFileService() {
    var called = new AtomicBoolean();
    var adapter =
        new TenantFileExportAdapter(
            "tenant-file",
            request -> {
              called.set(true);
              return UUID.randomUUID();
            });

    var other = new Operation(scope, operation.runId(), 2, "other");
    assertThrows(IllegalArgumentException.class, () -> adapter.store(other, List.of()));
    assertFalse(called.get());
  }
}
