package com.arkaa.practitioner.application;

import com.arkaa.practitioner.domain.PractitionerInput;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PractitionerRepository {
  record Profile(UUID id, PractitionerInput details, String status, long version) {}

  Optional<Profile> find(UUID tenant, UUID id);

  Optional<Profile> findByRequest(UUID tenant, UUID request);

  Optional<Profile> insert(UUID tenant, UUID actor, UUID id, UUID request, PractitionerInput input);

  record Assignment(
      UUID facilityId,
      UUID departmentId,
      UUID approvalId,
      LocalDate validFrom,
      LocalDate validTo,
      boolean primary,
      boolean canAdmit,
      boolean canOperate) {}

  List<Assignment> assignments(UUID tenant, UUID practitioner);

  Optional<AssignmentPolicy.Credential> evidence(UUID tenant, UUID practitioner, Assignment a);

  boolean assign(UUID tenant, UUID actor, UUID practitioner, UUID id, Assignment assignment);
}
