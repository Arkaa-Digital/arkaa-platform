package com.arkaa.compact.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Set;
import org.junit.jupiter.api.Test;

class CompactManifestTest {
  @Test
  void activatesOnlySelectedAvailableServices() {
    assertEquals(
        Set.of(
            CompactManifest.Service.AUTH,
            CompactManifest.Service.ORGANISATION,
            CompactManifest.Service.CONFIGURATION,
            CompactManifest.Service.PATIENT,
            CompactManifest.Service.DOCUMENT),
        CompactManifest.parse(
                """
                profile: compact
                runtimes:
                  - name: compact
                    modules: [TEN, CFG, MDM, PAT, DOC, IAM]
                """)
            .services());
    assertEquals(
        Set.of(CompactManifest.Service.WORKFLOW),
        CompactManifest.parse(
                """
                profile: compact
                runtimes:
                  - name: compact
                    modules: [HUB]
                """)
            .services());
  }

  @Test
  void rejectsUnknownModuleAndDuplicateRuntime() {
    assertThrows(
        IllegalArgumentException.class,
        () ->
            CompactManifest.parse(
                """
                profile: compact
                runtimes:
                  - name: compact
                    modules: [UNRECOGNISED]
                """));
    assertThrows(
        IllegalArgumentException.class,
        () ->
            CompactManifest.parse(
                """
                profile: compact
                runtimes:
                  - name: compact
                    modules: [CFG]
                  - name: compact
                    modules: [TEN]
                """));
  }
}
