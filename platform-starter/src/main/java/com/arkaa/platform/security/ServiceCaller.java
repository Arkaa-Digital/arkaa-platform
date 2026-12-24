package com.arkaa.platform.security;

import java.util.Optional;

/**
 * The calling service of the current request, when it came with a service credential (CORE-045).
 * Receiving services record it with every audited change.
 */
public final class ServiceCaller {
  static final ScopedValue<String> CURRENT = ScopedValue.newInstance();

  private ServiceCaller() {}

  public static Optional<String> current() {
    return CURRENT.isBound() ? Optional.of(CURRENT.get()) : Optional.empty();
  }
}
