package com.arkaa.patient.application;

import com.arkaa.patient.domain.DuplicatePatientPolicy;
import com.arkaa.patient.domain.DuplicatePatientPolicy.Evidence;
import com.arkaa.patient.domain.DuplicatePatientPolicy.Match;
import com.arkaa.patient.domain.DuplicatePatientPolicy.Result;
import com.arkaa.patient.domain.PatientVisibility;
import com.arkaa.patient.domain.PatientVisibility.Classification;
import com.arkaa.patient.domain.PatientVisibility.Operation;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

public final class RegistrationDuplicates {
  public record Scope(UUID tenant, UUID facility, UUID actor) {
    public Scope {
      Objects.requireNonNull(tenant, "tenant");
      Objects.requireNonNull(facility, "facility");
      Objects.requireNonNull(actor, "actor");
    }
  }

  public record Search(String mobile, String name, LocalDate dateOfBirth) {
    @Override
    public String toString() {
      return "Registration duplicate search";
    }
  }

  public record Candidate(
      UUID tenant,
      UUID facility,
      Classification classification,
      boolean vip,
      boolean medicoLegal,
      boolean unknownPatient,
      Evidence evidence) {}

  @FunctionalInterface
  public interface Candidates {
    /** Read bounded matching evidence from records visible in the authorised scope. */
    List<Candidate> find(Scope scope, Search search);
  }

  private final Predicate<Scope> authorised;
  private final Candidates candidates;

  public RegistrationDuplicates(Predicate<Scope> authorised, Candidates candidates) {
    this.authorised = Objects.requireNonNull(authorised, "authorised");
    this.candidates = Objects.requireNonNull(candidates, "candidates");
  }

  public Match check(Scope scope, Search search) {
    Objects.requireNonNull(scope, "scope");
    Objects.requireNonNull(search, "search");
    if (!authorised.test(scope)) {
      throw new SecurityException("Registration duplicate check is not authorised");
    }
    return candidates.find(scope, search).stream()
        .filter(candidate ->
            PatientVisibility.permits(
                candidate.classification(),
                candidate.vip(),
                candidate.medicoLegal(),
                candidate.unknownPatient(),
                Operation.DUPLICATE_CHECK,
                new PatientVisibility.Access(
                    scope.tenant().equals(candidate.tenant())
                        && scope.facility().equals(candidate.facility()),
                    true,
                    false)))
        .map(candidate -> DuplicatePatientPolicy.evaluate(candidate.evidence()))
        .max(Comparator.comparingInt(Match::score))
        .orElseGet(() -> new Match(0, Result.ALLOW));
  }
}
