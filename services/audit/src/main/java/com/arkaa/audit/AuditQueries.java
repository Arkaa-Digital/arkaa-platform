package com.arkaa.audit;

import com.arkaa.audit.adapter.persistence.AuditLog;
import com.arkaa.audit.application.AuditEvent;
import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.platform.security.DirectoryNames;
import com.arkaa.platform.security.RequestDataScope;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Transactional(readOnly = true)
public class AuditQueries {
  private static final String VIEW = "AUD.LOG.VIEW";
  private static final Set<String> ACTIONS =
      Set.of(
          "CREATE",
          "UPDATE",
          "DELETE",
          "VIEW",
          "PRINT",
          "EXPORT",
          "SIGN",
          "LOGIN",
          "LOGIN_FAILED",
          "LOGOUT",
          "BREAK_GLASS");
  private final JdbcOperations jdbc;
  private final AuditLog log;
  private final DirectoryNames directory;
  private final Supplier<RequestDataScope> caller;
  private static final String EXPORT_CHECK = "AUD.EXPORT.CHECK";
  static final java.time.Duration EXPORT_WINDOW = java.time.Duration.ofMinutes(15);
  private final Supplier<java.util.Optional<String>> service;
  private final java.time.Clock clock;
  private final JsonMapper json = new JsonMapper();
  private final Map<User, Name> names = new ConcurrentHashMap<>();

  private record User(UUID tenant, UUID id) {}

  private record Name(String value, Instant expires) {}

  public record Actor(UUID userId, String displayName, String type) {}

  public record Entry(
      UUID id,
      Instant occurredAt,
      String action,
      String moduleCode,
      String entityType,
      UUID entityId,
      Actor actor,
      List<Map<String, Object>> changes,
      String source,
      String reason) {
    public Entry {
      changes = List.copyOf(changes);
    }
  }

  public record Page(List<Entry> items, String nextCursor) {
    public Page {
      items = List.copyOf(items);
    }
  }

  private record Row(Entry entry, long position) {}

  public record Export(
      String screenId,
      String moduleCode,
      String entityType,
      String scope,
      Map<String, Object> filters,
      Integer rowCount,
      Integer expectedRowCount,
      String format) {
    @com.fasterxml.jackson.annotation.JsonAnySetter
    public void reject(String key, Object value) {
      throw new IllegalArgumentException("Unexpected export field");
    }

    public Export {
      if (filters == null || filters.values().stream().anyMatch(Objects::isNull))
        throw invalid("filters");
      filters = Map.copyOf(filters);
    }
  }

  /** A serving service's check of an export id (CORE-049): the user and entity type it serves. */
  public record ExportCheck(UUID userId, String entityType) {
    @com.fasterxml.jackson.annotation.JsonAnySetter
    public void reject(String key, Object value) {
      throw new IllegalArgumentException("Unexpected export check field");
    }
  }

  @Autowired
  public AuditQueries(JdbcOperations jdbc, AuditLog log, DirectoryNames directory) {
    this(jdbc, log, directory, RequestDataScope::require);
  }

  AuditQueries(
      JdbcOperations jdbc,
      AuditLog log,
      DirectoryNames directory,
      Supplier<RequestDataScope> caller) {
    this(
        jdbc,
        log,
        directory,
        caller,
        com.arkaa.platform.security.ServiceCaller::current,
        java.time.Clock.systemUTC());
  }

  AuditQueries(
      JdbcOperations jdbc,
      AuditLog log,
      DirectoryNames directory,
      Supplier<RequestDataScope> caller,
      Supplier<java.util.Optional<String>> service,
      java.time.Clock clock) {
    this.jdbc = jdbc;
    this.log = log;
    this.directory = directory;
    this.caller = caller;
    this.service = service;
    this.clock = clock;
  }

  private static String permission(String type) {
    return switch (type) {
      case "TENANT", "TENANT_PROFILE", "FACILITY", "DEPARTMENT", "WARD", "BED" -> "TEN.ORG";
      case "SETTINGS", "SETTING" -> "CFG.SETTINGS";
      case "NUMBER_SERIES" -> "CFG.NUM";
      case "GLOBAL_INDICATOR" -> "MDM.MASTER";
      case "PIPELINE" -> "HUB.S03";
      case "PATIENT", "PATIENT_IDENTIFIER", "PATIENT_RELATION" -> "PAT.PATIENT";
      case "USER", "USER_ACCOUNT", "IDENTITY_PROVIDER", "IDENTITY_SETTING", "IDENTITY_SETTINGS" ->
          "IAM.USER";
      case "PRACTITIONER" -> "PRC.S01";
      case "AUDIT_LOG", "AUDIT_EVENT" -> "AUD.LOG";
      default -> null;
    };
  }

  private boolean allowed(String grant) {
    var scope = caller.get().permissions().get(grant);
    return scope == RequestDataScope.Scope.TENANT || scope == RequestDataScope.Scope.FACILITY;
  }

  public Page history(String entityType, UUID entityId, String cursor) {
    var base = permission(entityType);
    if (!allowed(VIEW)
        && (base == null
            || !allowed(base + ".VIEW")
                && !("PAT.PATIENT".equals(base) && allowed(base + ".READ"))))
      throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    var page = query(null, null, null, null, null, entityType, entityId, cursor);
    if (page.items().isEmpty() && cursor == null)
      throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    return page;
  }

  public Page events(
      LocalDate from,
      LocalDate to,
      String moduleCode,
      UUID actorUserId,
      List<String> action,
      String entityType,
      UUID entityId,
      String cursor) {
    if (!allowed(VIEW)) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    if (to.isBefore(from) || to.toEpochDay() - from.toEpochDay() >= 92) throw invalid("to");
    if (action != null && (action.isEmpty() || !ACTIONS.containsAll(action)))
      throw invalid("action");
    if (moduleCode != null
        && !Set.of(
                "TEN", "IAM", "CFG", "MDM", "HUB", "PAT", "PRC", "AUD", "ENC", "ORD", "DOC", "AUTH")
            .contains(moduleCode)) throw invalid("moduleCode");
    if (entityType != null && entityType.length() > 60) throw invalid("entityType");
    return query(from, to, moduleCode, actorUserId, action, entityType, entityId, cursor);
  }

  private static ResponseStatusException invalid(String field) {
    var error = new ResponseStatusException(HttpStatus.BAD_REQUEST, field);
    error.getBody().setProperty("field", field);
    return error;
  }

  private Page query(
      LocalDate from,
      LocalDate to,
      String module,
      UUID actor,
      List<String> actions,
      String type,
      UUID id,
      String cursor) {
    var scope = caller.get();
    var tenant = scope.tenant().tenantId();
    var sql =
        new StringBuilder(
            """
            select id, occurred_at, chain_position, action, module_code, entity_type, entity_id,
                   actor_user_id, actor_type, before_json, after_json, left(reason,500) reason
            from audit_service.audit_log
            where tenant_id=? and (facility_id is null or facility_id=?)
            """);
    var args = new ArrayList<Object>();
    args.add(tenant);
    args.add(scope.facility().facilityId());
    if (from != null) {
      sql.append(" and occurred_at>=? and occurred_at<?");
      args.add(from.atStartOfDay().atOffset(ZoneOffset.UTC));
      args.add(to.plusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC));
    }
    if (module != null) {
      sql.append(" and module_code=?");
      args.add(module);
    }
    if (actor != null) {
      sql.append(" and actor_user_id=?");
      args.add(actor);
    }
    if (type != null) {
      sql.append(" and entity_type=?");
      args.add(type);
    }
    if (id != null) {
      sql.append(" and entity_id=?");
      args.add(id);
    }
    if (actions != null) {
      sql.append(" and action=any(?)");
      args.add(actions.toArray(String[]::new));
    }
    if (cursor != null) {
      try {
        var parts = cursor.split("/", 2);
        sql.append(" and (occurred_at,chain_position)<(?,?)");
        args.add(Timestamp.from(Instant.parse(parts[0])));
        args.add(Long.valueOf(parts[1]));
      } catch (RuntimeException e) {
        throw invalid("cursor");
      }
    }
    sql.append(" order by occurred_at desc,chain_position desc limit 51");
    var rows = jdbc.query(sql.toString(), (r, i) -> read(tenant, r), args.toArray());
    var last = rows.size() > 50 ? rows.get(49) : null;
    return new Page(
        rows.stream().limit(50).map(Row::entry).toList(),
        last == null ? null : last.entry.occurredAt + "/" + last.position);
  }

  private Row read(UUID tenant, ResultSet r) throws SQLException {
    var action = r.getString("action");
    var user = r.getObject("actor_user_id", UUID.class);
    var kind = r.getString("actor_type");
    var after = fields(r.getString("after_json"));
    var source = after.getOrDefault("_source", kind.equals("SYSTEM") ? "SYSTEM" : "API");
    var name =
        source.equals("IMPORT")
            ? "Import"
            : user == null || kind.equals("SYSTEM") ? "System" : name(tenant, user);
    var changes =
        "UPDATE".equals(action)
            ? changes(fields(r.getString("before_json")), after)
            : List.<Map<String, Object>>of();
    return new Row(
        new Entry(
            r.getObject("id", UUID.class),
            r.getTimestamp("occurred_at").toInstant(),
            action,
            r.getString("module_code"),
            r.getString("entity_type"),
            r.getObject("entity_id", UUID.class),
            new Actor(user, name, kind),
            changes,
            source,
            r.getString("reason")),
        r.getLong("chain_position"));
  }

  private String name(UUID tenant, UUID user) {
    var now = clock.instant();
    if (names.size() >= 10000) names.clear();
    return names.compute(
            new User(tenant, user),
            (key, old) ->
                old != null && old.expires.isAfter(now)
                    ? old
                    : new Name(
                        Objects.requireNonNullElse(
                            directory.displayName(tenant, user), "Former user"),
                        now.plusSeconds(300)))
        .value;
  }

  private Map<String, String> fields(String value) {
    return value == null ? Map.of() : json.readValue(value, new TypeReference<>() {});
  }

  private static List<Map<String, Object>> changes(
      Map<String, String> before, Map<String, String> after) {
    var keys = new TreeSet<>(before.keySet());
    keys.addAll(after.keySet());
    keys.remove("_source");
    var changes = new ArrayList<Map<String, Object>>();
    for (var field : keys) {
      var old = before.get(field);
      var value = after.get(field);
      boolean masked = "changed".equals(old) || "changed".equals(value);
      if (field.isBlank() || !masked && Objects.equals(old, value)) continue;
      var change = new HashMap<String, Object>();
      change.put("field", field);
      change.put(
          "label",
          Character.toUpperCase(field.charAt(0))
              + field.substring(1).replace('_', ' ').replaceAll("([A-Z])", " $1"));
      change.put("masked", masked);
      if (!masked) {
        if (old != null) change.put("before", old);
        if (value != null) change.put("after", value);
      }
      changes.add(Map.copyOf(change));
    }
    return changes;
  }

  @Transactional
  public Map<String, UUID> export(Export request) {
    if (request.entityType == null) throw invalid("entityType");
    var base = permission(request.entityType);
    if (base == null || !base.startsWith(request.moduleCode + ".") || !allowed(base + ".EXPORT"))
      throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    if (request.screenId == null || !request.screenId.matches("[A-Za-z][A-Za-z0-9_.-]{0,59}"))
      throw invalid("screenId");
    var count = request.rowCount == null ? request.expectedRowCount : request.rowCount;
    if (count == null
        || count < 0
        || count > 50000
        || request.expectedRowCount != null && request.rowCount != null) throw invalid("rowCount");
    if (request.scope == null
        || !Set.of("PAGE", "SELECTED", "ALL_MATCHING").contains(request.scope))
      throw invalid("scope");
    if (request.format == null || !Set.of("CSV", "XLSX").contains(request.format))
      throw invalid("format");
    if (request.filters == null || json.writeValueAsBytes(request.filters).length > 4096)
      throw invalid("filters");
    var safe = new HashMap<String, Object>();
    request.filters.forEach((key, value) -> {
      if (Set.of("active", "enabled", "restricted").contains(key) && value instanceof Boolean)
        safe.put(key, value);
      if (key.equals("status")
          && value instanceof String status
          && Set.of("ACTIVE", "INACTIVE", "DISABLED", "ENABLED").contains(status))
        safe.put(key, status);
    });
    var scope = caller.get();
    var id = new UuidV7().generate();
    log.append(
        new AuditEvent(
            id,
            scope.tenant().tenantId(),
            scope.actorId(),
            clock.instant(),
            request.moduleCode,
            request.entityType,
            id,
            "EXPORT",
            Map.of(),
            Map.of(
                "screenId",
                request.screenId,
                "scope",
                request.scope,
                "format",
                request.format,
                "rowCount",
                count.toString(),
                "filters",
                json.writeValueAsString(safe),
                "_source",
                "SCREEN"),
            null,
            new AuditEvent.Details(
                AuditEvent.ActorType.USER, scope.facility().facilityId(), null, null, null, null)));
    return Map.of("exportId", id);
  }
}

  /**
   * Passes only for a service caller holding {@code AUD.EXPORT.CHECK} when the export was
   * registered from a screen by the given user in the caller's tenant, for the same entity type,
   * less than 15 minutes ago. Every other case is 403 without saying which condition failed.
   */
  public void checkExport(UUID exportId, ExportCheck request) {
    if (service.get().isEmpty() || !allowed(EXPORT_CHECK))
      throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    if (exportId == null) throw invalid("exportId");
    if (request == null || request.userId() == null) throw invalid("userId");
    if (request.entityType() == null
        || request.entityType().isBlank()
        || request.entityType().length() > 60) throw invalid("entityType");
    var now = clock.instant();
    var matches =
        jdbc.queryForObject(
            """
            select count(*) from audit_service.audit_log
            where tenant_id=? and id=? and entity_id=? and action='EXPORT' and actor_type='USER'
              and actor_user_id=? and entity_type=? and occurred_at>? and occurred_at<=?
              and after_json->>'_source'='SCREEN'
            """,
            Integer.class,
            caller.get().tenant().tenantId(),
            exportId,
            exportId,
            request.userId(),
            request.entityType(),
            Timestamp.from(now.minus(EXPORT_WINDOW)),
            Timestamp.from(now));
    if (matches == null || matches != 1) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
  }
