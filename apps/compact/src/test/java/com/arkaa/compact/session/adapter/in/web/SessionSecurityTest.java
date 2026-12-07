package com.arkaa.compact.session.adapter.in.web;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;

class SessionSecurityTest {
  private static final String ID = "0190a010-0000-7000-8000-000000000001";
  private static final String AUDIENCE = "arkaa-platform";

  @Test
  void validatesSessionClaimsBeforeFacilitySelection() {
    assertFalse(SessionSecurity.validate(token().build(), AUDIENCE).hasErrors());
    assertTrue(
        SessionSecurity.validate(token().audience(List.of("other")).build(), AUDIENCE).hasErrors());
    assertTrue(SessionSecurity.validate(token().claim("typ", "ID").build(), AUDIENCE).hasErrors());
    assertTrue(
        SessionSecurity.validate(token().claim("tenant_id", 3).build(), AUDIENCE).hasErrors());
    assertTrue(
        SessionSecurity.validate(token().subject("not-a-uuid").build(), AUDIENCE).hasErrors());
  }

  @Test
  void deniesTokensWhenNoIssuerIsConfigured() {
    var decoder = new SessionSecurity().sessionDecoder("", AUDIENCE);
    assertThrows(BadJwtException.class, () -> decoder.decode("unverified"));
  }

  private static Jwt.Builder token() {
    return Jwt.withTokenValue("synthetic")
        .header("alg", "RS256")
        .subject(ID)
        .claim("tenant_id", ID)
        .claim("typ", "Bearer")
        .audience(List.of(AUDIENCE))
        .expiresAt(Instant.parse("2030-01-01T00:00:00Z"));
  }
}
