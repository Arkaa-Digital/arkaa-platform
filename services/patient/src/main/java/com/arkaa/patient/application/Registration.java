package com.arkaa.patient.application;

import java.time.LocalDate;
import java.util.Set;

/** Fields a registrar enters for a new patient; identity documents are not accepted here. */
public record Registration(
    String firstName, String lastName, String gender, String mobile, LocalDate dateOfBirth) {
  private static final String NAME = "[\\p{L}][\\p{L}\\p{M} .'-]{0,99}";

  public Registration {
    if (firstName == null
        || !firstName.matches(NAME)
        || (lastName != null && !lastName.matches(NAME))
        || gender == null
        || !Set.of("MALE", "FEMALE", "OTHER").contains(gender)
        || mobile == null
        || !mobile.matches("[6-9][0-9]{9}")
        || dateOfBirth == null) {
      throw new IllegalArgumentException();
    }
  }

  public String fullName() {
    return lastName == null ? firstName : firstName + " " + lastName;
  }

  @Override
  public String toString() {
    return "Registration[redacted]";
  }
}
