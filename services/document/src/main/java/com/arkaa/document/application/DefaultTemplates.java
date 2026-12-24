package com.arkaa.document.application;

import com.arkaa.document.application.DocumentService.Template;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

/**
 * PAT-101 (AC-PAT1-11): the default registration card (CR80) and slip (A5), shipped as versioned
 * resources of the document service and written into each facility's own templates. They print only
 * the fields they are given, so the patient service sends masked identifiers only.
 */
public final class DefaultTemplates {
  /** Version of the shipped defaults; a changed default is a new version, never an edit. */
  public static final int VERSION = 1;

  static final String MODULE = "PAT";

  /** One shipped default. */
  public record Default(String code, String language, String paper, String html, String css) {
    /** This default as the facility's own published template. */
    public Template forFacility(UUID facility) {
      return new Template(code, MODULE, facility, language, paper, html, css, VERSION);
    }
  }

  private static final List<Default> DEFAULTS =
      List.of(load("PATIENT_CARD", "en", "CR80"), load("PATIENT_REG_SLIP", "en", "A5"));

  private DefaultTemplates() {}

  public static List<Default> all() {
    return DEFAULTS;
  }

  private static Default load(String code, String language, String paper) {
    String base = "/templates/" + code + "." + language;
    return new Default(code, language, paper, read(base + ".html"), read(base + ".css"));
  }

  private static String read(String path) {
    try (var input = DefaultTemplates.class.getResourceAsStream(path)) {
      if (input == null) {
        throw new IllegalStateException("Missing default template " + path);
      }
      return new String(input.readAllBytes(), StandardCharsets.UTF_8);
    } catch (IOException failure) {
      throw new UncheckedIOException(failure);
    }
  }
}
