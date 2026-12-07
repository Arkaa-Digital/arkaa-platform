package com.arkaa.practitioner.domain;

import java.time.LocalDate;

public record PractitionerInput(
    Type practitionerType,
    String fullName,
    String mobile,
    Engagement engagementType,
    String council,
    String registrationNumber,
    LocalDate registrationValidThrough) {

  public enum Type {
    DOCTOR,
    NURSE,
    TECHNICIAN,
    PHARMACIST,
    DIETITIAN,
    PHYSIO,
    COUNSELLOR,
    OTHER
  }

  public enum Engagement {
    EMPLOYED,
    VISITING,
    CONSULTANT,
    RESIDENT,
    INTERN
  }

  public PractitionerInput {
    if (practitionerType == null || engagementType == null) {
      throw new IllegalArgumentException("Practitioner and engagement types are required");
    }
    fullName = required(fullName, 150, "Full name");
    mobile = required(mobile, 15, "Mobile number");
    if (council != null
        || registrationNumber != null
        || registrationValidThrough != null
        || practitionerType == Type.DOCTOR
        || practitionerType == Type.PHARMACIST) {
      var registration =
          new CouncilRegistration(council, registrationNumber, registrationValidThrough);
      council = registration.council();
      registrationNumber = registration.number();
    }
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
