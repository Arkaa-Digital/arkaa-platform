package com.arkaa.practitioner.application;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.practitioner.application.PractitionerRepository.Assignment;
import com.arkaa.practitioner.application.PractitionerRepository.Profile;
import com.arkaa.practitioner.domain.PractitionerInput;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PractitionerRegistry {
  public static final class RequestConflict extends RuntimeException {
    public RequestConflict() {
      super("The request key belongs to another registration");
    }
  }

  private final PractitionerRepository repository;
  private final UuidV7 ids = new UuidV7();

  PractitionerRegistry(PractitionerRepository repository) {
    this.repository = repository;
  }

  @Transactional(readOnly = true)
  public Optional<Profile> find(UUID tenant, UUID id) {
    return repository.find(tenant, id);
  }

  @Transactional
  public Profile register(UUID tenant, UUID actor, UUID request, PractitionerInput input) {
    return repository
        .insert(tenant, actor, ids.generate(), request, input)
        .orElseGet(() -> {
          var prior = repository.findByRequest(tenant, request).orElseThrow();
          if (!prior.details().equals(input)) {
            throw new RequestConflict();
          }
          return prior;
        });
  }

  @Transactional(readOnly = true)
  public List<Assignment> assignments(UUID tenant, UUID practitioner) {
    return repository.assignments(tenant, practitioner);
  }

  @Transactional
  public boolean assign(UUID tenant, UUID actor, UUID practitioner, Assignment a) {
    if (a.facilityId() == null
        || a.departmentId() == null
        || a.approvalId() == null
        || a.validFrom() == null
        || a.validTo() == null
        || a.validTo().isBefore(a.validFrom())) return false;
    var request =
        new AssignmentPolicy.Request(
            tenant,
            a.facilityId(),
            a.departmentId(),
            practitioner,
            a.approvalId(),
            a.validFrom(),
            a.validTo());
    var evidence = repository.evidence(tenant, practitioner, a);
    try {
      AssignmentPolicy.check(request, evidence.isPresent(), evidence.orElse(null));
    } catch (AssignmentPolicy.Unverified rejected) {
      return false;
    }
    return repository.assign(tenant, actor, practitioner, ids.generate(), a);
  }
}
