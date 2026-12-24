package com.arkaa.auth.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class SignInOptionsTest {
  private static final SignInOptions.Provider WORKING =
      new SignInOptions.Provider("Staff account", true, true);

  @Test
  void defaults_preserveLocalSignInAndHideProviders() {
    var settings = SignInOptions.Settings.defaults();
    assertTrue(settings.localLoginEnabled());
    assertFalse(settings.ssoEnabled());
    assertEquals(List.of(), SignInOptions.providerNames(settings, List.of(WORKING)));
  }

  @Test
  void providerNames_onlyIncludesEnabledProviders() {
    assertEquals(
        List.of("Staff account"),
        SignInOptions.providerNames(
            new SignInOptions.Settings(true, true),
            List.of(WORKING, new SignInOptions.Provider("Inactive", false, true))));
  }

  @Test
  void providerNames_keepsAnEnabledProviderAfterAFailedRetest() {
    assertEquals(
        List.of("Staff account"),
        SignInOptions.providerNames(
            new SignInOptions.Settings(true, false),
            List.of(new SignInOptions.Provider("Staff account", true, false))));
  }

  @Test
  void validate_localLoginCanBeDisabledOnlyWithWorkingSingleSignOn() {
    var federatedOnly = new SignInOptions.Settings(true, false);
    assertThrows(
        IllegalArgumentException.class, () -> SignInOptions.validate(federatedOnly, List.of()));
    assertThrows(
        IllegalArgumentException.class,
        () -> SignInOptions.validate(new SignInOptions.Settings(false, false), List.of(WORKING)));
    SignInOptions.validate(federatedOnly, List.of(WORKING));
  }

  @Test
  void validate_refusesDisablingLocalLoginWhenTheOnlyEnabledProviderFailedItsRetest() {
    var failing = new SignInOptions.Provider("Staff account", true, false);
    var federatedOnly = new SignInOptions.Settings(true, false);
    assertThrows(
        IllegalArgumentException.class,
        () -> SignInOptions.validate(federatedOnly, List.of(failing)));
    SignInOptions.validate(federatedOnly, List.of(failing, WORKING));
  }
}
