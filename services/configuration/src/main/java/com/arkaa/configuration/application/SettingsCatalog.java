package com.arkaa.configuration.application;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.NullNode;

@Service
@Transactional(readOnly = true)
public class SettingsCatalog {
  private static final Pattern MODULE = Pattern.compile("[A-Z][A-Z0-9_-]{0,9}");
  private static final int PAGE_SIZE = 100;

  private final Store store;

  SettingsCatalog(Store store) {
    this.store = store;
  }

  public Page list(Scope scope, String module, String after, Instant at) {
    if (module == null
        || !MODULE.matcher(module).matches()
        || (after != null && after.length() > 100)) {
      throw new IllegalArgumentException("Invalid module or cursor");
    }
    var rows = store.list(scope, module, after == null ? "" : after, at, PAGE_SIZE + 1);
    var items = rows.stream().limit(PAGE_SIZE).map(Effective::masked).toList();
    return new Page(items, rows.size() > PAGE_SIZE ? items.getLast().key() : null);
  }

  public Effective find(Scope scope, String key, Instant at) {
    if (key == null || key.isBlank() || key.length() > 100) {
      throw new UnknownKey();
    }
    return store.find(scope, key, at).map(Effective::masked).orElseThrow(UnknownKey::new);
  }

  public enum Level {
    DEPARTMENT,
    FACILITY,
    TENANT,
    PLATFORM
  }

  public record Scope(UUID tenant, UUID facility, UUID department) {}

  public record Effective(
      String key, JsonNode value, Level source, boolean sensitive, boolean requiresApproval) {
    public Effective {
      value = value.deepCopy();
    }

    @Override
    public JsonNode value() {
      return value.deepCopy();
    }

    Effective masked() {
      return sensitive
          ? new Effective(key, NullNode.getInstance(), source, true, requiresApproval)
          : this;
    }
  }

  public record Page(List<Effective> items, String nextCursor) {
    public Page {
      items = List.copyOf(items);
    }
  }

  public interface Store {
    List<Effective> list(Scope scope, String module, String after, Instant at, int limit);

    Optional<Effective> find(Scope scope, String key, Instant at);
  }

  public static final class UnknownKey extends RuntimeException {
    public UnknownKey() {
      super("Unknown setting key");
    }
  }
}
