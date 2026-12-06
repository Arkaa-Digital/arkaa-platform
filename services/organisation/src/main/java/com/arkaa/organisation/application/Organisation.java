package com.arkaa.organisation.application;

import com.fasterxml.jackson.annotation.JsonUnwrapped;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

public interface Organisation {
  Optional<Profile> profile();

  Optional<Profile> updateProfile(ProfileInput input, int expectedVersion);

  List<Facility> search(String term, String cursor);

  Optional<Facility> facility(UUID id);

  Facility create(UUID id, FacilityInput input, String requestKey);

  Optional<Facility> update(UUID id, FacilityInput input, int expectedVersion);

  Optional<DeactivationResult> deactivate(UUID id, LocalDate effectiveDate);

  record DeactivationResult(Facility facility, boolean changed) {}

  record ProfileInput(String legalName, String displayName, JsonNode primaryContact) {}

  record Profile(String code, @JsonUnwrapped ProfileInput fields, int version) {}

  record FacilityInput(
      String code,
      String name,
      String type,
      JsonNode address,
      String stateCode,
      String timezone,
      String gstin) {}

  record Facility(
      UUID id,
      @JsonUnwrapped FacilityInput fields,
      String status,
      LocalDate inactiveFrom,
      int version) {}

  final class Conflict extends RuntimeException {
    public Conflict(String message) {
      super(message);
    }
  }
}
