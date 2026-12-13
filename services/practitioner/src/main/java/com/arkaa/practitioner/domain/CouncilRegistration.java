package com.arkaa.practitioner.domain;

import java.time.LocalDate;

public record CouncilRegistration(String council, String number, LocalDate validThrough) {
  public CouncilRegistration {
    council = required(council, 80, "Council");
    number = required(number, 40, "Registration number");
  }

  private static String required(String value, int limit, String field) {
    if (value == null || value.isBlank()) {
      throw new IllegalArgumentException(field + " is required");
    }
    String cleaned = value.strip();
    if (cleaned.length() > limit) {
      throw new IllegalArgumentException(field + " is too long");
    }
    return cleaned;
  }
}
