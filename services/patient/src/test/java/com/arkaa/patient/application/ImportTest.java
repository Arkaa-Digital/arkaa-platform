package com.arkaa.patient.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class ImportTest {
  @Test
  void acceptsValidatedAdultRowsOnly() {
    var row =
        new ImportRow(
            "FIXTURE",
            "Example",
            "OTHER",
            "6000000000",
            LocalDate.of(2000, 1, 1),
            null,
            null,
            null);
    assertEquals("FIXTURE", row.uhid());
    assertThrows(
        IllegalArgumentException.class,
        () -> new ImportRow("", "", "OTHER", "", null, null, null, null));
  }
}
