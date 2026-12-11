package com.arkaa.licence.domain;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;

public final class LicencePolicy {
  public enum State {
    TRIAL,
    ACTIVE,
    GRACE,
    SUSPENDED,
    EXPIRED
  }

  public enum Access {
    DENIED,
    READ_ONLY,
    READ_WRITE
  }

  private LicencePolicy() {}

  public static Access access(
      State state, Instant suspendedAt, Instant now, Duration suspensionWindow) {
    if (allowsWrites(state)) {
      return Access.READ_WRITE;
    }
    if (state == State.EXPIRED) {
      return Access.READ_ONLY;
    }
    if (state == State.SUSPENDED
        && suspendedAt != null
        && !now.isBefore(suspendedAt)
        && now.isBefore(suspendedAt.plus(suspensionWindow))) {
      return Access.READ_ONLY;
    }
    return Access.DENIED;
  }

  /** Validate the complete proposed tenant licence set before persisting any change. */
  public static void validateDependencies(
      Map<String, State> proposed, Map<String, Set<String>> dependencies) {
    for (var licence : proposed.entrySet()) {
      if (!allowsWrites(licence.getValue())) {
        continue;
      }
      for (var required : dependencies.getOrDefault(licence.getKey(), Set.of())) {
        if (!allowsWrites(proposed.get(required))) {
          throw new IllegalArgumentException(
              licence.getKey() + " requires an active entitlement for " + required);
        }
      }
    }
  }

  private static boolean allowsWrites(State state) {
    return state == State.TRIAL || state == State.ACTIVE || state == State.GRACE;
  }
}
