package com.arkaa.auth.adapter.in.web;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.arkaa.auth.application.EffectivePermissions;
import com.arkaa.auth.application.IdentitySettings;
import com.arkaa.auth.application.TenantAdministration;
import com.arkaa.auth.domain.PasswordPolicy;
import com.arkaa.auth.domain.SignInOptions;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class IdentitySettingsControllerTest {
  private static final UUID TENANT = new UUID(0, 1);
  private static final UUID OTHER_TENANT = new UUID(0, 2);
  private static final UUID FACILITY = new UUID(0, 3);
  private static final UUID ADMIN = new UUID(0, 4);

  private final Map<UUID, IdentitySettings.Settings> stored = new HashMap<>();
  private final List<IdentitySettings.Settings> audited = new ArrayList<>();
  private Set<String> granted = Set.of(TenantAdministration.READ, TenantAdministration.MANAGE);

  private final IdentitySettingsController api =
      new IdentitySettingsController(
          new IdentitySettings(
              new IdentitySettings.Store() {
                @Override
                public Optional<IdentitySettings.Settings> find(UUID tenant) {
                  return Optional.ofNullable(stored.get(tenant));
                }

                @Override
                public List<SignInOptions.Provider> providers(UUID tenant) {
                  return List.of();
                }

                @Override
                public void save(UUID tenant, UUID actor, IdentitySettings.Settings settings) {
                  stored.put(tenant, settings);
                  audited.add(settings);
                }
              }),
          new TenantAdministration(
              (tenant, user) -> TENANT.equals(tenant) ? List.of(FACILITY) : List.of(),
              new EffectivePermissions(
                  (tenant, facility, user) ->
                      Optional.of(
                          new EffectivePermissions.Account(
                              true,
                              List.of(new EffectivePermissions.Grant(facility, true, granted)))),
                  (tenant, user) -> true)));

  @AfterEach
  void clearSession() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void settingsRoutesUseTheSignedSessionAndAuditChanges() throws Exception {
    MockMvc http =
        MockMvcBuilders.standaloneSetup(api)
            .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
            .build();
    SecurityContextHolder.getContext()
        .setAuthentication(new JwtAuthenticationToken(session(TENANT)));

    http.perform(get("/api/v1/identity/settings"))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString("\"localLoginEnabled\":true")))
        .andExpect(content().string(containsString("\"sessionIdleTimeoutMinutes\":30")));

    http.perform(
            put("/api/v1/identity/settings")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"ssoEnabled\":true,\"localLoginEnabled\":true}"))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString("\"ssoEnabled\":true")));
    assertEquals(1, audited.size());

    http.perform(
            put("/api/v1/identity/settings")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"ssoEnabled\":true,\"localLoginEnabled\":false}"))
        .andExpect(status().is(422))
        .andExpect(content().string(containsString("IDENTITY-SETTINGS-REFUSED")));
    assertEquals(1, audited.size());

    SecurityContextHolder.clearContext();
    http.perform(get("/api/v1/identity/settings")).andExpect(status().isForbidden());
  }

  @Test
  void readsDefaultsForTheSessionTenant() {
    var response = api.read(session(TENANT));

    assertEquals(200, response.getStatusCode().value());
    var body = (IdentitySettingsController.SettingsBody) response.getBody();
    assertEquals(false, body.ssoEnabled());
    assertEquals(true, body.localLoginEnabled());
    assertEquals(PasswordPolicy.defaults(), body.passwordPolicy());
    assertEquals(30, body.sessionIdleTimeoutMinutes());
    assertTrue(response.getHeaders().getCacheControl().contains("no-store"));
  }

  @Test
  void readWithoutPermissionOrFromAnotherTenantIsForbidden() {
    granted = Set.of(TenantAdministration.MANAGE);
    assertEquals(403, api.read(session(TENANT)).getStatusCode().value());

    granted = Set.of(TenantAdministration.READ);
    assertEquals(403, api.read(session(OTHER_TENANT)).getStatusCode().value());
  }

  @Test
  void updateNeedsManagePermissionAndChangesNothingWhenRefused() {
    granted = Set.of(TenantAdministration.READ);

    var response = api.update(session(TENANT), body(true, true, 30));

    assertEquals(403, response.getStatusCode().value());
    assertTrue(stored.isEmpty());
    assertTrue(audited.isEmpty());
  }

  @Test
  void acceptedUpdateIsSavedAndAuditedKeepingOmittedValues() {
    var response = api.update(session(TENANT), body(true, true, null));

    assertEquals(200, response.getStatusCode().value());
    assertEquals(true, stored.get(TENANT).signIn().ssoEnabled());
    assertEquals(30, stored.get(TENANT).sessionIdleTimeoutMinutes());
    assertEquals(1, audited.size());
  }

  @Test
  void switchingLocalLoginOffWithoutWorkingProviderIsRefused() {
    var response = api.update(session(TENANT), body(true, false, 30));

    assertEquals(422, response.getStatusCode().value());
    assertEquals(
        "IDENTITY-SETTINGS-REFUSED",
        ((ProblemDetail) response.getBody()).getProperties().get("code"));
    assertTrue(stored.isEmpty());
    assertTrue(audited.isEmpty());
  }

  @Test
  void weakerPasswordPolicyOrInvalidTimeoutIsRefused() {
    var weaker = new PasswordPolicy(12, true, true, true, false, 0, 0, 10);
    var policy = new IdentitySettingsController.SettingsBody(false, true, weaker, 30);
    assertEquals(422, api.update(session(TENANT), policy).getStatusCode().value());

    assertEquals(422, api.update(session(TENANT), body(false, true, 1)).getStatusCode().value());
    assertTrue(audited.isEmpty());
  }

  @Test
  void missingSignInFlagsOrSessionAreRefused() {
    assertEquals(400, api.update(session(TENANT), body(null, true, 30)).getStatusCode().value());
    assertEquals(403, api.read(null).getStatusCode().value());
    assertTrue(audited.isEmpty());
  }

  private static IdentitySettingsController.SettingsBody body(
      Boolean sso, Boolean local, Integer timeout) {
    return new IdentitySettingsController.SettingsBody(sso, local, null, timeout);
  }

  private static Jwt session(UUID tenant) {
    return Jwt.withTokenValue("fixture")
        .header("alg", "RS256")
        .subject(ADMIN.toString())
        .claim("tenant_id", tenant.toString())
        .build();
  }
}
