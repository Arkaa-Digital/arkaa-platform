package com.arkaa.compact.session.application;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface SessionLookup {
  Optional<Session> find(UUID tenant, UUID user);

  record Session(
      User user,
      NamedId tenant,
      List<NamedId> facilities,
      List<String> permissions,
      List<String> licensedModules) {
    public Session {
      facilities = List.copyOf(facilities);
      permissions = List.copyOf(permissions);
      licensedModules = List.copyOf(licensedModules);
    }
  }

  record User(UUID id, String displayName) {}

  record NamedId(UUID id, String name) {}
}
