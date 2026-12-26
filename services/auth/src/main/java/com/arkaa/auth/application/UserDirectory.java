package com.arkaa.auth.application;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Users of one tenant as kept by the tenant's account directory. Lists never carry credentials or
 * session data; a user of another tenant is never found; every account action is audited without
 * secrets, and an administrator cannot disable their own account. Permission checks happen at the
 * web adapter (tenant-wide read for lists, tenant-wide manage for actions).
 */
public final class UserDirectory implements com.arkaa.platform.security.DirectoryNames {
  private static final System.Logger LOG = System.getLogger(UserDirectory.class.getName());

  @Override
  public String displayName(UUID tenant, UUID user) {
    return accounts.find(tenant, user).map(Account::name).orElse("Former user");
  }

  /** Entity type of user exports, as registered with the audit service (CORE-049). */
  public static final String EXPORT_ENTITY = "USER";

  private final Accounts accounts;
  private final Audit audit;
  private final ExportGate exports;
  private final ExportRecord exported;

  /** Without an export check every export id is refused (fail closed). */
  public UserDirectory(Accounts accounts, Audit audit) {
    this(
        accounts,
        audit,
        (tenant, facility, exportId, user, entityType) -> false,
        (t, f, a, e, ids) -> {});
  }

  public UserDirectory(Accounts accounts, Audit audit, ExportGate exports, ExportRecord exported) {
    this.accounts = Objects.requireNonNull(accounts);
    this.audit = Objects.requireNonNull(audit);
    this.exports = Objects.requireNonNull(exports);
    this.exported = Objects.requireNonNull(exported);
  }

  /**
   * CORE-049: with an export id the page is read only after the audit service confirms the export
   * belongs to the caller, tenant and facility of the request, names users and is recent; otherwise
   * {@link ExportRefused} and nothing is read. Without a facility every export id is refused. The
   * ids of the users returned (no other data) are recorded under the export id. Without an export
   * id the list behaves as {@link #list(UUID, Query)}.
   */
  public Page list(UUID tenant, UUID actor, UUID facility, Query query, UUID exportId) {
    if (exportId == null) {
      return list(tenant, query);
    }
    Objects.requireNonNull(tenant);
    Objects.requireNonNull(query);
    boolean permitted;
    try {
      permitted =
          actor != null
              && facility != null
              && exports.permits(tenant, facility, exportId, actor, EXPORT_ENTITY);
    } catch (RuntimeException unavailable) {
      permitted = false;
    }
    if (!permitted) {
      refused(tenant, facility, actor, exportId);
      throw new ExportRefused();
    }
    var page = list(tenant, query);
    exported.record(
        tenant, facility, actor, exportId, page.items().stream().map(Account::id).toList());
    return page;
  }

  /**
   * Audits a refused export id for the caller; the refusal stands even when it cannot be audited,
   * and a request without an actor has no one to audit.
   */
  private void refused(UUID tenant, UUID facility, UUID actor, UUID exportId) {
    if (actor == null) {
      return;
    }
    try {
      exported.refused(tenant, facility, actor, exportId);
    } catch (RuntimeException unaudited) {
      // Fail closed: the export stays refused and nothing is read. The warning carries no ids.
      LOG.log(System.Logger.Level.WARNING, "A refused user export could not be audited");
    }
  }

  /** Most accounts whose lock state one list request reads when it filters by lock state. */
  public static final int MAX_LOCK_READS = 200;

  /**
   * Lists users of the tenant. Lock state is read from the directory only for the users returned,
   * or, when the list filters by it, for at most {@link #MAX_LOCK_READS} enabled candidates.
   */
  public Page list(UUID tenant, Query query) {
    Objects.requireNonNull(tenant);
    Objects.requireNonNull(query);
    var matching =
        accounts.all(tenant).stream()
            .filter(query::matchesText)
            .filter(query::matchesEnabled)
            .sorted(
                Comparator.comparing(Account::name, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(Account::username))
            .toList();
    var lockKnown = query.filtersByLock();
    if (lockKnown) {
      if (matching.size() > MAX_LOCK_READS) {
        throw new NarrowSearch();
      }
      matching =
          matching.stream()
              .map(account -> withLock(tenant, account))
              .filter(query::matches)
              .toList();
    }
    var from = Math.min((long) query.page() * query.size(), matching.size());
    var to = Math.min(from + query.size(), matching.size());
    var items = matching.subList((int) from, (int) to);
    if (!lockKnown) {
      items = items.stream().map(account -> withLock(tenant, account)).toList();
    }
    return new Page(items, query.page(), query.size(), matching.size());
  }

  private Account withLock(UUID tenant, Account account) {
    return new Account(
        account.id(),
        account.name(),
        account.username(),
        account.email(),
        account.mobile(),
        account.enabled(),
        accounts.locked(tenant, account.id()));
  }

  /** Reads one user of the tenant; a user of another tenant is never found. */
  public Optional<Account> find(UUID tenant, UUID user) {
    return accounts.find(Objects.requireNonNull(tenant), Objects.requireNonNull(user));
  }

  public void act(UUID tenant, UUID actor, UUID user, Action action) {
    Objects.requireNonNull(tenant);
    Objects.requireNonNull(actor);
    Objects.requireNonNull(user);
    Objects.requireNonNull(action);
    if (action == Action.CREATE) {
      throw new IllegalArgumentException("Create is not an action on an existing user");
    }
    accounts.find(tenant, user).orElseThrow(UserNotFound::new);
    if (action == Action.DISABLE && actor.equals(user)) {
      throw new SelfDisableRefused();
    }
    change(tenant, actor, user, action, null);
  }

  // Recorded before the directory is changed, so no change is ever left unaudited; a failed
  // change is recorded as failed. The request id, when given, joins the rows of one create.
  private void change(UUID tenant, UUID actor, UUID user, Action action, UUID request) {
    audit.record(tenant, actor, user, action, Outcome.REQUESTED, request);
    try {
      accounts.apply(tenant, user, action);
    } catch (SessionsNotEnded notEnded) {
      // The account is disabled; only its open sessions remain. Recorded as such, never as failed.
      try {
        audit.record(tenant, actor, user, action, Outcome.INCOMPLETE, request);
      } catch (RuntimeException auditFailed) {
        notEnded.addSuppressed(auditFailed);
      }
      throw notEnded;
    } catch (RuntimeException failed) {
      try {
        audit.record(tenant, actor, user, action, Outcome.FAILED, request);
      } catch (RuntimeException auditFailed) {
        failed.addSuppressed(auditFailed);
      }
      throw failed;
    }
  }

  /**
   * Creates an account that must set its own password at first sign-in; no password is chosen,
   * returned or logged here. The account gets no facility or role: assignment is a separate audited
   * step. The request is audited as requested before the directory is called (under a request id,
   * as the account id is not known yet); a refused create is audited as failed under the same id.
   * The account is created disabled and audited as done under its id, carrying the request id so
   * both rows join; only then is it enabled and sent the set-password e-mail. If any step after
   * creation fails, the account is disabled again (audited) and {@link CreatedIncomplete} says that
   * it exists.
   */
  public Account create(UUID tenant, UUID actor, NewUser user) {
    Objects.requireNonNull(tenant);
    Objects.requireNonNull(actor);
    Objects.requireNonNull(user);
    var request = UUID.randomUUID();
    audit.record(tenant, actor, request, Action.CREATE, Outcome.REQUESTED, request);
    UUID id;
    try {
      id = accounts.create(tenant, user);
    } catch (RuntimeException failed) {
      try {
        audit.record(tenant, actor, request, Action.CREATE, Outcome.FAILED, request);
      } catch (RuntimeException auditFailed) {
        failed.addSuppressed(auditFailed);
      }
      throw failed;
    }
    try {
      audit.record(tenant, actor, id, Action.CREATE, Outcome.DONE, request);
      change(tenant, actor, id, Action.ENABLE, request);
      change(tenant, actor, id, Action.PASSWORD_RESET, request);
    } catch (RuntimeException failed) {
      var incomplete = new CreatedIncomplete();
      incomplete.addSuppressed(failed);
      try {
        change(tenant, actor, id, Action.DISABLE, request);
      } catch (RuntimeException disableFailed) {
        incomplete.addSuppressed(disableFailed);
      }
      throw incomplete;
    }
    return new Account(id, user.name(), user.username(), user.email(), null, true, false);
  }

  public enum Action {
    CREATE,
    PASSWORD_RESET,
    ENABLE,
    DISABLE,
    UNLOCK
  }

  /**
   * Outcome of an audited step: asked for, done, failed, or done only in part (an account disabled
   * whose open sessions could not be ended).
   */
  public enum Outcome {
    REQUESTED,
    DONE,
    FAILED,
    INCOMPLETE
  }

  public record Account(
      UUID id,
      String name,
      String username,
      String email,
      String mobile,
      boolean enabled,
      boolean locked) {
    public Account {
      Objects.requireNonNull(id);
      Objects.requireNonNull(name);
      Objects.requireNonNull(username);
      Objects.requireNonNull(email);
    }
  }

  public record NewUser(String name, String username, String email) {
    private static final Pattern USERNAME = Pattern.compile("^[a-z0-9._-]{3,64}$");
    private static final Pattern EMAIL =
        Pattern.compile("^[^@\\s]{1,64}@[^@\\s]{1,189}\\.[^@\\s]{1,63}$");

    public NewUser {
      if (name != null) {
        name = name.strip();
      }
      if (name == null || name.isEmpty() || name.length() > 150) {
        throw new IllegalArgumentException("Name needs 1 to 150 characters");
      }
      if (username == null || !USERNAME.matcher(username).matches()) {
        throw new IllegalArgumentException(
            "Username needs 3 to 64 lower-case letters, digits, dots, underscores or hyphens");
      }
      if (email == null || email.length() > 254 || !EMAIL.matcher(email).matches()) {
        throw new IllegalArgumentException("E-mail is not valid");
      }
    }
  }

  public record Query(String text, String status, int page, int size) {
    private static final Set<String> STATUSES = Set.of("enabled", "disabled", "locked");

    public Query {
      if (text != null && (text.strip().length() < 2 || text.length() > 100)) {
        throw new IllegalArgumentException("Search text needs 2 to 100 characters");
      }
      if (status != null && !STATUSES.contains(status)) {
        throw new IllegalArgumentException("Unknown status");
      }
      if (page < 0 || size < 1 || size > 50) {
        throw new IllegalArgumentException("Page out of range");
      }
    }

    boolean filtersByLock() {
      return "locked".equals(status) || "enabled".equals(status);
    }

    /** The status filter that needs no lock state: locked and enabled accounts are both enabled. */
    boolean matchesEnabled(Account account) {
      if (status == null) {
        return true;
      }
      return "disabled".equals(status) ? !account.enabled() : account.enabled();
    }

    boolean matchesText(Account account) {
      if (text == null) {
        return true;
      }
      var needle = text.strip().toLowerCase(Locale.ROOT);
      return account.name().toLowerCase(Locale.ROOT).contains(needle)
          || account.username().toLowerCase(Locale.ROOT).contains(needle)
          || account.email().toLowerCase(Locale.ROOT).contains(needle);
    }

    boolean matches(Account account) {
      if (status != null) {
        var state =
            switch (status) {
              case "locked" -> account.locked();
              case "disabled" -> !account.enabled();
              default -> account.enabled() && !account.locked();
            };
        if (!state) {
          return false;
        }
      }
      if (text == null) {
        return true;
      }
      var needle = text.strip().toLowerCase(Locale.ROOT);
      return account.name().toLowerCase(Locale.ROOT).contains(needle)
          || account.username().toLowerCase(Locale.ROOT).contains(needle)
          || account.email().toLowerCase(Locale.ROOT).contains(needle);
    }
  }

  public record Page(List<Account> items, int page, int size, long total) {
    public Page {
      items = List.copyOf(items);
    }
  }

  /** The tenant's account directory; only accounts of the given tenant are ever returned. */
  public interface Accounts {
    List<Account> all(UUID tenant);

    Optional<Account> find(UUID tenant, UUID id);

    /** Whether the account is locked out after failed sign-ins. */
    boolean locked(UUID tenant, UUID id);

    /**
     * Applies the action; a disable also ends the account's sessions and throws {@link
     * SessionsNotEnded} when the account was disabled but its sessions could not be ended.
     */
    void apply(UUID tenant, UUID id, Action action);

    /**
     * Creates the account disabled, without password, facility or role, and answers its id; throws
     * {@link CreatedIncomplete} when the account was created but its id cannot be confirmed.
     */
    UUID create(UUID tenant, NewUser user);
  }

  /** Confirms an export id for a tenant, user and entity type (audit service); false refuses. */
  @FunctionalInterface
  public interface ExportGate {
    boolean permits(UUID tenant, UUID facility, UUID exportId, UUID user, String entityType);
  }

  /**
   * Records the ids of the users one export page returned, with the facility the export was checked
   * for and no other data.
   */
  @FunctionalInterface
  public interface ExportRecord {
    void record(UUID tenant, UUID facility, UUID actor, UUID exportId, List<UUID> users);

    /** Audits a refused export id (no rows were read); the facility may be missing. */
    default void refused(UUID tenant, UUID facility, UUID actor, UUID exportId) {}
  }

  /** The export id was not confirmed, or could not be checked. */
  public static final class ExportRefused extends RuntimeException {
    public ExportRefused() {
      super("Export not confirmed");
    }
  }

  public interface Audit {
    /**
     * Records an account action and its outcome without secrets; {@code request} (may be null)
     * joins the rows of one create, whose first row is keyed by the request id itself.
     */
    void record(UUID tenant, UUID actor, UUID user, Action action, Outcome outcome, UUID request);
  }

  public static final class UserNotFound extends RuntimeException {
    public UserNotFound() {
      super("User not found in the authenticated tenant");
    }
  }

  public static final class UserExists extends RuntimeException {
    public UserExists() {
      super("Username or e-mail already exists");
    }
  }

  /** The account exists but its creation did not finish; it is left disabled where possible. */
  public static final class CreatedIncomplete extends RuntimeException {
    public CreatedIncomplete() {
      super(
          "The account was created but its setup did not finish; it is left disabled. Find it in"
              + " the user list, then enable it and send a password reset.");
    }
  }

  /**
   * The account was disabled but its open sessions could not be ended; disabling it again ends
   * them. The action is audited as incomplete: the account is disabled, its sessions are not ended.
   */
  public static final class SessionsNotEnded extends RuntimeException {
    public SessionsNotEnded() {
      super(
          "The account is disabled, but its open sessions could not be ended. Disable it again to"
              + " end them.");
    }
  }

  /** A lock-state filter over too many users; the caller narrows the search text. */
  public static final class NarrowSearch extends RuntimeException {
    public NarrowSearch() {
      super("Too many users to filter by this status; narrow the search text");
    }
  }

  public static final class SelfDisableRefused extends RuntimeException {
    public SelfDisableRefused() {
      super("An administrator cannot disable their own account");
    }
  }
}
