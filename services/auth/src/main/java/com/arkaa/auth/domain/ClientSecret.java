package com.arkaa.auth.domain;

/**
 * Write-only provider client secret. It exposes no accessor or record component, so it is never
 * serialised, and it renders as redacted text.
 */
public final class ClientSecret {
  private final String value;

  private ClientSecret(String value) {
    this.value = value;
  }

  public static ClientSecret of(String value) {
    if (value == null || value.isBlank() || value.length() > 500)
      throw new IllegalArgumentException("The client secret is invalid");
    return new ClientSecret(value);
  }

  /** Hands the value to secure storage only. */
  public String reveal() {
    return value;
  }

  @Override
  public String toString() {
    return "ClientSecret[redacted]";
  }
}
