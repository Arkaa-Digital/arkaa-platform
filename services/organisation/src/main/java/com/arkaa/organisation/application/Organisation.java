package com.arkaa.organisation.application;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public interface Organisation {
  Optional<Profile> profile();

  Optional<Profile> updateProfile(ProfileInput input, long expectedVersion);

  List<Facility> search(String term, String cursor);

  Optional<Facility> facility(UUID id);

  Facility create(UUID id, FacilityInput input, String requestKey);

  Optional<Facility> update(UUID id, FacilityInput input, long expectedVersion);

  Optional<DeactivationResult> deactivate(UUID id, LocalDate effectiveDate);

  /** Claims a one-time republish run for the bound tenant; false when it was already claimed. */
  boolean claimBackfill(String name);

  /** One access entry for a page served for an export: the export id and the ids returned. */
  void auditExport(UUID exportId, UUID facilityId, String entityType, List<UUID> recordIds);

  record DeactivationResult(Facility facility, boolean changed) {}

  record ProfileInput(String legalName, String displayName, Map<String, Object> primaryContact) {
    public ProfileInput {
      if (primaryContact != null) primaryContact = new LinkedHashMap<>(primaryContact);
    }

    @Override
    public Map<String, Object> primaryContact() {
      return primaryContact == null ? null : new LinkedHashMap<>(primaryContact);
    }
  }

  record Profile(String code, ProfileInput fields, long version) {}

  record FacilityInput(
      String code,
      String name,
      String type,
      Map<String, Object> address,
      String stateCode,
      String timezone,
      String gstin) {
    public FacilityInput {
      if (address != null) address = new LinkedHashMap<>(address);
    }

    @Override
    public Map<String, Object> address() {
      return address == null ? null : new LinkedHashMap<>(address);
    }
  }

  record Facility(
      UUID id, FacilityInput fields, String status, LocalDate inactiveFrom, long version) {}

  final class Conflict extends RuntimeException {
    public Conflict(String message) {
      super(message);
    }
  }
}
