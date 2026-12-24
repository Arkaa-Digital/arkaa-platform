package com.arkaa.file.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class WorkflowExportTest {
  private final UUID tenant = UUID.randomUUID();
  private final UUID facility = UUID.randomUUID();
  private final UUID worker = UUID.randomUUID();
  private final UUID actor = UUID.randomUUID();
  private final UUID run = UUID.randomUUID();
  private final WorkflowExport.Grant grant =
      new WorkflowExport.Grant(tenant, facility, worker, actor, run, 2);

  @Test
  void store_usesVerifiedScopeAndStableOperationKey() {
    var requests = new ArrayList<WorkflowExport.Write>();
    var file = UUID.randomUUID();
    var useCase =
        new WorkflowExport(request -> {
          requests.add(request);
          return file;
        });

    assertEquals(file, useCase.store(grant, run, 2, "[]"));
    assertEquals(file, useCase.store(grant, run, 2, "[]"));
    assertEquals(List.of(requests.getFirst(), requests.getFirst()), requests);
    assertEquals(new WorkflowExport.Key(tenant, facility, run, 2), requests.getFirst().key());
    assertEquals(actor, requests.getFirst().originalActor());
    assertEquals(worker, requests.getFirst().worker());
  }

  @Test
  void store_deniesAnOperationOutsideTheVerifiedGrant() {
    var useCase =
        new WorkflowExport(request -> {
          throw new AssertionError("Unexpected write");
        });

    assertThrows(SecurityException.class, () -> useCase.store(grant, UUID.randomUUID(), 2, "[]"));
    assertThrows(SecurityException.class, () -> useCase.store(grant, run, 3, "[]"));
  }

  @Test
  void store_rejectsInvalidJsonAndNonObjectRows() {
    var useCase =
        new WorkflowExport(request -> {
          throw new AssertionError("Unexpected write");
        });

    assertThrows(IllegalArgumentException.class, () -> useCase.store(grant, run, 2, "{"));
    assertThrows(IllegalArgumentException.class, () -> useCase.store(grant, run, 2, "[3]"));
    assertThrows(IllegalArgumentException.class, () -> useCase.store(grant, run, 2, "{}"));
  }
}
