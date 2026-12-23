package com.arkaa.auth.domain;

/** Tenant password policy; a tenant may only tighten it. A max age or history of 0 is off. */
public record PasswordPolicy(
    int minLength,
    boolean requireUppercase,
    boolean requireLowercase,
    boolean requireDigit,
    boolean requireSpecial,
    int historyCount,
    int maxAgeDays,
    int lockoutThreshold) {

  public PasswordPolicy {
    range(minLength, 12, 128, "The minimum password length");
    range(historyCount, 0, 24, "The password history count");
    range(maxAgeDays, 0, 365, "The password maximum age");
    range(lockoutThreshold, 3, 10, "The lockout threshold");
  }

  public static PasswordPolicy defaults() {
    return new PasswordPolicy(12, true, true, true, false, 0, 0, 5);
  }

  public void requireAtLeastAsStrictAs(PasswordPolicy baseline) {
    boolean weaker =
        minLength < baseline.minLength
            || (baseline.requireUppercase && !requireUppercase)
            || (baseline.requireLowercase && !requireLowercase)
            || (baseline.requireDigit && !requireDigit)
            || (baseline.requireSpecial && !requireSpecial)
            || historyCount < baseline.historyCount
            || (baseline.maxAgeDays > 0 && (maxAgeDays == 0 || maxAgeDays > baseline.maxAgeDays))
            || lockoutThreshold > baseline.lockoutThreshold;
    if (weaker) {
      throw new WeakerPolicy();
    }
  }

  private static void range(int value, int min, int max, String name) {
    if (value < min || value > max) {
      throw new IllegalArgumentException(name + " must be between " + min + " and " + max);
    }
  }

  public static final class WeakerPolicy extends IllegalArgumentException {
    public WeakerPolicy() {
      super("The password policy may only be stricter than the platform defaults");
    }
  }
}
