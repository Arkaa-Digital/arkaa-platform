package com.arkaa.patient.domain;

import static com.arkaa.patient.domain.DuplicatePatientPolicy.Result.ALLOW;
import static com.arkaa.patient.domain.DuplicatePatientPolicy.Result.BLOCK;
import static com.arkaa.patient.domain.DuplicatePatientPolicy.Result.REVIEW;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class DuplicatePatientPolicyTest {
  @Test
  void evaluate_matchingVerifiedIdentifier_blocksRegistration() {
    var match =
        DuplicatePatientPolicy.evaluate(
            new DuplicatePatientPolicy.Evidence(true, false, false, false, false, false));
    assertEquals(100, match.score());
    assertEquals(BLOCK, match.result());
  }

  @Test
  void evaluate_matchingPhoneAndName_requiresReviewAtTheLowerBoundary() {
    var match =
        DuplicatePatientPolicy.evaluate(
            new DuplicatePatientPolicy.Evidence(false, true, true, false, false, false));
    assertEquals(60, match.score());
    assertEquals(REVIEW, match.result());
  }

  @Test
  void evaluate_partialMatchWithoutStrongEvidence_allowsRegistration() {
    var match =
        DuplicatePatientPolicy.evaluate(
            new DuplicatePatientPolicy.Evidence(false, false, true, true, false, false));
    assertEquals(55, match.score());
    assertEquals(ALLOW, match.result());
  }

  @Test
  void evaluate_multipleIndependentMatches_reachTheBlockingThreshold() {
    var match =
        DuplicatePatientPolicy.evaluate(
            new DuplicatePatientPolicy.Evidence(false, true, true, true, true, true));
    assertEquals(100, match.score());
    assertEquals(BLOCK, match.result());
  }
}
