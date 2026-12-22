package com.arkaa.practitioner.application;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AssignmentPolicyTest {
  private static final UUID TENANT = new UUID(0, 1);
  private static final UUID FACILITY = new UUID(0, 2);
  private static final UUID DEPARTMENT = new UUID(0, 3);
  private static final UUID PRACTITIONER = new UUID(0, 4);
  private static final UUID APPROVAL = new UUID(0, 5);
  private static final LocalDate START = LocalDate.of(2026, 12, 12);
  private static final LocalDate END = START.plusMonths(1);

  @Test
  void requiresBothTheFacilityDepartmentAndCurrentCredentialApproval() {
    var plan =
        new AssignmentPolicy.Request(
            TENANT, FACILITY, DEPARTMENT, PRACTITIONER, APPROVAL, START, END);
    var credential =
        new AssignmentPolicy.Credential(
            TENANT, FACILITY, PRACTITIONER, APPROVAL, true, START.minusDays(1), END);

    assertDoesNotThrow(() -> AssignmentPolicy.check(plan, true, credential));
    assertThrows(
        AssignmentPolicy.Unverified.class, () -> AssignmentPolicy.check(plan, false, credential));
    assertThrows(AssignmentPolicy.Unverified.class, () -> AssignmentPolicy.check(plan, true, null));
    assertThrows(
        AssignmentPolicy.Unverified.class,
        () ->
            AssignmentPolicy.check(
                plan,
                true,
                new AssignmentPolicy.Credential(
                    TENANT, FACILITY, PRACTITIONER, APPROVAL, false, START, END)));
  }

  @Test
  void rejectsApprovalForAnotherFacilityOrPractitioner() {
    var plan =
        new AssignmentPolicy.Request(
            TENANT, FACILITY, DEPARTMENT, PRACTITIONER, APPROVAL, START, END);
    assertThrows(
        AssignmentPolicy.Unverified.class,
        () ->
            AssignmentPolicy.check(
                plan,
                true,
                new AssignmentPolicy.Credential(
                    TENANT, new UUID(0, 99), PRACTITIONER, APPROVAL, true, START, END)));
    assertThrows(
        AssignmentPolicy.Unverified.class,
        () ->
            AssignmentPolicy.check(
                plan,
                true,
                new AssignmentPolicy.Credential(
                    TENANT, FACILITY, new UUID(0, 98), APPROVAL, true, START, END)));
  }
}
