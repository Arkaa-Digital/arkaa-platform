package com.arkaa.auth.adapter.in.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.arkaa.auth.application.EffectivePermissions;
import com.arkaa.auth.application.EffectivePermissions.IdentityUnavailable;
import com.arkaa.auth.application.TenantAdministration;
import com.arkaa.auth.application.UserDirectory;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class UserDirectoryControllerTest {
  private static final UUID TENANT = new UUID(0, 1);
  private static final UUID OTHER_TENANT = new UUID(0, 2);
  private static final UUID FACILITY = new UUID(0, 3);
  private static final UUID ADMIN = new UUID(0, 4);
  private static final UUID KAVYA = new UUID(0, 5);
  private static final UUID OTHER_USER = new UUID(0, 6);
  private static final UUID NEW_USER = new UUID(0, 7);

  private final Map<UUID, Map<UUID, UserDirectory.Account>> directory = new HashMap<>();
  private final List<String> applied = new ArrayList<>();
  private final List<String> audited = new ArrayList<>();
  private Set<String> granted = Set.of(TenantAdministration.READ, TenantAdministration.MANAGE);
  private boolean unavailable;
  private RuntimeException applyFailure;

  private final UserDirectoryController api =
      new UserDirectoryController(
          new UserDirectory(
              new UserDirectory.Accounts() {
                @Override
                public List<UserDirectory.Account> all(UUID tenant) {
                  failIfUnavailable();
                  return List.copyOf(directory.getOrDefault(tenant, Map.of()).values());
                }

                @Override
                public boolean locked(UUID tenant, UUID id) {
                  failIfUnavailable();
                  return find(tenant, id).map(UserDirectory.Account::locked).orElse(false);
                }

                @Override
                public Optional<UserDirectory.Account> find(UUID tenant, UUID id) {
                  failIfUnavailable();
                  return Optional.ofNullable(directory.getOrDefault(tenant, Map.of()).get(id));
                }

                @Override
                public void apply(UUID tenant, UUID id, UserDirectory.Action action) {
                  if (applyFailure != null) {
                    throw applyFailure;
                  }
                  applied.add(action + " " + id);
                }

                @Override
                public UUID create(UUID tenant, UserDirectory.NewUser user) {
                  failIfUnavailable();
                  if ("kavya".equals(user.username())) {
                    throw new UserDirectory.UserExists();
                  }
                  applied.add("CREATE " + user.username());
                  return NEW_USER;
                }
              },
              (tenant, actor, user, action, outcome, request) ->
                  audited.add(action + " " + user + " " + outcome)),
          new TenantAdministration(
              (tenant, user) -> TENANT.equals(tenant) ? List.of(FACILITY) : List.of(),
              new EffectivePermissions(
                  (tenant, facility, user) ->
                      Optional.of(
                          new EffectivePermissions.Account(
                              true,
                              List.of(new EffectivePermissions.Grant(facility, true, granted)))),
                  (tenant, user) -> true)),
          (tenant, user) -> KAVYA.equals(user) ? List.of(FACILITY) : List.of(),
          (tenant, facility, user) -> List.of("NURSE", "FRONT_OFFICE"));

  UserDirectoryControllerTest() {
    directory.put(
        TENANT,
        new HashMap<>(
            Map.of(
                KAVYA,
                new UserDirectory.Account(
                    KAVYA,
                    "Kavya Iyer",
                    "kavya",
                    "kavya@citycare.example",
                    "9876543210",
                    true,
                    true),
                ADMIN,
                new UserDirectory.Account(
                    ADMIN, "Asha Sharma", "asha", "asha@citycare.example", null, true, false))));
    directory.put(
        OTHER_TENANT,
        Map.of(
            OTHER_USER,
            new UserDirectory.Account(
                OTHER_USER, "Other Person", "other", "other@else.example", null, true, false)));
  }

  @AfterEach
  void clearSession() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void routesUseTheSignedSessionAndNeverReturnCredentialsOrMobile() throws Exception {
    MockMvc http =
        MockMvcBuilders.standaloneSetup(api)
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
            .build();
    SecurityContextHolder.getContext()
        .setAuthentication(new JwtAuthenticationToken(session(TENANT)));

    http.perform(get("/api/v1/identity/users").param("q", "kav"))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString("\"username\":\"kavya\"")))
        .andExpect(content().string(containsString("\"locked\":true")))
        .andExpect(content().string(containsString("\"roles\":[\"FRONT_OFFICE\",\"NURSE\"]")))
        .andExpect(content().string(not(containsString("9876543210"))))
        .andExpect(content().string(not(containsString("password"))))
        .andExpect(content().string(not(containsString("Other Person"))));
    http.perform(post("/api/v1/identity/users/" + KAVYA + "/unlock"))
        .andExpect(status().isNoContent());
    http.perform(get("/api/v1/identity/users/" + OTHER_USER)).andExpect(status().isNotFound());

    SecurityContextHolder.clearContext();
    http.perform(get("/api/v1/identity/users")).andExpect(status().isForbidden());
    assertEquals(List.of("UNLOCK " + KAVYA), applied);
  }

  @Test
  void listIsPagedSortedByNameAndOnlyForTheTenant() {
    var response = api.list(session(TENANT), null, null, "0", "1");

    assertEquals(200, response.getStatusCode().value());
    assertTrue(response.getHeaders().getCacheControl().contains("no-store"));
    var page = (UserDirectoryController.PageBody) response.getBody();
    assertEquals(2, page.total());
    assertEquals(List.of("Asha Sharma"), page.items().stream().map(u -> u.name()).toList());
    assertEquals(List.of(), page.items().get(0).facilityIds());
    assertNull(page.items().get(0).mobile());
  }

  @Test
  void anExportIdThatIsMalformedOrNotConfirmedAnswers403WithNoRows() {
    var malformed = api.list(session(TENANT), null, null, null, null, "not-an-id");
    var unconfirmed =
        api.list(session(TENANT), null, null, null, null, UUID.randomUUID().toString());

    assertEquals(403, malformed.getStatusCode().value());
    assertEquals(403, unconfirmed.getStatusCode().value());
    assertTrue(!(unconfirmed.getBody() instanceof UserDirectoryController.PageBody));
  }

  @Test
  void anExportIdWithoutAValidFacilityAnswers403WithNoRows() {
    var export = UUID.randomUUID().toString();
    var missing = api.list(session(TENANT), null, null, null, null, export, null);
    var malformed = api.list(session(TENANT), null, null, null, null, export, "not-a-facility");

    assertEquals(403, missing.getStatusCode().value());
    assertEquals(403, malformed.getStatusCode().value());
    assertTrue(!(missing.getBody() instanceof UserDirectoryController.PageBody));
    assertTrue(!(malformed.getBody() instanceof UserDirectoryController.PageBody));
  }

  @Test
  void listAndReadNeedTenantWideReadWhichManageDoesNotImply() {
    granted = Set.of(TenantAdministration.MANAGE);

    assertEquals(403, api.list(session(TENANT), null, null, null, null).getStatusCode().value());
    assertEquals(403, api.read(session(TENANT), KAVYA.toString()).getStatusCode().value());
    assertEquals(403, api.list(null, null, null, null, null).getStatusCode().value());
  }

  @Test
  void actionsNeedTenantWideManageWhichReadDoesNotImply() {
    granted = Set.of(TenantAdministration.READ);

    assertEquals(403, api.disable(session(TENANT), KAVYA.toString()).getStatusCode().value());
    assertEquals(403, api.enable(session(TENANT), KAVYA.toString()).getStatusCode().value());
    assertEquals(403, api.passwordReset(session(TENANT), KAVYA.toString()).getStatusCode().value());
    assertEquals(403, api.unlock(session(TENANT), KAVYA.toString()).getStatusCode().value());
    assertTrue(applied.isEmpty());
    assertTrue(audited.isEmpty());
  }

  @Test
  void everyActionIsAuditedAndApplied() {
    assertEquals(204, api.passwordReset(session(TENANT), KAVYA.toString()).getStatusCode().value());
    assertEquals(204, api.enable(session(TENANT), KAVYA.toString()).getStatusCode().value());
    assertEquals(204, api.disable(session(TENANT), KAVYA.toString()).getStatusCode().value());
    assertEquals(204, api.unlock(session(TENANT), KAVYA.toString()).getStatusCode().value());

    assertEquals(
        List.of(
            "PASSWORD_RESET " + KAVYA, "ENABLE " + KAVYA, "DISABLE " + KAVYA, "UNLOCK " + KAVYA),
        applied);
    assertEquals(4, audited.size());
  }

  @Test
  void userOfAnotherTenantOrMalformedIdAnswersNotFound() {
    assertEquals(404, api.read(session(TENANT), OTHER_USER.toString()).getStatusCode().value());
    assertEquals(404, api.disable(session(TENANT), OTHER_USER.toString()).getStatusCode().value());
    assertEquals(404, api.read(session(TENANT), "not-a-user").getStatusCode().value());
    assertEquals(404, api.unlock(session(TENANT), "not-a-user").getStatusCode().value());
    assertTrue(applied.isEmpty());
    assertTrue(audited.isEmpty());
  }

  @Test
  void readReturnsTheUserWithFacilitiesAndRoles() {
    var response = api.read(session(TENANT), KAVYA.toString());

    assertEquals(200, response.getStatusCode().value());
    var user = (UserDirectoryController.UserBody) response.getBody();
    assertEquals(List.of(FACILITY), user.facilityIds());
    assertEquals(List.of("FRONT_OFFICE", "NURSE"), user.roles());
    assertNull(user.mobile());
  }

  @Test
  void administratorCannotDisableTheirOwnAccount() {
    var response = api.disable(session(TENANT), ADMIN.toString());

    assertEquals(409, response.getStatusCode().value());
    assertEquals(
        "IDENTITY-SELF-DISABLE-REFUSED",
        ((ProblemDetail) response.getBody()).getProperties().get("code"));
    assertTrue(applied.isEmpty());
    assertTrue(audited.isEmpty());
  }

  @Test
  void unavailableDirectoryAnswers503AndChangesNothing() {
    unavailable = true;

    assertEquals(503, api.list(session(TENANT), null, null, null, null).getStatusCode().value());
    assertEquals(503, api.read(session(TENANT), KAVYA.toString()).getStatusCode().value());
    assertEquals(503, api.disable(session(TENANT), KAVYA.toString()).getStatusCode().value());
    assertTrue(applied.isEmpty());
  }

  @Test
  void invalidQueryIsRefused() {
    assertEquals(422, api.list(session(TENANT), "k", null, null, null).getStatusCode().value());
    assertEquals(
        422, api.list(session(TENANT), null, "archived", null, null).getStatusCode().value());
    assertEquals(422, api.list(session(TENANT), null, null, "x", null).getStatusCode().value());
    assertEquals(422, api.list(session(TENANT), null, null, "0", "51").getStatusCode().value());
  }

  @Test
  void createAddsAUserWithoutAccessAndSendsTheSetPasswordMail() {
    var response =
        api.create(
            session(TENANT),
            new UserDirectoryController.NewUserBody(
                "Ravi Shah", "ravi", "ravi@citycare.example", null, List.of(), List.of()));

    assertEquals(201, response.getStatusCode().value());
    assertEquals(
        "/api/v1/identity/users/" + NEW_USER, response.getHeaders().getLocation().toString());
    var user = (UserDirectoryController.UserBody) response.getBody();
    assertEquals("ravi", user.username());
    assertEquals(List.of(), user.facilityIds());
    assertEquals(
        List.of("CREATE ravi", "ENABLE " + NEW_USER, "PASSWORD_RESET " + NEW_USER), applied);
    assertEquals(4, audited.size());
    assertTrue(audited.get(0).matches("CREATE [0-9a-f-]{36} REQUESTED"));
    assertFalse(audited.get(0).contains(NEW_USER.toString()));
    assertEquals(
        List.of(
            "CREATE " + NEW_USER + " DONE",
            "ENABLE " + NEW_USER + " REQUESTED",
            "PASSWORD_RESET " + NEW_USER + " REQUESTED"),
        audited.subList(1, 4));
  }

  @Test
  void createIsRefusedWithoutManageWithAccessMobileInvalidDetailsOrADuplicate() {
    var plain =
        new UserDirectoryController.NewUserBody(
            "Ravi Shah", "ravi", "ravi@citycare.example", null, List.of(), List.of());
    granted = Set.of(TenantAdministration.READ);
    assertEquals(403, api.create(session(TENANT), plain).getStatusCode().value());

    granted = Set.of(TenantAdministration.READ, TenantAdministration.MANAGE);
    assertEquals(
        422,
        api.create(
                session(TENANT),
                new UserDirectoryController.NewUserBody(
                    "Ravi", "ravi", "ravi@citycare.example", null, List.of(FACILITY), List.of()))
            .getStatusCode()
            .value());
    assertEquals(
        422,
        api.create(
                session(TENANT),
                new UserDirectoryController.NewUserBody(
                    "Ravi", "ravi", "ravi@citycare.example", null, List.of(), List.of("NURSE")))
            .getStatusCode()
            .value());
    assertEquals(
        422,
        api.create(
                session(TENANT),
                new UserDirectoryController.NewUserBody(
                    "Ravi", "ravi", "ravi@citycare.example", "9876543210", List.of(), List.of()))
            .getStatusCode()
            .value());
    assertEquals(
        422,
        api.create(
                session(TENANT),
                new UserDirectoryController.NewUserBody(
                    "Ravi", "R", "ravi@citycare.example", null, List.of(), List.of()))
            .getStatusCode()
            .value());
    assertEquals(422, api.create(session(TENANT), null).getStatusCode().value());
    assertEquals(
        409,
        api.create(
                session(TENANT),
                new UserDirectoryController.NewUserBody(
                    "Kavya", "kavya", "k@citycare.example", null, List.of(), List.of()))
            .getStatusCode()
            .value());
    unavailable = true;
    assertEquals(503, api.create(session(TENANT), plain).getStatusCode().value());
    assertTrue(applied.isEmpty());
    // Refusals before the directory call leave no row; the duplicate (409) and the unavailable
    // directory (503) each leave the request and its failure.
    assertEquals(4, audited.size());
    for (int i = 0; i < 4; i += 2) {
      var request = audited.get(i).split(" ")[1];
      assertEquals("CREATE " + request + " REQUESTED", audited.get(i));
      assertEquals("CREATE " + request + " FAILED", audited.get(i + 1));
    }
  }

  @Test
  void disableWhoseSessionsCannotBeEndedAnswersADistinctProblem() {
    applyFailure = new UserDirectory.SessionsNotEnded();

    var response = api.disable(session(TENANT), KAVYA.toString());

    assertEquals(503, response.getStatusCode().value());
    assertEquals(
        "IDENTITY-SESSIONS-NOT-ENDED",
        ((ProblemDetail) response.getBody()).getProperties().get("code"));
    assertEquals(
        List.of("DISABLE " + KAVYA + " REQUESTED", "DISABLE " + KAVYA + " INCOMPLETE"), audited);
  }

  private void failIfUnavailable() {
    if (unavailable) {
      throw new IdentityUnavailable();
    }
  }

  private static Jwt session(UUID tenant) {
    return Jwt.withTokenValue("fixture")
        .header("alg", "RS256")
        .subject(ADMIN.toString())
        .claim("tenant_id", tenant.toString())
        .build();
  }
}
