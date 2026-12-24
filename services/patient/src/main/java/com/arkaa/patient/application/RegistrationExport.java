package com.arkaa.patient.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

public final class RegistrationExport {
  public record Scope(UUID tenant, UUID facility, UUID actor) {
    public Scope {
      Objects.requireNonNull(tenant, "tenant");
      Objects.requireNonNull(facility, "facility");
      Objects.requireNonNull(actor, "actor");
    }
  }

  public record Cursor(Instant createdAt, UUID id) {
    public Cursor {
      Objects.requireNonNull(createdAt, "createdAt");
      Objects.requireNonNull(id, "id");
    }
  }

  public record Demographic(
      String firstName, String middleName, String lastName, LocalDate dateOfBirth, String gender) {
    @Override
    public String toString() {
      return "Registration export row";
    }
  }

  public record Page(List<Demographic> rows, Cursor next) {
    public Page {
      rows = List.copyOf(rows);
    }

    @Override
    public String toString() {
      return "Registration export page";
    }
  }

  @FunctionalInterface
  public interface Reader {
    Page read(Scope scope, Cursor cursor, int limit);
  }

  @FunctionalInterface
  public interface Audit {
    /** Record the export durably or throw. */
    void record(Scope scope, int count);
  }

  private final Predicate<Scope> authorised;
  private final Reader reader;
  private final Audit audit;

  /**
   * The authorisation check must confirm both disclosure and export grants in the selected
   * facility.
   */
  public RegistrationExport(Predicate<Scope> authorised, Reader reader, Audit audit) {
    this.authorised = Objects.requireNonNull(authorised, "authorised");
    this.reader = Objects.requireNonNull(reader, "reader");
    this.audit = Objects.requireNonNull(audit, "audit");
  }

  public Page export(Scope scope, Cursor cursor, int limit) {
    Objects.requireNonNull(scope, "scope");
    if (limit < 1 || limit > 100) {
      throw new IllegalArgumentException("Export page size must be between 1 and 100");
    }
    if (!authorised.test(scope)) {
      throw new SecurityException("Registration export is not authorised");
    }
    var page = reader.read(scope, cursor, limit);
    if (page.rows().size() > limit) {
      throw new IllegalStateException("Export returned more rows than requested");
    }
    audit.record(scope, page.rows().size());
    return page;
  }
}
