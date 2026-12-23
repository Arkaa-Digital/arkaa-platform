package com.arkaa.patient.application;

import java.time.LocalDate;
import java.util.Set;

public record ImportRow(
    String uhid,
    String firstName,
    String gender,
    String mobile,
    LocalDate dateOfBirth,
    String aadhaar,
    String pan,
    String passport) {
  public ImportRow {
    if (uhid == null
        || !uhid.matches("[A-Za-z0-9][A-Za-z0-9/-]{0,19}")
        || firstName == null
        || !firstName.matches("[\\p{L}][\\p{L}\\p{M} .'-]{0,99}")
        || gender == null
        || !Set.of("MALE", "FEMALE", "OTHER").contains(gender)
        || mobile == null
        || !mobile.matches("[6-9][0-9]{9}")
        || dateOfBirth == null) throw new IllegalArgumentException();
  }

  @Override
  public String toString() {
    return "ImportRow[redacted]";
  }
}
