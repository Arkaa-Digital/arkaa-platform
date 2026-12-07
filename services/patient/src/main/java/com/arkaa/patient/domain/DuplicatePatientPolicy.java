package com.arkaa.patient.domain;

/** Scores evidence gathered for a candidate in the current tenant. */
public final class DuplicatePatientPolicy {
  public enum Result {
    ALLOW,
    REVIEW,
    BLOCK
  }

  public record Evidence(
      boolean verifiedIdentifier,
      boolean mobile,
      boolean phoneticName,
      boolean dateOfBirthOrNearbyAge,
      boolean gender,
      boolean postalCode) {}

  public record Match(int score, Result result) {}

  private DuplicatePatientPolicy() {}

  public static Match evaluate(Evidence evidence) {
    int score =
        (evidence.verifiedIdentifier() ? 100 : 0)
            + (evidence.mobile() ? 30 : 0)
            + (evidence.phoneticName() ? 30 : 0)
            + (evidence.dateOfBirthOrNearbyAge() ? 25 : 0)
            + (evidence.gender() ? 5 : 0)
            + (evidence.postalCode() ? 10 : 0);
    if (score >= 100) {
      return new Match(score, Result.BLOCK);
    }
    return new Match(score, score >= 60 ? Result.REVIEW : Result.ALLOW);
  }
}
