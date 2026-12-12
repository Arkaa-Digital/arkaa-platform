package com.arkaa.licence.domain;

import static com.arkaa.licence.domain.LicencePolicy.Access.DENIED;
import static com.arkaa.licence.domain.LicencePolicy.Access.READ_ONLY;
import static com.arkaa.licence.domain.LicencePolicy.Access.READ_WRITE;
import static com.arkaa.licence.domain.LicencePolicy.State.ACTIVE;
import static com.arkaa.licence.domain.LicencePolicy.State.EXPIRED;
import static com.arkaa.licence.domain.LicencePolicy.State.GRACE;
import static com.arkaa.licence.domain.LicencePolicy.State.SUSPENDED;
import static com.arkaa.licence.domain.LicencePolicy.State.TRIAL;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class LicencePolicyTest {
  private static final Instant NOW = Instant.parse("2026-12-07T00:00:00Z");
  private static final Duration SUSPENSION_WINDOW = Duration.ofDays(30);

  @Test
  void access_licensedStates_supportReadsAndWrites() {
    for (var state : Set.of(TRIAL, ACTIVE, GRACE)) {
      assertEquals(READ_WRITE, LicencePolicy.access(state, NOW, NOW, SUSPENSION_WINDOW));
    }
  }

  @Test
  void access_missingExpiredOrSuspendedStates_denyWritesAndLimitSuspendedReads() {
    assertEquals(DENIED, LicencePolicy.access(null, null, NOW, SUSPENSION_WINDOW));
    assertEquals(READ_ONLY, LicencePolicy.access(EXPIRED, NOW, NOW, SUSPENSION_WINDOW));
    assertEquals(DENIED, LicencePolicy.access(SUSPENDED, null, NOW, SUSPENSION_WINDOW));
    assertEquals(
        DENIED, LicencePolicy.access(SUSPENDED, NOW.plusSeconds(1), NOW, SUSPENSION_WINDOW));
    assertEquals(READ_ONLY, LicencePolicy.access(SUSPENDED, NOW, NOW, SUSPENSION_WINDOW));
    assertEquals(
        DENIED,
        LicencePolicy.access(SUSPENDED, NOW.minus(SUSPENSION_WINDOW), NOW, SUSPENSION_WINDOW));
  }

  @Test
  void validateDependencies_missingRequirement_rejectsProposedChange() {
    var dependencies = Map.of("INS", Set.of("BILL"), "BILL", Set.of("CFG"));
    LicencePolicy.validateDependencies(
        Map.of("INS", ACTIVE, "BILL", GRACE, "CFG", TRIAL), dependencies);
    assertThrows(
        IllegalArgumentException.class,
        () ->
            LicencePolicy.validateDependencies(
                Map.of("INS", ACTIVE, "BILL", ACTIVE), dependencies));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            LicencePolicy.validateDependencies(
                Map.of("INS", ACTIVE, "BILL", SUSPENDED), dependencies));
  }

  @Test
  void validateDependencies_noActiveDependent_permitsRemovingRequirement() {
    LicencePolicy.validateDependencies(Map.of("INS", EXPIRED), Map.of("INS", Set.of("BILL")));
  }
}
