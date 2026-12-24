package com.arkaa.auth.adapter.in.web;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.arkaa.auth.application.EffectivePermissions;
import com.arkaa.auth.application.FacilityLabels;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class FacilitySessionTest {
  FacilitySessionTest() throws com.nimbusds.jose.JOSEException {}

  private final UUID tenant = UUID.randomUUID();
  private final UUID user = UUID.randomUUID();
  private final UUID facility = UUID.randomUUID();
  private boolean enabled = true;
  private boolean assigned = true;
  private Map<UUID, FacilityLabels.Label> labels = Map.of();
  private final EffectivePermissions access =
      new EffectivePermissions(
          (t, f, u) ->
              facility.equals(f) && tenant.equals(t) && user.equals(u)
                  ? Optional.of(
                      new EffectivePermissions.Account(
                          true,
                          List.of(new EffectivePermissions.Grant(f, true, Set.of("TEN.ORG.VIEW")))))
                  : Optional.empty(),
          (t, u) -> enabled);
  private final EffectivePermissionController api =
      new EffectivePermissionController(
          access,
          (t, u) -> tenant.equals(t) && user.equals(u) ? List.of(facility) : List.of(),
          (t, f, u) ->
              tenant.equals(t) && facility.equals(f) && user.equals(u) && assigned
                  ? List.of("DISCOUNT_REVIEWER")
                  : List.of(),
          new FacilityTokens(
              java.util.Base64.getEncoder()
                  .encodeToString(
                      UUID.randomUUID()
                          .toString()
                          .getBytes(java.nio.charset.StandardCharsets.UTF_8)),
              java.time.Clock.systemUTC()),
          (t, ids) -> tenant.equals(t) ? labels : Map.of());

  @Test
  void signedSelectionExpiresAtFiveMinutes() throws com.nimbusds.jose.JOSEException {
    var key =
        java.util.Base64.getEncoder()
            .encodeToString(
                UUID.randomUUID().toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
    var clock =
        java.time.Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), java.time.ZoneOffset.UTC);
    var jwt =
        Jwt.withTokenValue("fixture")
            .header("alg", "RS256")
            .subject(user.toString())
            .claim("tenant_id", tenant.toString())
            .expiresAt(clock.instant().plusSeconds(600))
            .build();
    var issuer = new FacilityTokens(key, clock);
    var token = issuer.issue(jwt, facility);
    var later =
        new FacilityTokens(key, java.time.Clock.offset(clock, java.time.Duration.ofMinutes(5)));
    org.junit.jupiter.api.Assertions.assertTrue(issuer.matches(token, jwt, facility));
    org.junit.jupiter.api.Assertions.assertFalse(later.matches(token, jwt, facility));
  }

  private Jwt bearer() {
    return Jwt.withTokenValue(UUID.randomUUID().toString())
        .header("alg", "RS256")
        .subject(user.toString())
        .claim("tenant_id", tenant.toString())
        .expiresAt(Instant.now().plusSeconds(600))
        .build();
  }

  @Test
  void bootstrapShowsKnownFacilityNamesAndHidesDeactivatedFacilities() {
    var jwt = bearer();
    labels = Map.of(facility, new FacilityLabels.Label("Demo Hospital", true));
    var body = (Map<?, ?>) api.bootstrap(jwt).getBody();
    assertEquals(List.of(Map.of("id", facility, "name", "Demo Hospital")), body.get("facilities"));

    labels = Map.of(facility, new FacilityLabels.Label("Demo Hospital", false));
    assertEquals(403, api.bootstrap(jwt).getStatusCode().value());
    assertEquals(
        403,
        api.select(jwt, new EffectivePermissionController.Selection(facility))
            .getStatusCode()
            .value());
  }

  @Test
  void bootstrapAndSelectionAreLimitedToLiveAssignments() {
    var jwt = bearer();
    var body = (Map<?, ?>) api.bootstrap(jwt).getBody();
    assertEquals(List.of(), body.get("permissions"));
    assertEquals(
        List.of(Map.of("id", facility, "name", facility.toString())), body.get("facilities"));
    assertEquals(
        403,
        api.select(jwt, new EffectivePermissionController.Selection(UUID.randomUUID()))
            .getStatusCode()
            .value());
    enabled = false;
    assertEquals(403, api.bootstrap(jwt).getStatusCode().value());
    assertEquals(
        403,
        api.select(jwt, new EffectivePermissionController.Selection(facility))
            .getStatusCode()
            .value());
  }

  @Test
  void permissionsRequireMatchingSelectionAndCurrentAccount() {
    var jwt = bearer();
    var response = api.select(jwt, new EffectivePermissionController.Selection(facility));
    var token = (String) ((Map<?, ?>) response.getBody()).get("facilityToken");
    assertEquals(List.of("TEN.ORG.VIEW"), api.current(jwt, tenant, facility, token).getBody());
    assertEquals(403, api.current(jwt, tenant, facility, null).getStatusCode().value());
    assertEquals(403, api.current(jwt, tenant, facility, token + "x").getStatusCode().value());
    assertEquals(403, api.current(bearer(), tenant, facility, token).getStatusCode().value());
    assertEquals(403, api.current(jwt, UUID.randomUUID(), facility, token).getStatusCode().value());
    assertEquals(403, api.current(jwt, tenant, UUID.randomUUID(), token).getStatusCode().value());
    enabled = false;
    assertEquals(403, api.current(jwt, tenant, facility, token).getStatusCode().value());
  }

  @Test
  void roleLookupRequiresCurrentIdentityAndTheSignedFacility() {
    var jwt = bearer();
    var response = api.select(jwt, new EffectivePermissionController.Selection(facility));
    var token = (String) ((Map<?, ?>) response.getBody()).get("facilityToken");

    assertEquals(List.of("DISCOUNT_REVIEWER"), api.roles(jwt, tenant, facility, token).getBody());
    assertEquals(403, api.roles(jwt, tenant, facility, null).getStatusCode().value());
    assertEquals(403, api.roles(jwt, UUID.randomUUID(), facility, token).getStatusCode().value());
    assertEquals(403, api.roles(jwt, tenant, UUID.randomUUID(), token).getStatusCode().value());
    assertEquals(403, api.roles(bearer(), tenant, facility, token).getStatusCode().value());

    assigned = false;
    assertEquals(403, api.roles(jwt, tenant, facility, token).getStatusCode().value());
    assigned = true;
    enabled = false;
    assertEquals(403, api.roles(jwt, tenant, facility, token).getStatusCode().value());
  }
}
