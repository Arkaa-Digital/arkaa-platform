package com.arkaa.compact.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashSet;
import java.util.List;
import org.junit.jupiter.api.Test;

/** CORE-049: the compact runtime wires the export id check over internal HTTPS only. */
class CompactExportCheckTest {
  @Test
  void servicesStartInEnumOrderSoAuditPrecedesAuthAndDocumentPrecedesPatient() {
    var manifest =
        new CompactManifest(
            new LinkedHashSet<>(
                List.of(
                    CompactManifest.Service.PATIENT,
                    CompactManifest.Service.DOCUMENT,
                    CompactManifest.Service.AUTH,
                    CompactManifest.Service.AUDIT)));
    assertEquals(
        List.of(
            CompactManifest.Service.AUDIT,
            CompactManifest.Service.AUTH,
            CompactManifest.Service.DOCUMENT,
            CompactManifest.Service.PATIENT),
        List.copyOf(manifest.services()));
  }

  @Test
  void auditServiceAllowsOnlyThePatientOrganisationAndAuthServicesToCheckExports() {
    assertEquals(
        List.of(
            "--arkaa.security.service-clients.arkaa-patient-service=AUD.EXPORT.CHECK",
            "--arkaa.security.service-clients.arkaa-organisation-service=AUD.EXPORT.CHECK",
            "--arkaa.security.service-clients.arkaa-auth-service=AUD.EXPORT.CHECK"),
        CompactRuntime.serviceClients(CompactManifest.Service.AUDIT));
  }

  @Test
  void otherServicesAllowNoServiceClientsHere() {
    for (var service : CompactManifest.Service.values()) {
      if (service != CompactManifest.Service.AUDIT) {
        assertEquals(List.of(), CompactRuntime.serviceClients(service), service.name());
      }
    }
  }

  @Test
  void patientServiceChecksExportsWithTheInternalAuditServiceOverHttps() {
    assertEquals(
        List.of(
            "--arkaa.patient.audit-service.url=https://127.0.0.1:8443",
            "--arkaa.patient.audit-service.ssl-bundle=compact-internal-trust"),
        CompactRuntime.exportCheck("patient", "", "https://127.0.0.1:8443"));
  }

  @Test
  void organisationServiceChecksExportsWithTheInternalAuditServiceOverHttps() {
    assertEquals(
        List.of(
            "--arkaa.organisation.audit-service.url=https://127.0.0.1:8443",
            "--arkaa.organisation.audit-service.ssl-bundle=compact-internal-trust"),
        CompactRuntime.exportCheck("organisation", "", "https://127.0.0.1:8443"));
  }

  @Test
  void authServiceChecksExportsWithTheInternalAuditServiceOverHttps() {
    assertEquals(
        List.of(
            "--arkaa.auth.audit-service.url=https://127.0.0.1:8443",
            "--arkaa.auth.audit-service.ssl-bundle=compact-internal-trust"),
        CompactRuntime.exportCheck("auth", "", "https://127.0.0.1:8443"));
    assertEquals(List.of(), CompactRuntime.exportCheck("auth", "", "http://127.0.0.1:8080"));
  }

  @Test
  void aConfiguredAuditAddressIsKept() {
    assertEquals(
        List.of(),
        CompactRuntime.exportCheck(
            "organisation", "https://audit.example", "https://127.0.0.1:8443"));
  }

  @Test
  void withoutInternalHttpsOrAnAuditServiceExportIdsStayRefused() {
    assertEquals(List.of(), CompactRuntime.exportCheck("organisation", "", null));
    assertEquals(List.of(), CompactRuntime.exportCheck("patient", "", "http://127.0.0.1:8080"));
  }
}
