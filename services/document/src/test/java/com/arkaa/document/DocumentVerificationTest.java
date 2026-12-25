package com.arkaa.document;

import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.arkaa.document.adapter.DocumentConfiguration;
import com.arkaa.document.adapter.DocumentStore;
import com.arkaa.document.adapter.DocumentStore.Verification;
import com.arkaa.document.application.DocumentService.PdfStorage;
import java.time.OffsetDateTime;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

@SpringBootTest(
    classes = DocumentVerificationTest.Runtime.class,
    properties = "arkaa.document.verification-origin=https://example.test")
@AutoConfigureMockMvc
class DocumentVerificationTest {
  private static final String PATH = "/api/document/v1/verifications/";
  @Autowired private MockMvc mvc;
  @MockitoBean private DocumentStore store;
  @MockitoBean private PdfStorage storage;
  @MockitoBean private PlatformTransactionManager manager;

  @Test
  void publicVerificationReturnsOnlyApprovedFields() throws Exception {
    String code = "abcdefghijklmnopqrst";
    when(store.verify(code))
        .thenReturn(
            new Verification(
                "Valid",
                "CARD",
                "CARD-001",
                "Demo Hospital",
                OffsetDateTime.parse("2026-12-07T10:00:00Z")));
    mvc.perform(get(PATH + code))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.documentNumber").doesNotExist())
        .andExpect(jsonPath("$.documentType").doesNotExist())
        .andExpect(jsonPath("$.hospital").value("Demo Hospital"))
        .andExpect(jsonPath("$.fileId").doesNotExist())
        .andExpect(jsonPath("$.patientId").doesNotExist());
    mvc.perform(get(PATH + "bcdefghijklmnopqrstu")).andExpect(status().isNotFound());
    mvc.perform(get(PATH + "invalid")).andExpect(status().isNotFound());
  }

  @Test
  void otherMethodsAndPathsRemainProtected() throws Exception {
    mvc.perform(post(PATH + "abcdefghijklmnopqrst")).andExpect(status().isForbidden());
    mvc.perform(get("/api/document/v1/templates")).andExpect(status().isForbidden());
  }

  @SpringBootConfiguration
  @EnableWebMvc
  @EnableWebSecurity
  @Import(DocumentConfiguration.class)
  static class Runtime {
    @Bean
    @Order(1)
    SecurityFilterChain privateOperations(HttpSecurity http) {
      return http.authorizeHttpRequests(requests -> requests.anyRequest().authenticated()).build();
    }
  }
}
