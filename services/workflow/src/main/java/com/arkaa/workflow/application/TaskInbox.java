package com.arkaa.workflow.application;

import com.arkaa.workflow.domain.TaskOutcome.Kind;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

public final class TaskInbox {
  private final Store store;

  public TaskInbox(Store store) {
    this.store = Objects.requireNonNull(store);
  }

  public Page list(Scope scope, Assignment assignment, String cursor, int limit) {
    if (limit < 1 || limit > 100) {
      throw new IllegalArgumentException("Page size must be between 1 and 100");
    }
    var rows = store.open(scope, assignment, decode(cursor), limit + 1);
    if (rows.size() <= limit) {
      return new Page(rows, null);
    }
    var items = rows.subList(0, limit);
    var last = items.getLast();
    String key = last.dueAt() + "/" + last.id();
    return new Page(
        items,
        Base64.getUrlEncoder()
            .withoutPadding()
            .encodeToString(key.getBytes(StandardCharsets.UTF_8)));
  }

  private static After decode(String cursor) {
    if (cursor == null) {
      return null;
    }
    if (cursor.length() > 512) {
      throw new IllegalArgumentException("Invalid task cursor");
    }
    try {
      var key = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
      var fields = key.split("/", -1);
      if (fields.length == 2) {
        var id = UUID.fromString(fields[1]);
        if (id.toString().equals(fields[1])) {
          return new After(Instant.parse(fields[0]), id);
        }
      }
    } catch (DateTimeParseException | IllegalArgumentException invalid) {
      throw new IllegalArgumentException("Invalid task cursor");
    }
    throw new IllegalArgumentException("Invalid task cursor");
  }

  @FunctionalInterface
  public interface Store {
    List<Item> open(Scope scope, Assignment assignment, After after, int limit);
  }

  public enum Assignment {
    USER,
    ROLE
  }

  public record Scope(UUID tenant, UUID facility, UUID actor, Set<String> roles) {
    public Scope {
      Objects.requireNonNull(tenant);
      Objects.requireNonNull(facility);
      Objects.requireNonNull(actor);
      roles = Set.copyOf(roles);
    }
  }

  public record Item(UUID id, Kind kind, Instant dueAt) {}

  public record After(Instant dueAt, UUID id) {}

  public record Page(List<Item> items, String nextCursor) {
    public Page {
      items = List.copyOf(items);
    }
  }
}
