package com.arkaa.encounter.application;

import com.arkaa.encounter.domain.CareEpisodeInput;
import com.arkaa.encounter.domain.EncounterInput;
import com.arkaa.encounter.domain.EncounterStatus;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public interface EncounterRepository {
  record Encounter(
      UUID id,
      UUID facilityId,
      EncounterInput details,
      EncounterStatus status,
      Instant startedAt,
      Instant finishedAt,
      long version) {}

  record CareEpisode(
      UUID id,
      UUID facilityId,
      CareEpisodeInput details,
      String status,
      Instant openedAt,
      Instant closedAt,
      long version) {}

  /** True when the patient is known to this service and active. */
  boolean activePatient(UUID tenant, UUID patient);

  Optional<Encounter> find(UUID tenant, UUID id);

  Optional<Encounter> findByRequest(UUID tenant, UUID request);

  /** Empty when the request key was already used. */
  Optional<Encounter> insert(
      UUID tenant,
      UUID facility,
      UUID actor,
      UUID id,
      UUID request,
      EncounterInput input,
      Instant at);

  Optional<Encounter> finish(
      UUID tenant, UUID actor, UUID id, long version, EncounterStatus status, Instant at);

  Optional<CareEpisode> findEpisode(UUID tenant, UUID id);

  Optional<CareEpisode> findEpisodeByRequest(UUID tenant, UUID request);

  Optional<CareEpisode> insertEpisode(
      UUID tenant,
      UUID facility,
      UUID actor,
      UUID id,
      UUID request,
      CareEpisodeInput input,
      Instant at);

  Optional<CareEpisode> closeEpisode(UUID tenant, UUID actor, UUID id, long version, Instant at);
}
