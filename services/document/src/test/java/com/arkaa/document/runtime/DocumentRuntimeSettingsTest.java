package com.arkaa.document.runtime;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.util.Properties;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class DocumentRuntimeSettingsTest {
  @Test
  void onlyThePatientServiceMayGenerateDocuments() throws IOException {
    var settings = new Properties();
    try (var in = getClass().getResourceAsStream("/application.properties")) {
      settings.load(in);
    }
    var clients =
        settings.stringPropertyNames().stream()
            .filter(name -> name.startsWith("arkaa.security.service-clients."))
            .collect(Collectors.toMap(name -> name, settings::getProperty));
    assertEquals(
        java.util.Map.of(
            "arkaa.security.service-clients.arkaa-patient-service", "DOC.DOCUMENT.GENERATE"),
        clients);
  }
}
