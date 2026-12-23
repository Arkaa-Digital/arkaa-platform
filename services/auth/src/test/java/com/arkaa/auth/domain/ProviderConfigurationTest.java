package com.arkaa.auth.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.auth.domain.ProviderConfiguration.Type;
import java.util.List;
import org.junit.jupiter.api.Test;

class ProviderConfigurationTest {
  private static final String SECRET = "s3cr3t-value-never-shown";

  private static ProviderConfiguration oidc(String secret) {
    return new ProviderConfiguration(
        "Staff account",
        Type.OIDC,
        "https://login.example.org/tenant",
        "arkaa-client",
        secret,
        List.of("Example.org"),
        false);
  }

  @Test
  void secret_isNeverRenderedAndOnlyReportedAsSet() {
    var provider = oidc(SECRET);
    assertTrue(provider.clientSecretSet());
    assertFalse(provider.toString().contains(SECRET));
    assertFalse(provider.auditView().toString().contains(SECRET));
    assertFalse(oidc(null).clientSecretSet());
  }

  @Test
  void domains_areNormalisedAndAutoCreateIsOffByDefault() {
    var provider = oidc(SECRET);
    assertEquals(List.of("example.org"), provider.allowedDomains());
    assertFalse(provider.autoCreateUsers());
  }

  @Test
  void invalidConfiguration_isRejected() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new ProviderConfiguration(
                " ", Type.OIDC, "https://a.example", "c", null, List.of("a.example"), false));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new ProviderConfiguration(
                "A", Type.OIDC, "http://a.example", "c", null, List.of("a.example"), false));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new ProviderConfiguration(
                "A", Type.SAML, "https://a.example", "c", null, List.of(), false));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new ProviderConfiguration(
                "A", Type.OIDC, "https://a.example", "c", null, List.of("not a domain"), false));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new ProviderConfiguration(
                "A", Type.OIDC, "https://a.example", " ", null, List.of("a.example"), false));
  }
}
