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
public final class UserDirectory {
  private final Accounts accounts;
  private final Audit audit;

  public UserDirectory(Accounts accounts, Audit audit) {
    this.accounts = Objects.requireNonNull(accounts);
    this.audit = Objects.requireNonNull(audit);
  }

  public Page list(UUID tenant, Query query) {
    Objects.requireNonNull(tenant);
    Objects.requireNonNull(query);
    var matching =
        accounts.all(tenant).stream()
            .filter(query::matches)
            .sorted(
                Comparator.comparing(Account::name, String.CASE_INSENSITIVE_ORDER)
                    .thenComparing(Account::username))
            .toList();
    var from = Math.min((long) query.page() * query.size(), matching.size());
    var to = Math.min(from + query.size(), matching.size());
    return new Page(
        matching.subList((int) from, (int) to), query.page(), query.size(), matching.size());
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
    change(tenant, actor, user, action);
  }

  // Recorded before the directory is changed, so no change is ever left unaudited; a failed
  // change is recorded as failed.
  private void change(UUID tenant, UUID actor, UUID user, Action action) {
    audit.record(tenant, actor, user, action, true);
    try {
      accounts.apply(tenant, user, action);
    } catch (RuntimeException failed) {
      try {
        audit.record(tenant, actor, user, action, false);
      } catch (RuntimeException auditFailed) {
        failed.addSuppressed(auditFailed);
      }
      throw failed;
    }
  }

  /**
   * Creates an enabled account that must set its own password at first sign-in and sends it the
   * set-password e-mail; no password is chosen, returned or logged here. The account gets no
   * facility or role: assignment is a separate audited step. Audited with the new user's id once
   * the directory has created it.
   */
  public Account create(UUID tenant, UUID actor, NewUser user) {
    Objects.requireNonNull(tenant);
    Objects.requireNonNull(actor);
    Objects.requireNonNull(user);
    var id = accounts.create(tenant, user);
    audit.record(tenant, actor, id, Action.CREATE, true);
    change(tenant, actor, id, Action.PASSWORD_RESET);
    return new Account(id, user.name(), user.username(), user.email(), null, true, false);
  }

  public enum Action {
    CREATE,
    PASSWORD_RESET,
    ENABLE,
    DISABLE,
    UNLOCK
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
      if (name == null || name.isBlank() || name.length() > 150) {
        throw new IllegalArgumentException("Name needs 1 to 150 characters");
      }
      if (username == null || !USERNAME.matcher(username).matches()) {
        throw new IllegalArgumentException("Username needs 3 to 64 lower-case letters or digits");
      }
      if (email == null || email.length() > 254 || !EMAIL.matcher(email).matches()) {
        throw new IllegalArgumentException("E-mail is not valid");
      }
      name = name.strip();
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

    void apply(UUID tenant, UUID id, Action action);

    /** Creates the account and sends the set-password e-mail; answers the new account's id. */
    UUID create(UUID tenant, NewUser user);
  }

  public interface Audit {
    /** Records an account action without secrets; {@code requested} is false once it failed. */
    void record(UUID tenant, UUID actor, UUID user, Action action, boolean requested);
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

  public static final class SelfDisableRefused extends RuntimeException {
    public SelfDisableRefused() {
      super("An administrator cannot disable their own account");
    }
  }
}
