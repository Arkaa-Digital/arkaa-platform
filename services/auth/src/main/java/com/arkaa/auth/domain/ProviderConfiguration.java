package com.arkaa.auth.domain;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Single sign-on provider settings of a tenant. The client secret is write-only: it is passed on to
 * secure storage and never rendered, logged or audited.
 */
public record ProviderConfiguration(
    String displayName,
    Type type,
    String issuer,
    String clientId,
    String clientSecret,
    List<String> allowedDomains,
    boolean autoCreateUsers) {

  public enum Type {
    OIDC,
    SAML
  }

  private static final Pattern DOMAIN =
      Pattern.compile("^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");

  /** Audit and response view without the secret. */
  public record View(
      String displayName,
      Type type,
      String issuer,
      String clientId,
      boolean clientSecretSet,
      List<String> allowedDomains,
      boolean autoCreateUsers) {
    public View {
      allowedDomains = List.copyOf(allowedDomains);
    }
  }

  public ProviderConfiguration {
    if (displayName == null || displayName.isBlank() || displayName.length() > 80)
      throw new IllegalArgumentException("A provider display name is required");
    if (type == null) throw new IllegalArgumentException("A provider type is required");
    if (clientId == null || clientId.isBlank() || clientId.length() > 200)
      throw new IllegalArgumentException("A client ID is required");
    if (clientSecret != null && (clientSecret.isBlank() || clientSecret.length() > 500))
      throw new IllegalArgumentException("The client secret is invalid");
    requireHttps(issuer);
    if (allowedDomains == null || allowedDomains.isEmpty() || allowedDomains.size() > 20)
      throw new IllegalArgumentException("Between 1 and 20 allowed e-mail domains are required");
    allowedDomains =
        List.copyOf(
            allowedDomains.stream()
                .map(domain -> domain == null ? "" : domain.strip().toLowerCase(Locale.ROOT))
                .distinct()
                .toList());
    if (!allowedDomains.stream().allMatch(domain -> DOMAIN.matcher(domain).matches()))
      throw new IllegalArgumentException("Allowed e-mail domains are invalid");
  }

  private static void requireHttps(String issuer) {
    try {
      var uri = issuer == null || issuer.length() > 500 ? null : new URI(issuer);
      if (uri == null || !"https".equals(uri.getScheme()) || uri.getHost() == null)
        throw new IllegalArgumentException("The issuer or metadata URL must use HTTPS");
    } catch (URISyntaxException invalid) {
      throw new IllegalArgumentException("The issuer or metadata URL must use HTTPS");
    }
  }

  public boolean clientSecretSet() {
    return clientSecret != null;
  }

  public View auditView() {
    return new View(
        displayName, type, issuer, clientId, clientSecretSet(), allowedDomains, autoCreateUsers);
  }

  @Override
  public String toString() {
    return auditView().toString();
  }
}
