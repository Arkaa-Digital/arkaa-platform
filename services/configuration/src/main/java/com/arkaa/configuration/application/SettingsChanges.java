package com.arkaa.configuration.application;

import com.arkaa.configuration.application.SettingsCatalog.Level;
import com.arkaa.configuration.application.SettingsCatalog.Scope;
import com.arkaa.kernel.domain.UuidV7;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.NullNode;

@Service
public class SettingsChanges {
  private final Store store;
  private final UuidV7 ids = new UuidV7();

  SettingsChanges(Store store) {
    this.store = store;
  }

  @Transactional(readOnly = true)
  public List<Version> history(Scope scope, String key, Level level, Instant before) {
    var target = target(scope, key, level);
    var policy = policy(target);
    return store.versions(target, before, 100).stream()
        .map(v -> v.masked(policy.sensitive()))
        .toList();
  }

  @Transactional
  public Version change(
      Scope scope,
      String key,
      Level level,
      UUID actor,
      UUID request,
      String expected,
      Action action,
      JsonNode input) {
    var target = target(scope, key, level);
    var policy = policy(target);
    if (policy.requiresApproval()) {
      throw new Conflict("CFG-APPROVAL-REQUIRED");
    }
    store.lock(target);
    var priorRequest = store.replay(target, request);
    if (priorRequest.isPresent()) {
      var previous = priorRequest.orElseThrow();
      if (previous.action() != action
          || !expected.equals(previous.expected())
          || (action == Action.SET && !previous.version().value().equals(input))) {
        throw new Conflict("CFG-REQUEST-KEY-REUSED");
      }
      return previous.version().masked(policy.sensitive());
    }
    var at = store.now();
    var versions = store.versions(target, at.plusNanos(1000), 2);
    var latest = versions.isEmpty() ? "none" : versions.getFirst().id().toString();
    if (!latest.equals(expected)) {
      throw new Conflict("CFG-VERSION-CONFLICT");
    }
    JsonNode value = input;
    boolean cleared = action == Action.CLEAR;
    if (action == Action.ROLLBACK) {
      if (versions.size() != 2) {
        throw new Conflict("CFG-NO-PREVIOUS-VERSION");
      }
      var previous = versions.getLast();
      value = previous.value();
      cleared = previous.cleared();
    }
    if (!cleared) {
      SettingValue.validate(policy.type(), policy.constraints(), value);
    }
    var revision =
        new Version(ids.generate(), at, cleared ? NullNode.getInstance() : value, cleared);
    return store
        .append(target, actor, request, expected, action, revision)
        .masked(policy.sensitive());
  }

  private Policy policy(Target target) {
    var policy = store.policy(target.key()).orElseThrow(SettingsCatalog.UnknownKey::new);
    if (!policy.levels().contains(target.level().name())) {
      throw new IllegalArgumentException("Setting cannot be overridden at this level");
    }
    return policy;
  }

  private static Target target(Scope scope, String key, Level level) {
    if (key == null || key.isBlank() || key.length() > 100) {
      throw new SettingsCatalog.UnknownKey();
    }
    UUID id =
        switch (level) {
          case TENANT -> null;
          case FACILITY -> scope.facility();
          case DEPARTMENT -> scope.department();
          case PLATFORM -> throw new IllegalArgumentException("Platform overrides are unavailable");
        };
    if (level != Level.TENANT && id == null) {
      throw new IllegalArgumentException("The requested scope is not in the signed session");
    }
    return new Target(scope, key, level, id);
  }

  public enum Action {
    SET,
    CLEAR,
    ROLLBACK
  }

  public record Target(Scope scope, String key, Level level, UUID id) {}

  public record Policy(
      String type,
      JsonNode constraints,
      Set<String> levels,
      boolean sensitive,
      boolean requiresApproval) {
    public Policy {
      constraints = constraints == null ? NullNode.getInstance() : constraints.deepCopy();
      levels = Set.copyOf(levels);
    }

    @Override
    public JsonNode constraints() {
      return constraints.deepCopy();
    }
  }

  public record Version(UUID id, Instant effectiveFrom, JsonNode value, boolean cleared) {
    public Version {
      value = value.deepCopy();
    }

    @Override
    public JsonNode value() {
      return value.deepCopy();
    }

    Version masked(boolean sensitive) {
      return sensitive ? new Version(id, effectiveFrom, NullNode.getInstance(), cleared) : this;
    }
  }

  public record Replay(Action action, String expected, Version version) {}

  public interface Store {
    Optional<Policy> policy(String key);

    void lock(Target target);

    Instant now();

    List<Version> versions(Target target, Instant before, int limit);

    Optional<Replay> replay(Target target, UUID request);

    Version append(
        Target target, UUID actor, UUID request, String expected, Action action, Version version);
  }

  public static final class Conflict extends RuntimeException {
    private final String code;

    Conflict(String code) {
      this.code = code;
    }

    public String code() {
      return code;
    }
  }
}
