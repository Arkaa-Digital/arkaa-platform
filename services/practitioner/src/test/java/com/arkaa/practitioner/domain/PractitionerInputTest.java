package com.arkaa.practitioner.domain;

import static com.arkaa.practitioner.domain.PractitionerInput.Engagement.VISITING;
import static com.arkaa.practitioner.domain.PractitionerInput.Type.DOCTOR;
import static com.arkaa.practitioner.domain.PractitionerInput.Type.NURSE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class PractitionerInputTest {
  @Test
  void profile_requiresTypeAndContactDetails() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new PractitionerInput(
                null, "Example Practitioner", "2025550123", VISITING, null, null, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> new PractitionerInput(NURSE, " ", "2025550123", VISITING, null, null, null));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new PractitionerInput(
                NURSE, "Example Practitioner", "2".repeat(16), VISITING, null, null, null));
  }

  @Test
  void profile_requiresCouncilRegistrationForDoctors() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new PractitionerInput(
                DOCTOR, "Example Practitioner", "2025550123", VISITING, null, null, null));
  }

  @Test
  void profile_preservesOptionalRegistrationForOtherPractitioners() {
    var input =
        new PractitionerInput(
            NURSE, " Example Practitioner ", "2025550123", VISITING, null, null, null);
    assertEquals("Example Practitioner", input.fullName());
    assertNull(input.registrationNumber());
  }
}
