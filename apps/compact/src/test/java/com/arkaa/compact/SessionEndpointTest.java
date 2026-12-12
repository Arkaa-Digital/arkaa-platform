package com.arkaa.compact;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(
    properties = {
      "arkaa.session.preview-user=0190a010-0000-7000-8000-000000000001",
      "arkaa.session.preview-disabled-user=0190a010-0000-7000-8000-000000000002"
    })
@AutoConfigureMockMvc
class SessionEndpointTest {
  private static final String TENANT = "00000000-0000-4000-8000-000000000001";
  private static final String OTHER = "00000000-0000-4000-8000-000000000002";
  private static final String ACTOR = "0190a010-0000-7000-8000-000000000001";
  @Autowired private MockMvc mvc;
  @MockitoBean private JwtDecoder decoder;

  @BeforeEach
  void claims() {
    token("allowed", TENANT, ACTOR);
    token("disabled", TENANT, "0190a010-0000-7000-8000-000000000002");
    token("other", OTHER, ACTOR);
    token("unknown", TENANT, "0190a010-0000-7000-8000-000000000003");
  }

  @Test
  void returnsCurrentSessionWithoutFacilitySelection() throws Exception {
    mvc.perform(get("/api/v1/me").header("Authorization", "Bearer allowed"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.user.id").value(ACTOR))
        .andExpect(jsonPath("$.user.displayName").value("Demo Administrator"))
        .andExpect(jsonPath("$.tenant.id").value(TENANT))
        .andExpect(jsonPath("$.facilities[0].name").value("Demo Hospital"))
        .andExpect(jsonPath("$.permissions[0]").value("TEN.ORG.VIEW"))
        .andExpect(jsonPath("$.licensedModules[0]").value("TEN"));
  }

  @Test
  void requiresAuthenticationAndDeniesDisabledOrUnknownAccounts() throws Exception {
    mvc.perform(get("/api/v1/me"))
        .andExpect(status().isUnauthorized())
        .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
        .andExpect(jsonPath("$.code").value("SESSION-AUTHENTICATION-REQUIRED"));
    for (var token : new String[] {"disabled", "unknown"}) {
      mvc.perform(get("/api/v1/me").header("Authorization", "Bearer " + token))
          .andExpect(status().isForbidden())
          .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
          .andExpect(jsonPath("$.code").value("SESSION-ACCESS-DENIED"));
    }
  }

  @Test
  void cannotSelectAnotherTenantWithAHeader() throws Exception {
    mvc.perform(
            get("/api/v1/me").header("Authorization", "Bearer other").header("X-Tenant-Id", TENANT))
        .andExpect(status().isForbidden());
  }

  private void token(String token, String tenant, String subject) {
    when(decoder.decode(token))
        .thenReturn(
            Jwt.withTokenValue(token)
                .header("alg", "RS256")
                .subject(subject)
                .claim("tenant_id", tenant)
                .build());
  }
}
