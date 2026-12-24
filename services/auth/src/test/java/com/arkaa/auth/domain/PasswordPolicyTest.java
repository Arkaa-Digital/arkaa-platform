package com.arkaa.auth.domain;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class PasswordPolicyTest {
  private static final PasswordPolicy DEFAULTS = PasswordPolicy.defaults();

  @Test
  void defaults_matchPublishedMinimums() {
    assertEquals(12, DEFAULTS.minLength());
    assertEquals(5, DEFAULTS.lockoutThreshold());
    assertDoesNotThrow(() -> DEFAULTS.requireAtLeastAsStrictAs(DEFAULTS));
  }

  @Test
  void stricterValues_areAccepted() {
    var stricter = new PasswordPolicy(16, true, true, true, true, 5, 90, 3);
    assertDoesNotThrow(() -> stricter.requireAtLeastAsStrictAs(DEFAULTS));
  }

  @Test
  void shorterMinimumLength_isRefused() {
    assertThrows(IllegalArgumentException.class, () -> policy(11, true, 0, 0, 5));
  }

  @Test
  void droppingACharacterRule_isRefused() {
    refused(policy(12, false, 0, 0, 5), DEFAULTS);
  }

  @Test
  void higherLockoutThreshold_isRefused() {
    refused(policy(12, true, 0, 0, 7), DEFAULTS);
  }

  @Test
  void removingExpiryOrShorteningHistory_isRefusedAgainstAStricterBaseline() {
    var baseline = policy(12, true, 5, 90, 5);
    refused(policy(12, true, 5, 0, 5), baseline);
    refused(policy(12, true, 5, 120, 5), baseline);
    refused(policy(12, true, 4, 90, 5), baseline);
    assertDoesNotThrow(() -> policy(14, true, 6, 60, 4).requireAtLeastAsStrictAs(baseline));
  }

  @Test
  void outOfRangeValues_areRefused() {
    assertThrows(IllegalArgumentException.class, () -> policy(129, true, 0, 0, 5));
    assertThrows(IllegalArgumentException.class, () -> policy(12, true, 25, 0, 5));
    assertThrows(IllegalArgumentException.class, () -> policy(12, true, 0, 366, 5));
    assertThrows(IllegalArgumentException.class, () -> policy(12, true, 0, 0, 2));
  }

  private static PasswordPolicy policy(
      int minLength, boolean uppercase, int history, int maxAge, int lockout) {
    return new PasswordPolicy(minLength, uppercase, true, true, false, history, maxAge, lockout);
  }

  private static void refused(PasswordPolicy candidate, PasswordPolicy baseline) {
    assertThrows(
        PasswordPolicy.WeakerPolicy.class, () -> candidate.requireAtLeastAsStrictAs(baseline));
  }
}
