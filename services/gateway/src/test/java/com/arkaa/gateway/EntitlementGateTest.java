package com.arkaa.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import org.junit.jupiter.api.Test;

class EntitlementGateTest {
  private static final Map<String, String> MODULES = Map.of("/api/lab", "LAB");

  @Test
  void deniesUnlicensedCallsAndWritesToReadOnlyModules() {
    var denied = new EntitlementGate(MODULES, (module, token) -> "DENIED");
    assertEquals(
        EntitlementGate.Decision.DENY, denied.check("/api/lab/v1/orders", "GET", "fixture"));

    assertEquals(
        EntitlementGate.Decision.DENY,
        denied.check("/api/%6cab;key=value/v1/orders", "GET", "fixture"));

    var readOnly = new EntitlementGate(MODULES, (module, token) -> "READ_ONLY");
    assertEquals(EntitlementGate.Decision.ALLOW, readOnly.check("/api/lab", "GET", "fixture"));
    assertEquals(EntitlementGate.Decision.DENY, readOnly.check("/api/lab", "POST", "fixture"));
  }

  @Test
  void keepsUnmappedRoutesAndFailsClosedOnMissingAccess() {
    var gate = new EntitlementGate(MODULES, (module, token) -> null);
    assertEquals(EntitlementGate.Decision.ALLOW, gate.check("/api/labels", "GET", "fixture"));
    assertEquals(EntitlementGate.Decision.UNAVAILABLE, gate.check("/api/lab", "GET", "fixture"));
    assertEquals(EntitlementGate.Decision.DENY, gate.check("/api/lab", "GET", null));
  }

  @Test
  void matchesTheMostSpecificConfiguredModule() {
    var gate =
        new EntitlementGate(
            Map.of("/api/lab", "LAB", "/api/lab/tools", "TOOLS"),
            (module, token) -> {
              assertEquals("TOOLS", module);
              assertEquals("fixture", token);
              return "READ_WRITE";
            });
    assertEquals(
        EntitlementGate.Decision.ALLOW, gate.check("/api/lab/tools/v1", "POST", "fixture"));
  }
}
