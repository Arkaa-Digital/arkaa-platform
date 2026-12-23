package com.arkaa.workflow.adapter.out.connector;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.workflow.adapter.out.connector.RegisteredPipelineConnectors.Name;
import com.arkaa.workflow.application.PipelineConnectors.Operation;
import com.arkaa.workflow.application.PipelineRunStore.Scope;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RegisteredPipelineConnectorsTest {
  private static final Scope TENANT =
      new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
  private static final UUID RUN = UUID.randomUUID();

  @Test
  void source_onlyResolvesNamesRegisteredForTheRequestedTenantAndOperation() {
    var scopeB = new Scope(UUID.randomUUID(), TENANT.facilityId(), TENANT.actorId());
    var input = new Name(TENANT.tenantId(), "fixture");
    var row = List.<Map<String, Object>>of(Map.of("code", "example"));
    var registry =
        new RegisteredPipelineConnectors(
            Map.of(input, call -> row), Map.of(), Map.of(), call -> Optional.empty());

    assertEquals(row, registry.source(new Operation(TENANT, RUN, 0, "fixture")));
    assertThrows(
        SecurityException.class, () -> registry.source(new Operation(scopeB, RUN, 0, "fixture")));
    assertThrows(
        SecurityException.class,
        () -> registry.lookup(new Operation(TENANT, RUN, 0, "fixture"), row));
    assertThrows(
        SecurityException.class, () -> registry.source(new Operation(TENANT, RUN, 0, "unknown")));
  }

  @Test
  void lookupAndWrite_keepTheScopeAndStableRequestKey() {
    var name = new Name(TENANT.tenantId(), "fixture");
    var call = new Operation(TENANT, RUN, 2, "fixture");
    var observations = new ArrayList<Operation>();
    var row = List.<Map<String, Object>>of(Map.of("code", "example"));
    var registry =
        new RegisteredPipelineConnectors(
            Map.of(),
            Map.of(name, (operation, inputs) -> inputs),
            Map.of(name, (operation, inputs, credential) -> observations.add(operation)),
            operation -> Optional.of("fixture"));

    assertEquals(row, registry.lookup(call, row));
    registry.write(call, row);
    assertEquals(List.of(call), observations);
    assertEquals(TENANT.tenantId() + ":" + RUN + ":2", observations.getFirst().requestKey());
  }

  @Test
  void write_requiresFreshWorkerScopeEvenOnRetry() {
    var call = new Operation(TENANT, RUN, 2, "fixture");
    var writes = new ArrayList<String>();
    var registry =
        new RegisteredPipelineConnectors(
            Map.of(),
            Map.of(),
            Map.of(
                new Name(TENANT.tenantId(), "fixture"),
                (operation, rows, credential) -> writes.add(credential)),
            operation -> {
              assertEquals(call, operation);
              return writes.isEmpty() ? Optional.of("fixture") : Optional.empty();
            });
    registry.write(call, List.of());
    assertThrows(SecurityException.class, () -> registry.write(call, List.of()));
    assertEquals(List.of("fixture"), writes);
  }
}
