package com.arkaa.compact.runtime;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

record CompactManifest(Set<Service> services) {
  private static final YAMLMapper YAML = new YAMLMapper();

  enum Service {
    // The audit service starts first: auth, organisation and patient are given its address to
    // check export ids (CORE-049).
    AUDIT,
    AUTH,
    ORGANISATION,
    CONFIGURATION,
    WORKFLOW,
    // The document service starts before the patient service, which is given its address.
    DOCUMENT,
    PATIENT
  }

  /** Services iterate in enum order, the start order: audit first, document before patient. */
  CompactManifest {
    services =
        services.isEmpty() ? Set.of() : Collections.unmodifiableSet(EnumSet.copyOf(services));
  }

  static CompactManifest read(Path path) throws IOException {
    return parse(Files.readString(path));
  }

  static CompactManifest parse(String declaration) {
    var manifest = YAML.readTree(declaration);
    if (!"compact".equals(manifest.path("profile").asString())
        || !manifest.path("runtimes").isArray()) {
      throw new IllegalArgumentException("Expected a compact customer manifest");
    }
    var runtimes =
        manifest
            .path("runtimes")
            .valueStream()
            .filter(runtime -> "compact".equals(runtime.path("name").asString()))
            .toList();
    if (runtimes.size() != 1 || !runtimes.getFirst().path("modules").isArray()) {
      throw new IllegalArgumentException("Expected one compact runtime with a module list");
    }
    var selected = EnumSet.noneOf(Service.class);
    for (JsonNode module : runtimes.getFirst().path("modules")) {
      switch (module.asString()) {
        case "TEN" -> selected.add(Service.ORGANISATION);
        case "CFG", "NUM", "MDM" -> selected.add(Service.CONFIGURATION);
        case "HUB" -> selected.add(Service.WORKFLOW);
        case "IAM" -> selected.add(Service.AUTH);
        case "AUD" -> selected.add(Service.AUDIT);
        case "PAT" -> selected.add(Service.PATIENT);
        case "DOC" -> selected.add(Service.DOCUMENT);
        default -> throw new IllegalArgumentException("Unknown compact runtime module");
      }
    }
    return new CompactManifest(selected);
  }
}
