package com.arkaa.patient.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.patient.application.RegistrationExport.Scope;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RegistrationExportTest {
  private final Scope scope = new Scope(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

  @Test
  void export_refusesUnconfirmedPermissionBeforeReading() {
    var export =
        new RegistrationExport(
            request -> false,
            (request, cursor, limit) -> {
              throw new AssertionError("Read must be denied");
            },
            (request, count) -> {
              throw new AssertionError("Nothing was read");
            });

    assertThrows(SecurityException.class, () -> export.export(scope, null, 10));
  }

  @Test
  void export_auditsTheScopedReadBeforeReturningThePage() {
    var calls = new ArrayList<String>();
    var page =
        new RegistrationExport.Page(
            List.of(new RegistrationExport.Demographic("Fixture", null, null, null, "OTHER")),
            null);
    var export =
        new RegistrationExport(
            request -> request.equals(scope),
            (request, cursor, limit) -> {
              assertEquals(scope, request);
              assertEquals(10, limit);
              calls.add("read");
              return page;
            },
            (request, count) -> {
              assertEquals(scope, request);
              assertEquals(1, count);
              calls.add("audit");
            });

    assertEquals(page, export.export(scope, null, 10));
    assertEquals(List.of("read", "audit"), calls);
  }

  @Test
  void export_auditFailurePreventsDisclosure() {
    var export =
        new RegistrationExport(
            request -> true,
            (request, cursor, limit) -> new RegistrationExport.Page(List.of(), null),
            (request, count) -> {
              throw new IllegalStateException("Audit unavailable");
            });

    assertThrows(IllegalStateException.class, () -> export.export(scope, null, 10));
    assertThrows(IllegalArgumentException.class, () -> export.export(scope, null, 101));
  }
}
