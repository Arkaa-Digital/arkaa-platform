package com.arkaa.practitioner.application;

import com.arkaa.practitioner.domain.PractitionerInput;
import java.util.Optional;
import java.util.UUID;

public interface PractitionerRepository {
  record Profile(UUID id, PractitionerInput details, String status, long version) {}

  Optional<Profile> find(UUID tenant, UUID id);

  Optional<Profile> findByRequest(UUID tenant, UUID request);

  Optional<Profile> insert(UUID tenant, UUID actor, UUID id, UUID request, PractitionerInput input);
}
