package com.arkaa.encounter.domain;

import java.util.UUID;

/** What a module (OPD, IPD, ER) sends to start an encounter for a known patient. */
public record EncounterInput(
    UUID patientId,
    Type encounterType,
    UUID departmentId,
    UUID attendingPractitionerId,
    PayerClass payerClass,
    UUID parentEncounterId,
    UUID careEpisodeId) {
  public enum Type {
    OP,
    IP,
    ER,
    DAYCARE,
    TELE,
    HOME
  }

  public enum PayerClass {
    CASH,
    INSURANCE,
    CORPORATE,
    SCHEME
  }

  public EncounterInput {
    if (patientId == null || encounterType == null || departmentId == null || payerClass == null) {
      throw new IllegalArgumentException(
          "Patient, encounter type, department and payer class are required");
    }
  }
}
