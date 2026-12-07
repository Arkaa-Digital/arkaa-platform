package com.arkaa.patient.domain;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class AadhaarChecksumTest {
  @Test
  void valid_acceptsSyntheticChecksumAndRejectsChangedDigits() {
    assertTrue(AadhaarChecksum.valid("000000000003"));
    assertFalse(AadhaarChecksum.valid("000000000004"));
  }

  @Test
  void valid_requiresTwelveAsciiDigits() {
    assertFalse(AadhaarChecksum.valid(null));
    assertFalse(AadhaarChecksum.valid("0003"));
    assertFalse(AadhaarChecksum.valid("00000000000A"));
  }
}
