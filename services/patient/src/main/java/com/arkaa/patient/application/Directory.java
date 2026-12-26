package com.arkaa.patient.application;

import com.arkaa.patient.domain.DuplicatePatientPolicy;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public interface Directory {
  record Cursor(Instant time, UUID id) {
    public String encode() {
      return Base64.getUrlEncoder()
          .withoutPadding()
          .encodeToString((time + "|" + id).getBytes(StandardCharsets.UTF_8));
    }

    public static Cursor parse(String value) {
      try {
        String decoded = new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8);
        int split = decoded.indexOf('|');
        return new Cursor(
            Instant.parse(decoded.substring(0, split)),
            UUID.fromString(decoded.substring(split + 1)));
      } catch (RuntimeException bad) {
        throw new IllegalArgumentException("Invalid cursor");
      }
    }
  }

  record Filter(
      String searchType,
      String query,
      String status,
      Instant from,
      Instant to,
      String gender,
      Boolean emergency,
      List<UUID> selected,
      int limit,
      String cursor) {
    public Filter {
      if (searchType == null
          || !Set.of("ALL", "MOBILE", "UHID", "AADHAAR", "PAN", "PASSPORT").contains(searchType)
          || limit < 1
          || limit > 100
          || (query != null && query.length() > 150)
          || (!searchType.equals("ALL") && (query == null || query.isBlank()))
          || (status != null && !Set.of("ACTIVE", "INACTIVE").contains(status))
          || (gender != null && !Set.of("MALE", "FEMALE", "OTHER").contains(gender))
          || (from != null && to != null && !from.isBefore(to))
          || (selected != null && (selected.isEmpty() || selected.size() > 100)))
        throw new IllegalArgumentException();
      selected = List.copyOf(selected == null ? List.of() : selected);
      if (cursor != null) Cursor.parse(cursor);
    }

    @Override
    public String toString() {
      return "Filter[redacted]";
    }
  }

  record Duplicate(String mobile, String name, LocalDate dateOfBirth) {
    public Duplicate {
      if ((mobile == null && name == null && dateOfBirth == null)
          || (mobile != null && !mobile.matches("[6-9][0-9]{9}"))
          || (name != null && (name.isBlank() || name.length() > 150)))
        throw new IllegalArgumentException();
    }

    @Override
    public String toString() {
      return "Duplicate[redacted]";
    }
  }

  record Row(
      UUID id,
      String uhid,
      String mobile,
      String name,
      Integer age,
      String gender,
      String bloodGroup,
      String status,
      Instant registered,
      boolean emergency) {
    public String csv() {
      return List.of(
                  name,
                  age == null ? "" : age.toString(),
                  gender,
                  bloodGroup == null ? "" : bloodGroup,
                  status,
                  registered.toString(),
                  Boolean.toString(emergency))
              .stream()
              .map(Row::quote)
              .collect(java.util.stream.Collectors.joining(","))
          + "\r\n";
    }

    private static String quote(String text) {
      String clean = text.replaceAll("[\\p{Cntrl}]", " ");
      if (clean.stripLeading().matches("^[=+@-].*")) clean = "'" + clean;
      return "\"" + clean.replace("\"", "\"\"") + "\"";
    }

    @Override
    public String toString() {
      return "Row[redacted]";
    }
  }

  record Candidate(Row row, boolean mobile, boolean name, boolean birth) {
    public DuplicatePatientPolicy.Match scored() {
      return DuplicatePatientPolicy.evaluate(
          new DuplicatePatientPolicy.Evidence(false, mobile, name, birth, false, false));
    }
  }

  record Result(Row patient, DuplicatePatientPolicy.Match match) {}

  record Page(List<Row> items, String nextCursor) {
    public Page {
      items = List.copyOf(items);
    }

    public static Page of(List<Row> rows, int limit) {
      if (rows.size() <= limit) return new Page(List.copyOf(rows), null);
      Row last = rows.get(limit - 1);
      return new Page(
          List.copyOf(rows.subList(0, limit)), new Cursor(last.registered(), last.id()).encode());
    }
  }

  record Context(UUID tenant, UUID facility, UUID actor, UUID key) {}

  List<Row> search(Context context, Filter filter);

  List<Candidate> candidates(Context context, Duplicate duplicate);

  void audit(Context context, String operation, List<UUID> patients);

  /** One access entry for a page served for an export: the export id and the ids returned. */
  void auditExport(Context context, UUID exportId, List<UUID> patients);

  boolean allocated(Context context, ImportRow row);

  void ingest(Context context, ImportRow row);
}
