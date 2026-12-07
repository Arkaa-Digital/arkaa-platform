package com.arkaa.practitioner.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class CouncilRegistrationTest {
  @Test
  void registration_normalisesCouncilAndRegistrationNumber() {
    var date = LocalDate.of(2028, 4, 1);
    var registration = new CouncilRegistration(" State Council ", " prc-01 ", date);
    assertEquals("State Council", registration.council());
    assertEquals("prc-01", registration.number());
    assertEquals(date, registration.validThrough());
  }

  @Test
  void registration_rejectsMissingCouncilOrRegistrationNumber() {
    assertThrows(
        IllegalArgumentException.class, () -> new CouncilRegistration(" ", "PRC-01", null));
    assertThrows(
        IllegalArgumentException.class, () -> new CouncilRegistration("Council", null, null));
  }

  @Test
  void registration_rejectsValuesThatCannotBeStored() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new CouncilRegistration("C".repeat(81), "PRC-01", null));
    assertThrows(
        IllegalArgumentException.class,
        () -> new CouncilRegistration("Council", "P".repeat(41), null));
  }

  @Test
  void registration_keepsValidityOptionalInTheRegistry() {
    assertNull(new CouncilRegistration("Council", "PRC-01", null).validThrough());
  }
}
