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
    }
  }

  public static List<String> providerNames(Settings settings, List<Provider> providers) {
    if (!settings.ssoEnabled()) {
      return List.of();
    }
    return providers.stream().filter(Provider::enabled).map(Provider::displayName).toList();
  }

  /**
   * Local login may be off only while single sign-on is on and at least one enabled provider passed
   * its latest test, so a failing provider can never be the tenant's only way in.
   */
  public static void validate(Settings settings, List<Provider> providers) {
    if (!settings.localLoginEnabled() && !hasWorkingProvider(settings, providers)) {
      throw new IllegalArgumentException(
          "Enable a single sign-on provider that passed its latest test before disabling local"
              + " login");
    }
  }

  private static boolean hasWorkingProvider(Settings settings, List<Provider> providers) {
    return settings.ssoEnabled()
        && providers.stream().anyMatch(provider -> provider.enabled() && provider.tested());
  }
}
