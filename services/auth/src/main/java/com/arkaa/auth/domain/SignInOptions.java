package com.arkaa.auth.domain;

import java.util.List;

public final class SignInOptions {
  private SignInOptions() {}

  public record Settings(boolean ssoEnabled, boolean localLoginEnabled) {
    public static Settings defaults() {
      return new Settings(false, true);
    }
  }

  /** Public sign-in information derived from the tenant's stored provider configuration. */
  public record Provider(String displayName, boolean enabled, boolean tested) {
    public Provider {
      if (displayName == null || displayName.isBlank()) {
        throw new IllegalArgumentException("A provider display name is required");
      }
      if (enabled && !tested) {
        throw new IllegalArgumentException("Test this provider successfully before enabling it");
      }
    }
  }

  public static List<String> providerNames(Settings settings, List<Provider> providers) {
    if (!settings.ssoEnabled()) {
      return List.of();
    }
    return providers.stream().filter(Provider::enabled).map(Provider::displayName).toList();
  }

  public static void validate(Settings settings, List<Provider> providers) {
    if (!settings.localLoginEnabled() && providerNames(settings, providers).isEmpty()) {
      throw new IllegalArgumentException(
          "Enable a tested single sign-on provider before disabling local login");
    }
  }
}
