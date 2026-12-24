package com.arkaa.patient.application;

import com.arkaa.patient.application.Directory.Context;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence for manual registration, in the caller's transaction. */
public interface Registrations {
  /** The patient already registered by this registrar with this request key, if any. */
  Optional<Registered> byRequest(Context context);

  /** Takes the next UHID of the facility's series, or empty when the facility has none. */
  Optional<String> nextUhid(Context context);

  UUID register(Context context, Registration registration, String uhid);

  /** Records of the tenant, including hidden ones, sharing mobile, name or date of birth. */
  List<Suspect> suspects(Context context, Registration registration, UUID registered);

  void recordSuspect(Context context, UUID patient, UUID candidate, int score);

  /**
   * A patient of the facility that is visible for disclosure, or that the caller registered and is
   * not yet classified; empty otherwise.
   */
  Optional<Details> details(Context context, UUID patient);

  record Registered(UUID id, String uhid, String mobile) {
    @Override
    public String toString() {
      return "Registered[redacted]";
    }
  }

  record Suspect(UUID id, boolean mobile, boolean name, boolean birth) {}

  record Details(
      UUID id,
      String uhid,
      String name,
      String gender,
      LocalDate dateOfBirth,
      Integer ageYears,
      String mobile,
      String status,
      Instant registeredAt,
      boolean emergency) {
    @Override
    public String toString() {
      return "Details[redacted]";
    }
  }
}
