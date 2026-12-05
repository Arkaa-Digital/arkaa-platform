package com.arkaa.kernel.domain;

import java.net.URI;
import java.util.Objects;
import java.util.regex.Pattern;

/** RFC 9457 fields plus the stable, module-defined code extension. */
public record ProblemDetails(
    URI type, String title, int status, String detail, URI instance, String code) {
  private static final Pattern CODE = Pattern.compile("[A-Z0-9]+(?:-[A-Z0-9]+){2,}");

  public ProblemDetails {
    Objects.requireNonNull(type, "type");
    Objects.requireNonNull(title, "title");
    if (status < 100 || status > 599) {
      throw new IllegalArgumentException("Invalid HTTP status");
    }
    if (!CODE.matcher(Objects.requireNonNull(code, "code")).matches()) {
      throw new IllegalArgumentException("Problem code must use MODULE-SUBJECT-PROBLEM");
    }
  }
}
