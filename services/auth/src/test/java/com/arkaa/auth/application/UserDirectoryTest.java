package com.arkaa.auth.application;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.auth.application.UserDirectory.Account;
import com.arkaa.auth.application.UserDirectory.Action;
import com.arkaa.auth.application.UserDirectory.Query;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class UserDirectoryTest {
  private static final UUID TENANT = UUID.randomUUID();
  private static final UUID OTHER_TENANT = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final UUID FACILITY = UUID.randomUUID();

  private final MemoryAccounts accounts = new MemoryAccounts();
  private final UserDirectory directory = new UserDirectory(accounts, accounts);

  @Test
  void list_returnsOnlyUsersOfTheTenantSortedByName() {
    accounts.add(TENANT, account("Zoya Rao", "zoya", true, false));
    accounts.add(TENANT, account("Arjun Das", "arjun", true, false));
    accounts.add(OTHER_TENANT, account("Asha Other", "asha", true, false));

    var page = directory.list(TENANT, new Query(null, null, 0, 20));

    assertEquals(
        List.of("Arjun Das", "Zoya Rao"), page.items().stream().map(Account::name).toList());
    assertEquals(2, page.total());
  }

  @Test
  void exportPage_isServedOnlyAfterTheCheckAndRecordsTheIdsReturned() {
    accounts.add(TENANT, account("Arjun Das", "arjun", true, false));
    accounts.add(TENANT, account("Zoya Rao", "zoya", true, false));
    var exportId = UUID.randomUUID();
    var checked = new ArrayList<String>();
    var recorded = new ArrayList<List<UUID>>();
    var exporting =
        new UserDirectory(
            accounts,
            accounts,
            (tenant, facility, id, user, type) -> {
              checked.add(type);
              return tenant.equals(TENANT)
                  && facility.equals(FACILITY)
                  && id.equals(exportId)
                  && user.equals(ACTOR);
            },
            (tenant, facility, actor, id, users) -> {
              assertEquals(FACILITY, facility);
              recorded.add(users);
            });

    var page = exporting.list(TENANT, ACTOR, FACILITY, new Query(null, null, 0, 1), exportId);

    assertEquals(List.of("Arjun Das"), page.items().stream().map(Account::name).toList());
    assertEquals(List.of(UserDirectory.EXPORT_ENTITY), checked);
    assertEquals(List.of(List.of(page.items().get(0).id())), recorded);
  }

  @Test
  void exportPage_isRefusedWithNothingCheckedOrRecordedWithoutAFacility() {
    accounts.add(TENANT, account("Arjun Das", "arjun", true, false));
    var checked = new ArrayList<UUID>();
    var recorded = new ArrayList<List<UUID>>();
    var exporting =
        new UserDirectory(
            accounts,
            accounts,
            (tenant, facility, id, user, type) -> checked.add(id),
            (tenant, facility, actor, id, users) -> recorded.add(users));

    assertThrows(
        UserDirectory.ExportRefused.class,
        () -> exporting.list(TENANT, ACTOR, null, new Query(null, null, 0, 20), UUID.randomUUID()));
    assertTrue(checked.isEmpty());
    assertTrue(recorded.isEmpty());
  }

  @Test
  void exportPage_answersWithoutRowsWhenTheExportRecordCannotBeWritten() {
    accounts.add(TENANT, account("Arjun Das", "arjun", true, false));
    var exportId = UUID.randomUUID();
    var unrecorded =
        new UserDirectory(
            accounts,
            accounts,
            (tenant, facility, id, user, type) -> true,
            (tenant, facility, actor, id, users) -> {
              throw new IllegalStateException("export record store unavailable");
            });

    assertThrows(
        IllegalStateException.class,
        () -> unrecorded.list(TENANT, ACTOR, FACILITY, new Query(null, null, 0, 20), exportId));
  }

  @Test
  void exportPage_refusalIsAuditedForTheCallerAndStandsWhenTheAuditFails() {
    var refusals = new ArrayList<String>();
    var auditing =
        new UserDirectory.ExportRecord() {
          @Override
          public void record(
              UUID tenant, UUID facility, UUID actor, UUID exportId, List<UUID> users) {
            refusals.add("record");
          }

          @Override
          public void refused(UUID tenant, UUID facility, UUID actor, UUID exportId) {
            refusals.add(tenant + " " + facility + " " + actor + " " + exportId);
          }
        };
    var exportId = UUID.randomUUID();
    var query = new Query(null, null, 0, 20);
    var refusing = new UserDirectory(accounts, accounts, (t, f, id, u, type) -> false, auditing);

    assertThrows(
        UserDirectory.ExportRefused.class,
        () -> refusing.list(TENANT, ACTOR, FACILITY, query, exportId));
    assertThrows(
        UserDirectory.ExportRefused.class,
        () -> refusing.list(TENANT, null, FACILITY, query, exportId));
    assertEquals(List.of(TENANT + " " + FACILITY + " " + ACTOR + " " + exportId), refusals);

    var unaudited =
        new UserDirectory(
            accounts,
            accounts,
            (t, f, id, u, type) -> false,
            new UserDirectory.ExportRecord() {
              @Override
              public void record(
                  UUID tenant, UUID facility, UUID actor, UUID exportId, List<UUID> users) {}

              @Override
              public void refused(UUID tenant, UUID facility, UUID actor, UUID exportId) {
                throw new IllegalStateException("account audit unavailable");
              }
            });
    assertThrows(
        UserDirectory.ExportRefused.class,
        () -> unaudited.list(TENANT, ACTOR, null, query, exportId));
  }

  @Test
  void exportPage_isRefusedWithNothingReadForAForeignUnknownOrUncheckableId() {
    accounts.add(TENANT, account("Arjun Das", "arjun", true, false));
    var recorded = new ArrayList<List<UUID>>();
    var query = new Query(null, null, 0, 20);
    var refusing =
        new UserDirectory(
            accounts,
            accounts,
            (t, f, id, u, type) -> false,
            (t, f, a, id, u) -> recorded.add(u));
    var failing =
        new UserDirectory(
            accounts,
            accounts,
            (t, f, id, u, type) -> {
              throw new IllegalStateException("audit service unavailable");
            },
            (t, f, a, id, u) -> recorded.add(u));

    assertThrows(
        UserDirectory.ExportRefused.class,
        () -> refusing.list(TENANT, ACTOR, FACILITY, query, UUID.randomUUID()));
    assertThrows(
        UserDirectory.ExportRefused.class,
        () -> failing.list(TENANT, ACTOR, FACILITY, query, UUID.randomUUID()));
    assertThrows(
        UserDirectory.ExportRefused.class,
        () -> directory.list(TENANT, ACTOR, FACILITY, query, UUID.randomUUID()));
    assertThrows(
        UserDirectory.ExportRefused.class,
        () -> refusing.list(TENANT, null, FACILITY, query, UUID.randomUUID()));
    assertTrue(recorded.isEmpty());
  }

  @Test
  void listWithoutExportId_behavesAsBefore() {
    accounts.add(TENANT, account("Arjun Das", "arjun", true, false));
    var query = new Query(null, null, 0, 20);

    assertEquals(
        directory.list(TENANT, query).total(),
        directory.list(TENANT, ACTOR, FACILITY, query, null).total());
  }

  @Test
  void list_filtersByTextAndStatusAndPages() {
    accounts.add(TENANT, account("Kavya Nair", "kavya", true, true));
    accounts.add(TENANT, account("Kavin Iyer", "kavin", false, false));
    accounts.add(TENANT, account("Ravi Shah", "ravi", true, false));

    assertEquals(2, directory.list(TENANT, new Query("kav", null, 0, 20)).total());
    assertEquals(
        List.of("Kavya Nair"),
        directory.list(TENANT, new Query(null, "locked", 0, 20)).items().stream()
            .map(Account::name)
            .toList());
    assertEquals(
        List.of("Kavin Iyer"),
        directory.list(TENANT, new Query(null, "disabled", 0, 20)).items().stream()
            .map(Account::name)
            .toList());
    var second = directory.list(TENANT, new Query(null, null, 1, 2));
    assertEquals(List.of("Ravi Shah"), second.items().stream().map(Account::name).toList());
    assertEquals(3, second.total());
  }

  @Test
  void query_refusesShortTextUnknownStatusAndOversizedPages() {
    assertThrows(IllegalArgumentException.class, () -> new Query("k", null, 0, 20));
    assertThrows(IllegalArgumentException.class, () -> new Query(null, "deleted", 0, 20));
    assertThrows(IllegalArgumentException.class, () -> new Query(null, null, -1, 20));
    assertThrows(IllegalArgumentException.class, () -> new Query(null, null, 0, 51));
  }

  @Test
  void act_appliesTheActionAndAuditsWithoutSecrets() {
    var user = accounts.add(TENANT, account("Kavya Nair", "kavya", true, true));

    directory.act(TENANT, ACTOR, user.id(), Action.UNLOCK);

    assertEquals(List.of("UNLOCK " + TENANT + " " + ACTOR + " " + user.id()), accounts.audit);
    assertTrue(accounts.applied.contains(Action.UNLOCK));
  }

  @Test
  void act_onAUserOfAnotherTenantIsNotFoundAndChangesNothing() {
    var other = accounts.add(OTHER_TENANT, account("Asha Other", "asha", true, false));

    assertThrows(
        UserDirectory.UserNotFound.class,
        () -> directory.act(TENANT, ACTOR, other.id(), Action.DISABLE));
    assertTrue(accounts.audit.isEmpty());
    assertTrue(accounts.applied.isEmpty());
  }

  @Test
  void disable_ofTheActorsOwnAccountIsRefused() {
    var self =
        accounts.add(TENANT, new Account(ACTOR, "Admin", "admin", "a@x.in", null, true, false));

    assertThrows(
        UserDirectory.SelfDisableRefused.class,
        () -> directory.act(TENANT, ACTOR, self.id(), Action.DISABLE));
    assertTrue(accounts.applied.isEmpty());
  }

  @Test
  void act_thatFailsInTheDirectoryIsRecordedAsFailed() {
    var user = accounts.add(TENANT, account("Kavya Nair", "kavya", true, false));
    accounts.unavailable = true;

    assertThrows(
        IllegalStateException.class,
        () -> directory.act(TENANT, ACTOR, user.id(), Action.PASSWORD_RESET));
    assertEquals(
        List.of(
            "PASSWORD_RESET " + TENANT + " " + ACTOR + " " + user.id(),
            "FAILED PASSWORD_RESET " + TENANT + " " + ACTOR + " " + user.id()),
        accounts.audit);
  }

  @Test
  void create_addsAnEnabledUserWithoutAccessAndAuditsIt() {
    var created =
        directory.create(
            TENANT, ACTOR, new UserDirectory.NewUser("Ravi Shah", "ravi", "ravi@example.in"));

    assertEquals("ravi", created.username());
    assertTrue(created.enabled());
    assertEquals(List.of(Action.ENABLE, Action.PASSWORD_RESET), accounts.applied);
    assertEquals(4, accounts.audit.size());
    var request = accounts.requests.get(0);
    assertNotNull(request);
    assertNotEquals(created.id(), request);
    assertEquals("CREATE " + TENANT + " " + ACTOR + " " + request, accounts.audit.get(0));
    assertEquals(List.of(request, request, request, request), accounts.requests);
    assertEquals(
        List.of(
            "DONE CREATE " + TENANT + " " + ACTOR + " " + created.id(),
            "ENABLE " + TENANT + " " + ACTOR + " " + created.id(),
            "PASSWORD_RESET " + TENANT + " " + ACTOR + " " + created.id()),
        accounts.audit.subList(1, 4));
    assertThrows(
        UserDirectory.UserExists.class,
        () ->
            directory.create(
                TENANT, ACTOR, new UserDirectory.NewUser("Ravi S", "ravi", "r2@example.in")));
    assertThrows(
        IllegalArgumentException.class,
        () -> directory.act(TENANT, ACTOR, created.id(), Action.CREATE));
  }

  @Test
  void create_auditsTheRequestBeforeTheDirectoryIsCalled() {
    var failing =
        new UserDirectory(
            accounts,
            (tenant, actor, target, action, outcome, request) -> {
              throw new IllegalStateException("audit store unavailable");
            });

    assertThrows(
        IllegalStateException.class,
        () -> failing.create(TENANT, ACTOR, new UserDirectory.NewUser("Ravi", "ravi", "r@x.in")));
    assertTrue(accounts.all(TENANT).isEmpty());
  }

  @Test
  void create_thatFailsAfterTheAccountExistsDisablesItAndSaysSo() {
    accounts.failOn = Action.PASSWORD_RESET;

    var thrown =
        assertThrows(
            UserDirectory.CreatedIncomplete.class,
            () ->
                directory.create(
                    TENANT, ACTOR, new UserDirectory.NewUser("Ravi", "ravi", "r@x.in")));

    assertEquals(List.of(Action.ENABLE, Action.DISABLE), accounts.applied);
    assertEquals(1, thrown.getSuppressed().length);
    assertTrue(accounts.audit.get(accounts.audit.size() - 1).startsWith("DISABLE "));
  }

  @Test
  void disable_whoseSessionsCannotBeEndedIsRecordedAsIncompleteNotFailed() {
    var user = accounts.add(TENANT, account("Kavya Nair", "kavya", true, false));
    var notEnded =
        new UserDirectory(
            new DelegatingAccounts(accounts) {
              @Override
              public void apply(UUID tenant, UUID id, Action action) {
                throw new UserDirectory.SessionsNotEnded();
              }
            },
            accounts);

    assertThrows(
        UserDirectory.SessionsNotEnded.class,
        () -> notEnded.act(TENANT, ACTOR, user.id(), Action.DISABLE));
    assertEquals(
        List.of(
            "DISABLE " + TENANT + " " + ACTOR + " " + user.id(),
            "INCOMPLETE DISABLE " + TENANT + " " + ACTOR + " " + user.id()),
        accounts.audit);
  }

  @Test
  void create_whenTheDirectoryRefusesRecordsTheRequestAsFailed() {
    accounts.add(TENANT, account("Ravi Shah", "ravi", true, false));

    assertThrows(
        UserDirectory.UserExists.class,
        () -> directory.create(TENANT, ACTOR, new UserDirectory.NewUser("Ravi", "ravi", "r@x.in")));
    assertEquals(2, accounts.audit.size());
    var request = accounts.requests.get(0);
    assertEquals(List.of(request, request), accounts.requests);
    assertEquals("CREATE " + TENANT + " " + ACTOR + " " + request, accounts.audit.get(0));
    assertEquals("FAILED CREATE " + TENANT + " " + ACTOR + " " + request, accounts.audit.get(1));
    assertTrue(accounts.applied.isEmpty());
  }

  @Test
  void list_readsLockStateOnlyForTheReturnedPage() {
    for (int i = 0; i < 30; i++) {
      accounts.add(TENANT, account("User " + (100 + i), "user" + i, true, false));
    }

    var page = directory.list(TENANT, new Query(null, null, 0, 10));

    assertEquals(10, page.items().size());
    assertEquals(30, page.total());
    assertEquals(10, accounts.lockReads);
  }

  @Test
  void list_byLockStateOverTooManyUsersAsksForNarrowerText() {
    for (int i = 0; i <= UserDirectory.MAX_LOCK_READS; i++) {
      accounts.add(TENANT, account("User " + (1000 + i), "user" + i, true, false));
    }

    assertThrows(
        UserDirectory.NarrowSearch.class,
        () -> directory.list(TENANT, new Query(null, "locked", 0, 10)));
    assertEquals(0, accounts.lockReads);
  }

  @Test
  void newUser_refusesInvalidDetails() {
    assertThrows(
        IllegalArgumentException.class, () -> new UserDirectory.NewUser(" ", "ravi", "r@x.in"));
    assertThrows(
        IllegalArgumentException.class, () -> new UserDirectory.NewUser("Ravi", "Ra", "r@x.in"));
    assertThrows(
        IllegalArgumentException.class, () -> new UserDirectory.NewUser("Ravi", "ravi", "r@x"));
  }

  @Test
  void find_readsOnlyUsersOfTheTenant() {
    var user = accounts.add(TENANT, account("Kavya Nair", "kavya", true, false));

    assertEquals(Optional.of(user), directory.find(TENANT, user.id()));
    assertTrue(directory.find(OTHER_TENANT, user.id()).isEmpty());
  }

  @Test
  void act_keepsTheDirectoryFailureWhenTheFailedAuditCannotBeWritten() {
    var user = accounts.add(TENANT, account("Kavya Nair", "kavya", true, false));
    accounts.unavailable = true;
    var failing =
        new UserDirectory(
            accounts,
            (tenant, actor, target, action, outcome, request) -> {
              if (outcome == UserDirectory.Outcome.FAILED) {
                throw new IllegalArgumentException("audit store unavailable");
              }
            });

    var thrown =
        assertThrows(
            IllegalStateException.class,
            () -> failing.act(TENANT, ACTOR, user.id(), Action.ENABLE));
    assertEquals(1, thrown.getSuppressed().length);
  }

  private static class DelegatingAccounts implements UserDirectory.Accounts {
    private final UserDirectory.Accounts inner;

    DelegatingAccounts(UserDirectory.Accounts inner) {
      this.inner = inner;
    }

    @Override
    public List<Account> all(UUID tenant) {
      return inner.all(tenant);
    }

    @Override
    public Optional<Account> find(UUID tenant, UUID id) {
      return inner.find(tenant, id);
    }

    @Override
    public boolean locked(UUID tenant, UUID id) {
      return inner.locked(tenant, id);
    }

    @Override
    public void apply(UUID tenant, UUID id, Action action) {
      inner.apply(tenant, id, action);
    }

    @Override
    public UUID create(UUID tenant, UserDirectory.NewUser user) {
      return inner.create(tenant, user);
    }
  }

  private static Account account(String name, String username, boolean enabled, boolean locked) {
    return new Account(
        UUID.randomUUID(), name, username, username + "@example.in", null, enabled, locked);
  }

  private static final class MemoryAccounts implements UserDirectory.Accounts, UserDirectory.Audit {
    private final List<UUID> tenants = new ArrayList<>();
    private final List<Account> rows = new ArrayList<>();
    final List<String> audit = new ArrayList<>();
    final List<UUID> requests = new ArrayList<>();
    final List<Action> applied = new ArrayList<>();
    boolean unavailable;
    Action failOn;
    int lockReads;

    @Override
    public boolean locked(UUID tenant, UUID id) {
      lockReads++;
      return find(tenant, id).orElseThrow().locked();
    }

    Account add(UUID tenant, Account account) {
      tenants.add(tenant);
      rows.add(account);
      return account;
    }

    @Override
    public List<Account> all(UUID tenant) {
      var result = new ArrayList<Account>();
      for (int i = 0; i < rows.size(); i++) {
        if (tenants.get(i).equals(tenant)) {
          result.add(rows.get(i));
        }
      }
      result.sort(Comparator.comparing(Account::username));
      return result;
    }

    @Override
    public Optional<Account> find(UUID tenant, UUID id) {
      return all(tenant).stream().filter(a -> a.id().equals(id)).findFirst();
    }

    @Override
    public void apply(UUID tenant, UUID id, Action action) {
      if (unavailable || action == failOn) {
        throw new IllegalStateException("directory unavailable");
      }
      applied.add(action);
    }

    @Override
    public UUID create(UUID tenant, UserDirectory.NewUser user) {
      if (rows.stream().anyMatch(row -> row.username().equals(user.username()))) {
        throw new UserDirectory.UserExists();
      }
      var account =
          add(
              tenant,
              new Account(
                  UUID.randomUUID(),
                  user.name(),
                  user.username(),
                  user.email(),
                  null,
                  true,
                  false));
      return account.id();
    }

    @Override
    public void record(
        UUID tenant,
        UUID actor,
        UUID user,
        Action action,
        UserDirectory.Outcome outcome,
        UUID request) {
      var prefix = outcome == UserDirectory.Outcome.REQUESTED ? "" : outcome + " ";
      audit.add(prefix + action + " " + tenant + " " + actor + " " + user);
      requests.add(request);
    }
  }
}
