package com.arkaa.platform.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;

class ServiceTokensTest {
  private static final String TENANT = "00000000-0000-4000-8000-000000000001";
  private static final String FACILITY = "00000000-0000-4000-8000-000000000002";
  private static final String ACCOUNT = "00000000-0000-4000-8000-000000000009";
  private static final Instant NOW = Instant.parse("2026-12-25T00:00:00Z");
  private static final ServiceClientAllowList ALLOWED =
      new ServiceClientAllowList(Map.of("arkaa-patient-service", Set.of("DOC.DOCUMENT.GENERATE")));

  private static Jwt token(Consumer<Jwt.Builder> change) {
    var builder =
        Jwt.withTokenValue("t")
            .header("alg", "RS256")
            .subject(ACCOUNT)
            .claim("client_id", "arkaa-patient-service")
            .claim("azp", "arkaa-patient-service")
            .claim("typ", "Bearer")
            .audience(List.of("arkaa-document"))
            .issuedAt(NOW)
            .expiresAt(NOW.plusSeconds(300));
    change.accept(builder);
    return builder.build();
  }

  @Test
  void aShortLivedClientTokenWithoutUserContextIsAServiceToken() {
    var jwt = token(b -> {});
    assertTrue(ServiceTokens.isServiceToken(jwt));
    assertFalse(ServiceTokens.validate(jwt).hasErrors());
  }

  @Test
  void aUserTokenIsNotAServiceToken() {
    assertFalse(ServiceTokens.isServiceToken(token(b -> b.claims(c -> c.remove("client_id")))));
    assertFalse(ServiceTokens.isServiceToken(token(b -> b.claim("tenant_id", TENANT))));
  }

  @Test
  void refusesTokensLivingLongerThanFiveMinutes() {
    assertTrue(ServiceTokens.validate(token(b -> b.expiresAt(NOW.plusSeconds(301)))).hasErrors());
    assertTrue(ServiceTokens.validate(token(b -> b.claims(c -> c.remove("iat")))).hasErrors());
  }

  @Test
  void refusesServiceTokensCarryingUserOrPatientContext() {
    for (var claim : Set.of("facility_id", "department_id", "permissions", "patient_id")) {
      assertTrue(ServiceTokens.validate(token(b -> b.claim(claim, FACILITY))).hasErrors(), claim);
    }
  }

  @Test
  void refusesAClientIdThatDiffersFromTheAuthorisedParty() {
    assertTrue(ServiceTokens.validate(token(b -> b.claim("azp", "outside-cli"))).hasErrors());
    assertTrue(ServiceTokens.validate(token(b -> b.claim("client_id", "Bad Client"))).hasErrors());
  }

  @Test
  void anAllowListedClientGetsOnlyItsOperationsForTheTenantAndFacilityOfTheRequest() {
    var scope = ServiceTokens.scope(token(b -> {}), TENANT, FACILITY, ALLOWED);
    assertEquals(UUID.fromString(TENANT), scope.tenant().tenantId());
    assertEquals(UUID.fromString(FACILITY), scope.facility().facilityId());
    assertEquals(UUID.fromString(ACCOUNT), scope.actorId());
    assertEquals(Set.of("DOC.DOCUMENT.GENERATE"), scope.permissions().keySet());
    assertEquals(RequestDataScope.Scope.FACILITY, scope.permissions().get("DOC.DOCUMENT.GENERATE"));
  }

  @Test
  void anyOtherClientGetsNoOperation() {
    var billing = "arkaa-billing-service";
    var other = token(b -> b.claim("client_id", billing).claim("azp", billing));
    assertTrue(ServiceTokens.scope(other, TENANT, FACILITY, ALLOWED).permissions().isEmpty());
    assertTrue(
        ServiceTokens.scope(token(b -> {}), TENANT, FACILITY, ServiceClientAllowList.NONE)
            .permissions()
            .isEmpty());
  }

  @Test
  void theTenantAndFacilityHeadersAreRequiredAndCanonical() {
    var jwt = token(b -> {});
    refused(jwt, null, FACILITY);
    refused(jwt, TENANT, null);
    refused(jwt, "0-0-4000-8000-1", FACILITY);
    refused(jwt, "x", FACILITY);
  }

  private static void refused(Jwt jwt, String tenant, String facility) {
    assertThrows(
        AccessDeniedException.class, () -> ServiceTokens.scope(jwt, tenant, facility, ALLOWED));
  }

  @Test
  void theAuditEntryCarriesClientTenantFacilityOperationsRouteAndTime() {
    var scope = ServiceTokens.scope(token(b -> {}), TENANT, FACILITY, ALLOWED);
    var entry =
        DataScopeFilter.entry(
            "arkaa-patient-service", scope, "POST", "/api/v1/patients/{id}/documents", "200", NOW);
    assertEquals(
        "service call client=arkaa-patient-service tenant="
            + TENANT
            + " facility="
            + FACILITY
            + " operations=[DOC.DOCUMENT.GENERATE] route=POST /api/v1/patients/{id}/documents"
            + " status=200 at=2026-12-25T00:00:00Z",
        entry);
    assertTrue(
        DataScopeFilter.entry("arkaa-patient-service", scope, "GET", null, "error", NOW)
            .contains("route=GET (no route) status=error at="));
  }

  @Test
  void theAllowListRefusesMalformedOperations() {
    assertThrows(
        IllegalArgumentException.class,
        () -> new ServiceClientAllowList(Map.of("arkaa-patient-service", Set.of("generate"))));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            new ServiceClientAllowList(
                Map.of("arkaa-patient-service", Set.of("SA.TENANT.CREATE"))));
    assertEquals(
        Set.of("DOC.DOCUMENT.GENERATE"),
        ServiceClientAllowList.parse(Map.of("arkaa-patient-service", "DOC.DOCUMENT.GENERATE"))
            .operations("arkaa-patient-service"));
  }
}
