package com.arkaa.patient.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.patient.application.RegistrationDuplicates.Candidate;
import com.arkaa.patient.application.RegistrationDuplicates.Scope;
import com.arkaa.patient.application.RegistrationDuplicates.Search;
import com.arkaa.patient.domain.DuplicatePatientPolicy.Evidence;
import com.arkaa.patient.domain.DuplicatePatientPolicy.Match;
import com.arkaa.patient.domain.DuplicatePatientPolicy.Result;
import com.arkaa.patient.domain.PatientVisibility.Classification;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RegistrationDuplicatesTest {
  private final Scope scope = new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
  private final Search search = new Search("0000000000", "Synthetic", LocalDate.of(2000, 1, 1));

  @Test
  void check_deniesUnverifiedDisclosureBeforeLookup() {
    var useCase =
        new RegistrationDuplicates(
            request -> false,
            (request, query) -> {
              throw new AssertionError("Lookup must be denied");
            });

    assertThrows(SecurityException.class, () -> useCase.check(scope, search));
  }

  @Test
  void check_filtersProtectedAndOutOfScopeCandidatesBeforeScoring() {
    var decisive = new Evidence(true, false, false, false, false, false);
    var disclosed = new Evidence(false, true, true, false, false, false);
    var useCase =
        new RegistrationDuplicates(
            scope::equals,
            (request, query) -> {
              assertEquals(scope, request);
              assertEquals(search, query);
              return List.of(
                  candidate(scope.tenant(), scope.facility(), Classification.STANDARD, disclosed),
                  candidate(scope.tenant(), scope.facility(), Classification.RESTRICTED, decisive),
                  candidate(scope.tenant(), scope.facility(), Classification.UNKNOWN, decisive),
                  candidate(UUID.randomUUID(), scope.facility(), Classification.STANDARD, decisive),
                  candidate(scope.tenant(), UUID.randomUUID(), Classification.STANDARD, decisive),
                  new Candidate(
                      scope.tenant(),
                      scope.facility(),
                      Classification.STANDARD,
                      true,
                      false,
                      false,
                      decisive),
                  new Candidate(
                      scope.tenant(),
                      scope.facility(),
                      Classification.STANDARD,
                      false,
                      true,
                      false,
                      decisive),
                  new Candidate(
                      scope.tenant(),
                      scope.facility(),
                      Classification.STANDARD,
                      false,
                      false,
                      true,
                      decisive));
            });

    assertEquals(new Match(60, Result.REVIEW), useCase.check(scope, search));
  }

  @Test
  void check_withoutDisclosedCandidatesReturnsAllow() {
    var useCase = new RegistrationDuplicates(scope::equals, (request, query) -> List.of());

    assertEquals(new Match(0, Result.ALLOW), useCase.check(scope, search));
  }

  private static Candidate candidate(
      UUID tenant, UUID facility, Classification classification, Evidence evidence) {
    return new Candidate(tenant, facility, classification, false, false, false, evidence);
  }
}
