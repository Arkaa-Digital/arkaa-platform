package com.arkaa.auth.adapter.in.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.arkaa.auth.application.EffectivePermissions;
import com.arkaa.auth.application.IdentityProviders;
import com.arkaa.auth.application.TenantAdministration;
import com.arkaa.auth.domain.ClientSecret;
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
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class IdentityProvidersControllerTest {
  private static final String SECRET = "provider-secret-never-returned";
  private static final UUID TENANT = new UUID(0, 1);
  private static final UUID OTHER_TENANT = new UUID(0, 2);
  private static final UUID FACILITY = new UUID(0, 3);
  private static final UUID ADMIN = new UUID(0, 4);
  private static final String INPUT =
      """
      {"displayName":"Staff account","type":"OIDC","issuer":"https://login.example.org/t",
       "clientId":"arkaa","clientSecret":"%s","allowedDomains":["example.org"]}
      """
          .formatted(SECRET);

  private final Map<String, IdentityProviders.Provider> rows = new HashMap<>();
  private final Map<String, String> vault = new HashMap<>();
  private final List<String> audit = new ArrayList<>();
  private Set<String> granted = Set.of(TenantAdministration.READ, TenantAdministration.MANAGE);
  private boolean discoveryWorks = true;

  private final MockMvc http =
      MockMvcBuilders.standaloneSetup(
              new IdentityProvidersController(
                  new IdentityProviders(
                      new Store(),
                      new IdentityProviders.SecretVault() {
                        @Override
                        public void keep(
                            UUID tenant, UUID actor, UUID provider, ClientSecret secret) {
                          vault.put(tenant + "/" + provider, secret.reveal());
                        }

                        @Override
                        public void discard(UUID tenant, UUID provider) {
                          vault.remove(tenant + "/" + provider);
                        }
                      },
                      issuer -> discoveryWorks,
                      tenant -> SignInOptions.Settings.defaults()),
                  new TenantAdministration(
                      (tenant, user) -> TENANT.equals(tenant) ? List.of(FACILITY) : List.of(),
                      new EffectivePermissions(
                          (tenant, facility, user) ->
                              Optional.of(
                                  new EffectivePermissions.Account(
                                      true,
                                      List.of(
                                          new EffectivePermissions.Grant(
                                              facility, true, granted)))),
                          (tenant, user) -> true))))
          .setCustomArgumentResolvers(new AuthenticationPrincipalArgumentResolver())
          .build();

  @AfterEach
  void clearSession() {
    SecurityContextHolder.clearContext();
  }

  @Test
  void providerLifecycleNeverReturnsOrAuditsTheSecret() throws Exception {
    signIn(TENANT);
    var created =
        http.perform(
                post("/api/v1/identity/providers")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(INPUT))
            .andExpect(status().isCreated())
            .andExpect(content().string(containsString("\"clientSecretSet\":true")))
            .andExpect(content().string(containsString("\"enabled\":false")))
            .andExpect(content().string(not(containsString(SECRET))))
            .andReturn()
            .getResponse()
            .getContentAsString();
    var id = rows.values().iterator().next().id();
    assertTrue(created.contains(id.toString()));

    http.perform(post("/api/v1/identity/providers/{id}/enable", id))
        .andExpect(status().is(422))
        .andExpect(content().string(containsString("IDENTITY-PROVIDER-NOT-TESTED")));

    discoveryWorks = false;
    http.perform(post("/api/v1/identity/providers/{id}/test", id))
        .andExpect(status().is(422))
        .andExpect(content().string(containsString("IDENTITY-PROVIDER-REFUSED")));

    discoveryWorks = true;
    http.perform(post("/api/v1/identity/providers/{id}/test", id))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString("\"tested\":true")));
    http.perform(post("/api/v1/identity/providers/{id}/enable", id))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString("\"enabled\":true")));
    http.perform(
            put("/api/v1/identity/providers/{id}", id)
                .contentType(MediaType.APPLICATION_JSON)
                .content(INPUT.replace("Staff account", "Staff sign-in")))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString("\"displayName\":\"Staff sign-in\"")))
        .andExpect(content().string(containsString("\"tested\":false")))
        .andExpect(content().string(not(containsString(SECRET))));
    http.perform(post("/api/v1/identity/providers/{id}/disable", id))
        .andExpect(status().isOk())
        .andExpect(content().string(containsString("\"enabled\":false")));
    http.perform(get("/api/v1/identity/providers"))
        .andExpect(status().isOk())
        .andExpect(content().string(not(containsString(SECRET))));
    http.perform(delete("/api/v1/identity/providers/{id}", id)).andExpect(status().isNoContent());

    assertTrue(rows.isEmpty());
    assertTrue(vault.isEmpty());
    assertTrue(audit.stream().noneMatch(line -> line.contains(SECRET)));
    assertEquals("PROVIDER_DELETED", audit.getLast().split("\\|")[0]);
  }

  @Test
  void anotherTenantOrMissingPermissionCannotSeeOrChangeProviders() throws Exception {
    signIn(TENANT);
    http.perform(
            post("/api/v1/identity/providers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(INPUT))
        .andExpect(status().isCreated());
    var id = rows.values().iterator().next().id();
    int audited = audit.size();

    signIn(OTHER_TENANT);
    http.perform(get("/api/v1/identity/providers")).andExpect(status().isForbidden());
    http.perform(post("/api/v1/identity/providers/{id}/test", id))
        .andExpect(status().isForbidden());

    signIn(TENANT);
    granted = Set.of(TenantAdministration.READ);
    http.perform(get("/api/v1/identity/providers")).andExpect(status().isOk());
    http.perform(delete("/api/v1/identity/providers/{id}", id)).andExpect(status().isForbidden());
    http.perform(
            post("/api/v1/identity/providers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(INPUT))
        .andExpect(status().isForbidden());

    granted = Set.of(TenantAdministration.READ, TenantAdministration.MANAGE);
    http.perform(post("/api/v1/identity/providers/{id}/enable", UUID.randomUUID()))
        .andExpect(status().isNotFound());

    SecurityContextHolder.clearContext();
    http.perform(get("/api/v1/identity/providers")).andExpect(status().isForbidden());
    assertEquals(audited, audit.size());
    assertEquals(1, rows.size());
  }

  @Test
  void invalidProviderIsRefusedAndNothingIsStored() throws Exception {
    signIn(TENANT);
    http.perform(
            post("/api/v1/identity/providers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(INPUT.replace("https://", "http://")))
        .andExpect(status().is(422));
    http.perform(
            post("/api/v1/identity/providers")
                .contentType(MediaType.APPLICATION_JSON)
                .content(INPUT.replace("\"clientSecret\":\"" + SECRET + "\",", "")))
        .andExpect(status().is(422));
    assertTrue(rows.isEmpty());
    assertTrue(vault.isEmpty());
    assertTrue(audit.isEmpty());
  }

  private static void signIn(UUID tenant) {
    var jwt =
        Jwt.withTokenValue("fixture")
            .header("alg", "RS256")
            .subject(ADMIN.toString())
            .claim("tenant_id", tenant.toString())
            .build();
    SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
  }

  private final class Store implements IdentityProviders.Store {
    @Override
    public List<IdentityProviders.Provider> list(UUID tenant) {
      var found = new ArrayList<IdentityProviders.Provider>();
      for (var row : rows.entrySet()) {
        if (row.getKey().startsWith(tenant + "/")) {
          found.add(row.getValue());
        }
      }
      return List.copyOf(found);
    }

    @Override
    public Optional<IdentityProviders.Provider> find(UUID tenant, UUID id) {
      return Optional.ofNullable(rows.get(tenant + "/" + id));
    }

    @Override
    public void save(UUID tenant, UUID actor, String action, IdentityProviders.Provider provider) {
      rows.put(tenant + "/" + provider.id(), provider);
      audit.add(action + "|" + tenant + "|" + actor + "|" + provider);
    }

    @Override
    public void discard(UUID tenant, UUID actor, UUID id) {
      if (rows.remove(tenant + "/" + id) != null) {
        audit.add("PROVIDER_DELETED|" + tenant + "|" + actor);
      }
    }
  }
}
