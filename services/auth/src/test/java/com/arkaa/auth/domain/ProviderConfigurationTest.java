package com.arkaa.auth.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.auth.domain.ProviderConfiguration.Type;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ProviderConfigurationTest {
  private static final String SECRET = "s3cr3t-value-never-shown";

  private static ProviderConfiguration oidc(boolean secretSet) {
    return new ProviderConfiguration(
        "Staff account",
        Type.OIDC,
        "https://login.example.org/tenant",
        "arkaa-client",
        secretSet,
        List.of("Example.org"),
        false,
        null);
  }

  private static ProviderConfiguration with(
      String name, Type type, String issuer, String client, List<String> domains, String role) {
    return new ProviderConfiguration(name, type, issuer, client, false, domains, false, role);
  }

  @Test
  void secret_isNeverRenderedOrSerialised() {
    var secret = ClientSecret.of(SECRET);
    assertFalse(secret.toString().contains(SECRET));
    assertEquals(SECRET, secret.reveal());
    var json = JsonMapper.builder().build().writeValueAsString(oidc(true));
    assertTrue(json.contains("\"clientSecretSet\":true"));
    assertFalse(json.toLowerCase().contains("secret\":\""));
    assertTrue(
        Arrays.stream(ProviderConfiguration.class.getRecordComponents())
            .noneMatch(component -> component.getType() == ClientSecret.class));
  }

  @Test
  void domains_areNormalisedAndAutoCreateIsOffByDefault() {
    var provider = oidc(false);
    assertEquals(List.of("example.org"), provider.allowedDomains());
    assertFalse(provider.autoCreateUsers());
    assertFalse(provider.clientSecretSet());
  }

  @Test
  void invalidConfiguration_isRejected() {
    var https = "https://a.example";
    var domains = List.of("a.example");
    assertThrows(
        IllegalArgumentException.class, () -> with(" ", Type.OIDC, https, "c", domains, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> with("A", Type.OIDC, "http://a.example", "c", domains, null));
    assertThrows(
        IllegalArgumentException.class, () -> with("A", Type.SAML, https, "c", List.of(), null));
    assertThrows(
        IllegalArgumentException.class,
        () -> with("A", Type.OIDC, https, "c", List.of("not a domain"), null));
    assertThrows(
        IllegalArgumentException.class, () -> with("A", Type.OIDC, https, " ", domains, null));
    assertThrows(
        IllegalArgumentException.class, () -> with("A", Type.OIDC, https, "c", domains, "admin"));
    assertThrows(IllegalArgumentException.class, () -> ClientSecret.of(" "));
  }
}
