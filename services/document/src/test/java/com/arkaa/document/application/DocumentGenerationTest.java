package com.arkaa.document.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.arkaa.document.application.DocumentGeneration.InvalidRequest;
import com.arkaa.document.application.DocumentGeneration.Request;
import com.arkaa.document.application.DocumentService.Generated;
import com.arkaa.document.application.DocumentService.Snapshot;
import com.arkaa.kernel.domain.FacilityContext;
import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.security.RequestDataScope;
import com.arkaa.platform.security.RequestDataScope.Scope;
import java.net.URI;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.security.access.AccessDeniedException;

class DocumentGenerationTest {
  private final DocumentService documents = mock(DocumentService.class);
  private final DocumentGeneration generation = new DocumentGeneration(documents);
  private final UUID facility = UUID.randomUUID();

  private RequestDataScope user(Map<String, Scope> grants) {
    return new RequestDataScope(
        new TenantContext(UUID.randomUUID()),
        new FacilityContext(facility),
        UUID.randomUUID(),
        null,
        grants);
  }

  private static Request request(String template, Map<String, String> fields) {
    return new Request(
        template,
        "en",
        "PATIENT",
        UUID.randomUUID(),
        UUID.randomUUID(),
        "UH-0001",
        "Demo Hospital",
        fields);
  }

  @Test
  void rendersFromTheSelectedFacilityTemplateOnly() {
    var generated = new Generated(UUID.randomUUID(), "code", URI.create("https://files.test/x"));
    when(documents.generate(any(), eq("PATIENT_CARD"), eq("en"), eq(facility), any()))
        .thenReturn(generated);
    var result =
        generation.generate(
            user(Map.of(DocumentGeneration.PERMISSION, Scope.FACILITY)),
            UUID.randomUUID(),
            request("PATIENT_CARD", Map.of("aadhaar", "XXXX XXXX 1234")));
    assertEquals(generated, result);
    var snapshot = ArgumentCaptor.forClass(Snapshot.class);
    verify(documents)
        .generate(any(), eq("PATIENT_CARD"), eq("en"), eq(facility), snapshot.capture());
    assertEquals("UH-0001", snapshot.getValue().number());
    assertEquals("Demo Hospital", snapshot.getValue().hospital());
    assertEquals(Map.of("aadhaar", "XXXX XXXX 1234"), snapshot.getValue().fields());
  }

  @Test
  void refusesWithoutTheGenerationPermissionAtFacilityOrTenantScope() {
    var body = request("PATIENT_CARD", Map.of());
    List<Map<String, Scope>> refused =
        List.of(
            Map.of(),
            Map.of(DocumentGeneration.PERMISSION, Scope.OWN),
            Map.of(DocumentGeneration.PERMISSION, Scope.DEPARTMENT),
            Map.of("PAT.CARD.PRINT", Scope.TENANT));
    for (var grants : refused) {
      assertThrows(
          AccessDeniedException.class,
          () -> generation.generate(user(grants), UUID.randomUUID(), body));
    }
    verifyNoInteractions(documents);
  }

  @Test
  void refusesUnmaskedAadhaarOrAbhaNumbersBeforeRendering() {
    var u = user(Map.of(DocumentGeneration.PERMISSION, Scope.TENANT));
    List<Map<String, String>> unmasked =
        List.of(
            Map.of("aadhaar", "2345 6789 0123"),
            Map.of("aadhaar", "234567890123"),
            Map.of("guardianAadhaar", "2345-6789-0123"),
            Map.of("abha", "91-1234-5678-9012"),
            Map.of("ABHA_NUMBER", "91123456789012"));
    for (var fields : unmasked) {
      assertThrows(
          InvalidRequest.class,
          () -> generation.generate(u, UUID.randomUUID(), request("PATIENT_REG_SLIP", fields)));
    }
    verifyNoInteractions(documents);
  }

  @Test
  void acceptsMaskedAadhaarAndAbhaAndLongNumbersInOtherFields() {
    var u = user(Map.of(DocumentGeneration.PERMISSION, Scope.TENANT));
    var generated = new Generated(UUID.randomUUID(), "code", URI.create("https://files.test/x"));
    when(documents.generate(any(), eq("PATIENT_REG_SLIP"), eq("en"), eq(facility), any()))
        .thenReturn(generated);
    var fields = new HashMap<String, String>();
    fields.put("aadhaar", "XXXX XXXX 0123");
    fields.put("abha", "XX-XXXX-XXXX-9012");
    fields.put("mobile", "+91 98765 43210");
    assertEquals(
        generated, generation.generate(u, UUID.randomUUID(), request("PATIENT_REG_SLIP", fields)));
  }

  @Test
  void refusesInvalidRequestsBeforeRendering() {
    var u = user(Map.of(DocumentGeneration.PERMISSION, Scope.TENANT));
    var card = request("PATIENT_CARD", Map.of());
    assertThrows(InvalidRequest.class, () -> generation.generate(u, null, card));
    assertThrows(InvalidRequest.class, () -> generation.generate(u, UUID.randomUUID(), null));
    assertThrows(
        InvalidRequest.class,
        () -> generation.generate(u, UUID.randomUUID(), request("patient_card", Map.of())));
    assertThrows(
        InvalidRequest.class,
        () -> generation.generate(u, UUID.randomUUID(), request("PATIENT_CARD", null)));
    assertThrows(
        InvalidRequest.class,
        () ->
            generation.generate(
                u, UUID.randomUUID(), request("PATIENT_CARD", Map.of("name", "x".repeat(501)))));
    assertThrows(
        InvalidRequest.class,
        () ->
            generation.generate(
                u, UUID.randomUUID(), request("PATIENT_CARD", Map.of("bad name", "x"))));
    var many = new HashMap<String, String>();
    for (int i = 0; i < 51; i++) {
      many.put("f" + i, "x");
    }
    assertThrows(
        InvalidRequest.class,
        () -> generation.generate(u, UUID.randomUUID(), request("PATIENT_CARD", many)));
    assertThrows(
        InvalidRequest.class,
        () ->
            generation.generate(
                u,
                UUID.randomUUID(),
                new Request(
                    "PATIENT_CARD",
                    "en",
                    "PATIENT",
                    UUID.randomUUID(),
                    null,
                    " ",
                    "Demo",
                    Map.of())));
    verifyNoInteractions(documents);
  }
}
