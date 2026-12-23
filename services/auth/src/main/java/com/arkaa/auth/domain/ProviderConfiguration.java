package com.arkaa.auth.domain;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Single sign-on provider settings of a tenant. The client secret is not part of this type: it is
 * held as a {@link ClientSecret} and passed to secure storage separately, so this record can be
 * returned, logged and audited.
 */
public record ProviderConfiguration(
    String displayName,
    Type type,
    String issuer,
    String clientId,
    boolean clientSecretSet,
    List<String> allowedDomains,
    boolean autoCreateUsers,
    String defaultRole) {

  public enum Type {
    OIDC,
    SAML
  }

  private static final Pattern DOMAIN =
      Pattern.compile("^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}$");
  private static final Pattern ROLE = Pattern.compile("^[A-Z][A-Z0-9_.]{1,63}$");

  public ProviderConfiguration {
    if (displayName == null || displayName.isBlank() || displayName.length() > 80)
      throw new IllegalArgumentException("A provider display name is required");
    if (type == null) throw new IllegalArgumentException("A provider type is required");
    if (clientId == null || clientId.isBlank() || clientId.length() > 200)
      throw new IllegalArgumentException("A client ID is required");
    if (defaultRole != null && !ROLE.matcher(defaultRole).matches())
      throw new IllegalArgumentException("The default role is invalid");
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
}
