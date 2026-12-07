package com.arkaa.practitioner.application;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.practitioner.application.PractitionerRepository.Profile;
import com.arkaa.practitioner.domain.PractitionerInput;
import java.util.Objects;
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

  public PractitionerRegistry(PractitionerRepository repository) {
    this.repository = Objects.requireNonNull(repository, "repository");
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
}
