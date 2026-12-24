package com.arkaa.workflow;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.platform.persistence.PersistenceContext;
import com.arkaa.platform.persistence.ServiceMigrations;
import com.arkaa.workflow.adapter.in.web.PipelineController;
import com.arkaa.workflow.adapter.out.persistence.ConnectorAllowList;
import com.arkaa.workflow.adapter.out.persistence.PipelineStore;
import com.arkaa.workflow.adapter.out.persistence.ProcessCheckpointStore;
import com.arkaa.workflow.adapter.out.persistence.ProcessWaitStore;
import com.arkaa.workflow.adapter.out.persistence.TaskCreationStore;
import com.arkaa.workflow.adapter.out.persistence.TaskDecisionStore;
import com.arkaa.workflow.adapter.out.persistence.TaskInboxStore;
import com.arkaa.workflow.application.FacilityTaskRoles;
import com.arkaa.workflow.application.PipelineAdministration;
import com.arkaa.workflow.application.PipelineDefinition;
import com.arkaa.workflow.application.PipelineRepository;
import com.arkaa.workflow.application.ProcessDispatch;
import com.arkaa.workflow.application.TaskInbox;
import com.arkaa.workflow.domain.DiscountApprovalTemplate;
import com.arkaa.workflow.domain.ProcessGraph;
import com.arkaa.workflow.domain.ProcessProgress.Completion;
import com.arkaa.workflow.domain.TaskAssignment;
import com.arkaa.workflow.domain.TaskOutcome;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.postgresql.ds.PGSimpleDataSource;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.server.ResponseStatusException;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.json.JsonMapper;

@Testcontainers
class PipelinePersistenceTest {
  @Container
  static final PostgreSQLContainer DATABASE = new PostgreSQLContainer("postgres:17-alpine");

  private static final PGSimpleDataSource SOURCE = new PGSimpleDataSource();
  private static final UUID HTTP_TENANT = UUID.randomUUID();
  private static final UUID HTTP_FOREIGN = UUID.randomUUID();
  private static final UUID ACTOR = UUID.randomUUID();
  private static final JsonMapper JSON = new JsonMapper();

  @BeforeAll
  static void migrate() {
    SOURCE.setURL(DATABASE.getJdbcUrl());
    SOURCE.setUser(DATABASE.getUsername());
    SOURCE.setPassword(DATABASE.getPassword());
    ServiceMigrations.migrate(SOURCE, "workflow_service");
    var admin = new JdbcTemplate(SOURCE);
    admin.execute("create role workflow_runtime login password 'synthetic'");
    admin.execute("grant select on workflow_service.connector_allowlist to workflow_runtime");
    admin.execute("grant usage on schema workflow_service to workflow_runtime");
    admin.execute(
        "grant select, insert, update on workflow_service.workflow_definition to workflow_runtime");
    admin.execute("grant select, insert on workflow_service.workflow_version to workflow_runtime");
  }

  @Test
  void savesProcessProgressWithScopeAndOptimisticVersion() throws Exception {
    new JdbcTemplate(SOURCE)
        .execute(
            "grant select, insert, update on workflow_service.process_checkpoint to"
                + " workflow_runtime");
    var tenant = UUID.randomUUID();
    var facility = UUID.randomUUID();
    var run = new UuidV7().generate();
    var definition = new UuidV7().generate();
    var progress = List.of(new Completion("condition", true));

    try (var connection = SOURCE.getConnection()) {
      connection.setAutoCommit(false);
      var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      setTenant(jdbc, tenant);
      var store = new ProcessCheckpointStore(new NamedParameterJdbcTemplate(jdbc));
      var scope = new ProcessWaitStore.Scope(tenant, facility, ACTOR);
      assertTrue(store.create(scope, run, definition));
      assertFalse(store.create(scope, run, definition));
      assertTrue(store.save(scope, run, 0, progress));
      assertFalse(store.save(scope, run, 0, List.of()));
      var saved = store.find(scope, run).orElseThrow();
      assertEquals(definition, saved.definitionVersion());
      assertEquals(1L, saved.version());
      assertEquals(progress, saved.completions());
      assertTrue(
          store.find(new ProcessWaitStore.Scope(tenant, UUID.randomUUID(), ACTOR), run).isEmpty());
      var other = UUID.randomUUID();
      setTenant(jdbc, other);
      assertTrue(store.find(new ProcessWaitStore.Scope(other, facility, ACTOR), run).isEmpty());
      connection.rollback();
    }
  }

  @Test
  void resumesEachPersistedWaitOnlyOnceInItsOwnScope() throws Exception {
    new JdbcTemplate(SOURCE)
        .execute(
            "grant select, insert, update on workflow_service.process_wait to workflow_runtime");
    var tenant = UUID.randomUUID();
    var facility = UUID.randomUUID();
    var run = UUID.randomUUID();
    var timer = new UuidV7().generate();
    var event = new UuidV7().generate();
    var correlation = UUID.randomUUID();
    var delivered = UUID.randomUUID();
    var deadline = Instant.parse("2027-01-01T08:00:00Z");

    try (var connection = SOURCE.getConnection()) {
      connection.setAutoCommit(false);
      var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      setTenant(jdbc, tenant);
      var named = new NamedParameterJdbcTemplate(jdbc);
      var waits = new ProcessWaitStore(named);
      var scope = new ProcessWaitStore.Scope(tenant, facility, ACTOR);
      var otherFacility = new ProcessWaitStore.Scope(tenant, UUID.randomUUID(), ACTOR);

      assertTrue(waits.registerTimer(scope, run, timer, deadline));
      assertFalse(waits.registerTimer(scope, run, timer, deadline.minusSeconds(60)));
      assertFalse(waits.hasResumed(scope, run, timer));
      assertFalse(waits.resumeTimer(scope, run, timer, deadline.minusSeconds(1)));
      assertTrue(waits.dueTimers(scope, deadline.minusSeconds(1), 10).isEmpty());
      assertTrue(waits.dueTimers(otherFacility, deadline, 10).isEmpty());
      assertEquals(
          List.of(new ProcessWaitStore.Wait(run, timer)), waits.dueTimers(scope, deadline, 10));
      assertFalse(waits.resumeTimer(otherFacility, run, timer, deadline));
      assertFalse(waits.resumeTimer(scope, UUID.randomUUID(), timer, deadline));
      assertTrue(new ProcessWaitStore(named).resumeTimer(scope, run, timer, deadline));
      assertTrue(new ProcessWaitStore(named).hasResumed(scope, run, timer));
      assertFalse(waits.hasResumed(otherFacility, run, timer));
      assertFalse(waits.hasResumed(scope, UUID.randomUUID(), timer));
      assertFalse(waits.hasResumed(scope, run, UUID.randomUUID()));
      assertFalse(waits.resumeTimer(scope, run, timer, deadline.plusSeconds(1)));
      assertTrue(waits.dueTimers(scope, deadline.plusSeconds(1), 10).isEmpty());

      assertTrue(waits.registerEvent(scope, run, event, "sample.ready.v1", correlation));
      assertTrue(waits.matchingEvents(otherFacility, "sample.ready.v1", correlation, 10).isEmpty());
      assertTrue(waits.matchingEvents(scope, "sample.other.v1", correlation, 10).isEmpty());
      assertEquals(
          List.of(new ProcessWaitStore.Wait(run, event)),
          waits.matchingEvents(scope, "sample.ready.v1", correlation, 10));
      assertFalse(waits.hasResumed(scope, run, event));
      assertFalse(waits.resumeTimer(scope, run, event, deadline));
      assertFalse(waits.resumeEvent(scope, run, event, "sample.other.v1", correlation, delivered));
      assertFalse(
          waits.resumeEvent(scope, run, event, "sample.ready.v1", UUID.randomUUID(), delivered));
      assertFalse(
          waits.resumeEvent(otherFacility, run, event, "sample.ready.v1", correlation, delivered));
      assertTrue(waits.resumeEvent(scope, run, event, "sample.ready.v1", correlation, delivered));
      assertTrue(new ProcessWaitStore(named).hasResumed(scope, run, event));
      assertFalse(waits.resumeEvent(scope, run, event, "sample.ready.v1", correlation, delivered));
      assertTrue(waits.matchingEvents(scope, "sample.ready.v1", correlation, 10).isEmpty());
      assertThrows(IllegalArgumentException.class, () -> waits.dueTimers(scope, deadline, 0));
      assertThrows(
          IllegalArgumentException.class,
          () -> waits.matchingEvents(scope, "sample.ready.v1", correlation, 101));
      assertEquals(
          delivered,
          jdbc.queryForObject(
              "SELECT resumed_event_id FROM workflow_service.process_wait WHERE id = ?",
              UUID.class,
              event));

      setTenant(jdbc, UUID.randomUUID());
      assertEquals(
          0,
          jdbc.queryForObject("SELECT count(*) FROM workflow_service.process_wait", Integer.class));
      assertFalse(waits.hasResumed(scope, run, event));
      connection.rollback();
    }
  }

  @Test
  void taskInboxPagesOnlyOpenAssignmentsWithinTheSelectedFacility() throws Exception {
    var admin = new JdbcTemplate(SOURCE);
    admin.execute("grant select on workflow_service.human_task to workflow_runtime");
    var tenant = UUID.randomUUID();
    var facility = UUID.randomUUID();
    var userTask = new UUID(0, 201);
    var roleTask = new UUID(0, 202);
    var due = Instant.parse("2026-12-12T08:00:00Z");
    insertTask(admin, tenant, facility, userTask, ACTOR, null, due, null);
    insertTask(admin, tenant, facility, roleTask, null, "BILLING_MANAGER", due, null);
    insertTask(admin, tenant, facility, new UUID(0, 203), null, "CASHIER", due, null);
    insertTask(admin, tenant, facility, new UUID(0, 204), ACTOR, null, due, "COMPLETE");
    insertTask(admin, tenant, UUID.randomUUID(), new UUID(0, 205), ACTOR, null, due, null);
    insertTask(admin, UUID.randomUUID(), facility, new UUID(0, 206), ACTOR, null, due, null);

    try (var connection = SOURCE.getConnection()) {
      connection.setAutoCommit(false);
      var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      setTenant(jdbc, tenant);
      var inbox = new TaskInbox(new TaskInboxStore(new NamedParameterJdbcTemplate(jdbc)));
      var scope = new TaskInbox.Scope(tenant, facility, ACTOR, Set.of("BILLING_MANAGER"));
      var first = inbox.list(scope, null, null, 1);
      assertEquals(userTask, first.items().getFirst().id());
      assertEquals(
          roleTask, inbox.list(scope, null, first.nextCursor(), 1).items().getFirst().id());
      assertEquals(
          List.of(roleTask),
          inbox.list(scope, TaskInbox.Assignment.ROLE, null, 10).items().stream()
              .map(TaskInbox.Item::id)
              .toList());
      var unknownRole = new TaskInbox.Scope(tenant, facility, ACTOR, Set.of());
      assertTrue(inbox.list(unknownRole, TaskInbox.Assignment.ROLE, null, 10).items().isEmpty());
      connection.rollback();
    }
  }

  @Test
  void discountDecisionBelongsToOneRunAndRequester() throws Exception {
    new JdbcTemplate(SOURCE)
        .execute("grant select, insert, update on workflow_service.human_task to workflow_runtime");
    var tenant = UUID.randomUUID();
    var facility = UUID.randomUUID();
    var task = new UuidV7().generate();
    var scope = new ProcessDispatch.Scope(tenant, facility, UUID.randomUUID());
    var review = new ProcessDispatch.Request(scope, "review", ProcessGraph.Kind.APPROVAL);
    var route =
        new DiscountApprovalTemplate.Route(
            DiscountApprovalTemplate.Role.BILLING_MANAGER, Instant.EPOCH);
    try (var connection = SOURCE.getConnection()) {
      connection.setAutoCommit(false);
      var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      setTenant(jdbc, tenant);
      var named = new NamedParameterJdbcTemplate(jdbc);
      var store = new TaskCreationStore(named);
      assertTrue(store.openOrRead(review, task, ACTOR, route).isEmpty());
      var approver =
          new TaskInbox.Scope(tenant, facility, UUID.randomUUID(), Set.of("BILLING_MANAGER"));
      var approval = new TaskOutcome(TaskOutcome.Kind.APPROVAL, TaskOutcome.Decision.APPROVE, null);
      assertTrue(new TaskDecisionStore(named).decide(approver, task, approval));
      assertEquals(Optional.of(approval.decision()), store.openOrRead(review, task, ACTOR, route));
      var foreign = new ProcessDispatch.Scope(tenant, facility, UUID.randomUUID());
      var other = new ProcessDispatch.Request(foreign, "review", ProcessGraph.Kind.APPROVAL);
      assertTrue(store.openOrRead(other, task, ACTOR, route).isEmpty());
      assertTrue(store.openOrRead(review, task, UUID.randomUUID(), route).isEmpty());
      connection.rollback();
    }
  }

  @Test
  void createsOneTaskPerIdentifierAndMakesItAvailableToItsAssignee() throws Exception {
    var admin = new JdbcTemplate(SOURCE);
    admin.execute("grant select, insert on workflow_service.human_task to workflow_runtime");
    var tenant = UUID.randomUUID();
    var facility = UUID.randomUUID();
    var assignee = UUID.randomUUID();
    var task = new UuidV7().generate();
    var due = Instant.parse("2027-01-01T08:00:00Z");
    var assignment = new TaskAssignment(tenant, assignee, null);

    try (var connection = SOURCE.getConnection()) {
      connection.setAutoCommit(false);
      var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      setTenant(jdbc, tenant);
      var named = new NamedParameterJdbcTemplate(jdbc);
      var creation = new TaskCreationStore(named);
      var inbox = new TaskInbox(new TaskInboxStore(named));
      assertTrue(
          creation.create(task, facility, ACTOR, assignment, TaskOutcome.Kind.HUMAN_TASK, due));
      assertFalse(
          creation.create(task, facility, ACTOR, assignment, TaskOutcome.Kind.HUMAN_TASK, due));

      var scope = new TaskInbox.Scope(tenant, facility, assignee, Set.of());
      assertEquals(
          List.of(new TaskInbox.Item(task, TaskOutcome.Kind.HUMAN_TASK, due)),
          inbox.list(scope, TaskInbox.Assignment.USER, null, 25).items());
      var otherFacility = new TaskInbox.Scope(tenant, UUID.randomUUID(), assignee, Set.of());
      assertTrue(inbox.list(otherFacility, TaskInbox.Assignment.USER, null, 25).items().isEmpty());
      connection.rollback();
    }
  }

  @Test
  void taskDecisionRequiresTheScopedAssigneeAndRecordsOnlyOneOutcome() throws Exception {
    var admin = new JdbcTemplate(SOURCE);
    var tenant = UUID.randomUUID();
    var facility = UUID.randomUUID();
    var approver = UUID.randomUUID();
    var task = UUID.randomUUID();
    admin.update(
        """
        INSERT INTO workflow_service.human_task
          (id, tenant_id, facility_id, kind, assignee_role, requester_id, due_at, created_by, updated_by)
        VALUES (?, ?, ?, 'APPROVAL', 'BILLING_MANAGER', ?, now(), ?, ?)
        """,
        task,
        tenant,
        facility,
        ACTOR,
        ACTOR,
        ACTOR);
    var directApproval = UUID.randomUUID();
    admin.update(
        """
        INSERT INTO workflow_service.human_task
          (id, tenant_id, facility_id, kind, assignee_user, requester_id, due_at, created_by, updated_by)
        VALUES (?, ?, ?, 'APPROVAL', ?, ?, now(), ?, ?)
        """,
        directApproval,
        tenant,
        facility,
        approver,
        ACTOR,
        ACTOR,
        ACTOR);
    var rejection =
        new TaskOutcome(TaskOutcome.Kind.APPROVAL, TaskOutcome.Decision.REJECT, "Over the limit");
    var approval = new TaskOutcome(TaskOutcome.Kind.APPROVAL, TaskOutcome.Decision.APPROVE, null);
    admin.execute("grant select, update on workflow_service.human_task to workflow_runtime");
    try (var connection = SOURCE.getConnection()) {
      connection.setAutoCommit(false);
      var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      setTenant(jdbc, tenant);
      var decisions = new TaskDecisionStore(new NamedParameterJdbcTemplate(jdbc));
      var grants = Set.of("BILLING_MANAGER");
      assertFalse(
          decisions.decide(new TaskInbox.Scope(tenant, facility, ACTOR, grants), task, approval));
      assertFalse(
          decisions.decide(
              new TaskInbox.Scope(tenant, UUID.randomUUID(), approver, grants), task, approval));
      assertFalse(
          decisions.decide(
              new TaskInbox.Scope(tenant, facility, approver, Set.of()), task, approval));
      assertFalse(
          decisions.decide(
              new TaskInbox.Scope(tenant, facility, approver, Set.of()), directApproval, approval));
      var scope = new TaskInbox.Scope(tenant, facility, approver, grants);
      assertTrue(decisions.decide(scope, directApproval, approval));
      assertTrue(decisions.decide(scope, task, rejection));
      assertFalse(decisions.decide(scope, task, approval));
      var recorded =
          jdbc.queryForMap(
              "select decision, decided_by, decision_comment, version from"
                  + " workflow_service.human_task where id = ?",
              task);
      assertEquals("REJECT", recorded.get("decision"));
      assertEquals(approver, recorded.get("decided_by"));
      assertEquals("Over the limit", recorded.get("decision_comment"));
      assertEquals(1L, recorded.get("version"));
      connection.rollback();
    }
  }

  private static void insertTask(
      JdbcTemplate jdbc,
      UUID tenant,
      UUID facility,
      UUID id,
      UUID user,
      String role,
      Instant due,
      String decision) {
    var timestamp = OffsetDateTime.ofInstant(due, ZoneOffset.UTC);
    jdbc.update(
        """
        INSERT INTO workflow_service.human_task
            (id, tenant_id, facility_id, kind, assignee_user, assignee_role, requester_id,
             due_at, decided_by, decided_at, decision, created_by, updated_by)
        VALUES (?, ?, ?, 'HUMAN_TASK', ?, ?, ?, ?, ?, ?, ?, ?, ?)
        """,
        id,
        tenant,
        facility,
        user,
        role,
        ACTOR,
        timestamp,
        decision == null ? null : ACTOR,
        decision == null ? null : timestamp,
        decision,
        ACTOR,
        ACTOR);
  }

  @Test
  @SuppressWarnings("unchecked")
  void listsLiveTenantPipelinesInCodeOrderPageByPageWithoutDeletedOnes() throws Exception {
    UUID tenant = UUID.randomUUID();
    var admin = new JdbcTemplate(SOURCE);
    for (String code : List.of("b-second", "a-first", "c-deleted")) {
      admin.update(
          """
          insert into workflow_service.workflow_definition
            (id, tenant_id, def_code, published_version, created_by, updated_by, deleted_at, deleted_by)
          values (?, ?, ?, ?, ?, ?, ?, ?)
          """,
          new UuidV7().generate(),
          tenant,
          code,
          code.startsWith("a") ? 1 : null,
          ACTOR,
          ACTOR,
          code.startsWith("c") ? OffsetDateTime.now(ZoneOffset.UTC) : null,
          code.startsWith("c") ? ACTOR : null);
    }
    try (var connection = SOURCE.getConnection()) {
      connection.setAutoCommit(false);
      var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      var controller =
          new PipelineController(
              new PipelineAdministration(new PipelineStore(jdbc), new ConnectorAllowList(jdbc)));
      setTenant(jdbc, tenant);
      PersistenceContext.run(
          new TenantContext(tenant),
          ACTOR,
          () -> {
            var first = controller.list(null, 1);
            var firstItems = (List<Map<String, Object>>) first.get("items");
            assertEquals("a-first", firstItems.getFirst().get("code"));
            assertEquals(1, firstItems.getFirst().get("publishedVersion"));
            var second = controller.list((String) first.get("nextCursor"), 1);
            var secondItems = (List<Map<String, Object>>) second.get("items");
            assertEquals("b-second", secondItems.getFirst().get("code"));
            assertFalse(secondItems.getFirst().containsKey("publishedVersion"));
            assertFalse(second.containsKey("nextCursor"));
          });
      connection.rollback();
    }
  }

  @Test
  @SuppressWarnings("unchecked")
  void uploadsImmutableVersionsPublishesOnlyAsTenantAdminAndIsolatesTenants() throws Exception {
    UUID tenant = UUID.randomUUID();
    UUID foreign = UUID.randomUUID();
    var original =
        JSON.readTree(
            """
            {"schemaVersion":1,"code":"example","steps":[{"kind":"source","connector":"demo"},
              {"kind":"write","connector":"demo"}]}
            """);
    var newer =
        JSON.readTree(
            """
            {"schemaVersion":1,"code":"example","steps":[{"kind":"source","connector":"demo"}]}
            """);
    try (var connection = SOURCE.getConnection()) {
      connection.setAutoCommit(false);
      var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
      var admin = new JdbcTemplate(SOURCE);
      for (String kind : List.of("source", "write")) {
        admin.update(
            """
            insert into workflow_service.connector_allowlist
              (id, tenant_id, connector_code, step_kind, created_by, updated_by) values (?, ?, 'demo', ?, ?, ?)
            """,
            new UuidV7().generate(),
            tenant,
            kind,
            ACTOR,
            ACTOR);
      }
      var controller =
          new PipelineController(
              new PipelineAdministration(new PipelineStore(jdbc), new ConnectorAllowList(jdbc)));
      setTenant(jdbc, tenant);
      PersistenceContext.run(
          new TenantContext(tenant),
          ACTOR,
          () -> {
            assertEquals(1, controller.upload(original, "upload-1").get("version"));
            assertEquals(2, controller.upload(newer, "upload-2").get("version"));
            assertEquals(1, controller.upload(original, "upload-1").get("version"));
            assertThrows(
                PipelineRepository.KeyReuse.class, () -> controller.upload(newer, "upload-1"));
            assertEquals(original, controller.get("example", 1));
            assertEquals(newer, controller.get("example", 2));
            var rows = List.<Map<String, Object>>of(Map.of("example", "synthetic"));
            assertEquals(
                rows,
                controller.dryRun(
                    "example", 1, new PipelineController.Samples(rows, Map.of()), "dry-run"));
            assertEquals(
                0,
                jdbc.queryForObject(
                    """
                    select count(*) from workflow_service.workflow_definition where published_version is not null
                    """,
                    Integer.class));
            controller.publish(
                "example", 2, new PipelineController.Samples(rows, Map.of()), "publish-2");
            assertEquals(
                2,
                jdbc.queryForObject(
                    "select published_version from workflow_service.workflow_definition",
                    Integer.class));
            var listed = (List<Map<String, Object>>) controller.list(null, 50).get("items");
            assertEquals(1, listed.size());
            assertEquals("example", listed.getFirst().get("code"));
            assertEquals(2, listed.getFirst().get("latestVersion"));
            assertEquals(2, listed.getFirst().get("publishedVersion"));
            var invalid =
                assertThrows(
                    PipelineDefinition.Invalid.class,
                    () ->
                        controller.upload(
                            JSON.readTree("{\"steps\":[],\"unexpected\":true}"), "invalid"));
            assertEquals(
                HttpStatus.UNPROCESSABLE_ENTITY.value(), controller.invalid(invalid).getStatus());
            assertEquals(
                invalid.errors(), controller.invalid(invalid).getProperties().get("errors"));
            assertEquals(
                2,
                jdbc.queryForObject(
                    "select count(*) from workflow_service.workflow_version", Integer.class));
          });
      connection.commit();
      setTenant(jdbc, foreign);
      PersistenceContext.run(
          new TenantContext(foreign),
          ACTOR,
          () -> {
            assertEquals(List.of(), controller.list(null, 50).get("items"));
            var missing =
                assertThrows(ResponseStatusException.class, () -> controller.get("example", 1));
            assertEquals(HttpStatus.NOT_FOUND, missing.getStatusCode());
            assertThrows(
                PipelineDefinition.Invalid.class, () -> controller.upload(original, "foreign"));
            assertEquals(
                0,
                jdbc.queryForObject(
                    "select count(*) from workflow_service.workflow_version", Integer.class));
          });
    }
  }

  @Test
  void servesDirectAndConfirmedRoleTasksWithoutExposingForeignAssignments() throws Exception {
    var db = new JdbcTemplate(SOURCE);
    db.execute("grant select on workflow_service.human_task to workflow_runtime");
    var direct = new UuidV7().generate();
    var role = new UuidV7().generate();
    var due = Instant.parse("2027-01-01T08:00:00Z");
    insertTask(db, HTTP_TENANT, ACTOR, direct, ACTOR, null, due, null);
    insertTask(db, HTTP_TENANT, ACTOR, role, null, "BILLING_MANAGER", due, null);
    insertTask(db, HTTP_TENANT, ACTOR, new UuidV7().generate(), null, "CASHIER", due, null);
    insertTask(db, HTTP_TENANT, UUID.randomUUID(), new UuidV7().generate(), ACTOR, null, due, null);

    try (var client = HttpClient.newHttpClient();
        var app = startWorkflow()) {
      int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
      String root = "http://127.0.0.1:" + port + "/api/v1/workflow-tasks";

      var compact =
          exchange(
              client,
              "http://127.0.0.1:" + port + "/api/workflow/v1/tasks?assignment=USER",
              "GET",
              "viewer",
              "");
      assertEquals(List.of(direct.toString()), taskIds(compact.body()));
      var mine = exchange(client, root + "?assignment=USER", "GET", "viewer", "");
      assertEquals(200, mine.statusCode(), mine.body());
      assertEquals(List.of(direct.toString()), taskIds(mine.body()));
      var roleTasks = exchange(client, root + "?assignment=ROLE", "GET", "viewer", "");
      assertEquals(200, roleTasks.statusCode(), roleTasks.body());
      assertEquals(List.of(role.toString()), taskIds(roleTasks.body()));
      var combined = exchange(client, root, "GET", "viewer", "");
      assertEquals(
          Set.of(direct.toString(), role.toString()), Set.copyOf(taskIds(combined.body())));
      assertEquals(
          403, exchange(client, root + "?assignment=ROLE", "GET", "foreign", "").statusCode());
      assertEquals(List.of(), taskIds(exchange(client, root, "GET", "foreign", "").body()));
      assertEquals(
          400, exchange(client, root + "?cursor=invalid", "GET", "viewer", "").statusCode());
      assertEquals(400, exchange(client, root + "?limit=0", "GET", "viewer", "").statusCode());
    }
  }

  private static List<String> taskIds(String body) {
    return JSON.readTree(body)
        .path("items")
        .valueStream()
        .map(item -> item.path("id").asString())
        .toList();
  }

  @Test
  void servesSignedTenantWorkflowRequests() throws Exception {
    var db = new JdbcTemplate(SOURCE);
    db.update(
        """
        insert into workflow_service.connector_allowlist
          (id, tenant_id, connector_code, step_kind, created_by, updated_by)
        values (?, ?, 'sample', 'source', ?, ?)
        """,
        new UuidV7().generate(),
        HTTP_TENANT,
        ACTOR,
        ACTOR);
    try (var client = HttpClient.newHttpClient();
        var app = startWorkflow()) {
      int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
      String root = "http://127.0.0.1:" + port + "/api/workflow/v1/pipelines";
      String definition =
          """
          {"schemaVersion":1,"code":"sample","steps":[{"kind":"source","connector":"sample"}]}
          """;
      assertEquals(403, exchange(client, root, "POST", "viewer", definition).statusCode());
      var created = exchange(client, root, "POST", "editor", definition);
      assertEquals(201, created.statusCode(), created.body());
      String version = root + "/sample/versions/1";
      assertEquals(200, exchange(client, version, "GET", "editor", "").statusCode());
      assertEquals(404, exchange(client, version, "GET", "foreign", "").statusCode());
      String rows = "{\"rows\":[{\"item\":\"sample\"}]}";
      var dryRun = exchange(client, version + ":dry-run", "POST", "editor", rows);
      assertEquals(200, dryRun.statusCode(), dryRun.body());
      assertEquals("sample", JSON.readTree(dryRun.body()).get(0).path("item").asString());
      assertEquals(
          0,
          db.queryForObject(
              """
              select count(*) from workflow_service.workflow_definition
              where tenant_id = ? and published_version is not null
              """,
              Integer.class,
              HTTP_TENANT));
      assertEquals(
          0,
          db.queryForObject(
              "select count(*) from workflow_service.outbox_event where tenant_id = ?",
              Integer.class,
              HTTP_TENANT));
      assertEquals(
          403, exchange(client, version + ":publish", "POST", "editor", rows).statusCode());
      assertEquals(
          403, exchange(client, version + ":publish", "POST", "role-only", rows).statusCode());
      assertEquals(
          403, exchange(client, version + ":publish", "POST", "facility", rows).statusCode());
      assertEquals(
          422,
          exchange(client, version + ":publish", "POST", "admin", "{\"rows\":[]}").statusCode());
      assertEquals(204, exchange(client, version + ":publish", "POST", "admin", rows).statusCode());
      assertEquals(403, exchange(client, root, "GET", "viewer", "").statusCode());
      assertEquals(400, exchange(client, root + "?limit=0", "GET", "editor", "").statusCode());
      var listed = exchange(client, root + "?limit=100", "GET", "editor", "");
      assertEquals(200, listed.statusCode(), listed.body());
      var sample =
          JSON.readTree(listed.body())
              .path("items")
              .valueStream()
              .filter(item -> "sample".equals(item.path("code").asString()))
              .findFirst()
              .orElseThrow();
      assertEquals(1, sample.path("publishedVersion").asInt());
      assertFalse(sample.has("definition"));
      var foreign = exchange(client, root, "GET", "foreign", "");
      assertEquals(200, foreign.statusCode());
      assertTrue(
          JSON.readTree(foreign.body())
              .path("items")
              .valueStream()
              .noneMatch(item -> "sample".equals(item.path("code").asString())));
      assertEquals(
          1,
          db.queryForObject(
              """
              select published_version from workflow_service.workflow_definition where tenant_id = ?
              """,
              Integer.class,
              HTTP_TENANT));
    }
  }

  @Test
  void servesPipelineRunsOnlyToCallersWithTheRunPermission() throws Exception {
    var db = new JdbcTemplate(SOURCE);
    db.execute("grant select, insert, update on workflow_service.pipeline_run to workflow_runtime");
    db.execute(
        "grant select, insert, update on workflow_service.pipeline_run_step to workflow_runtime");
    db.update(
        """
        insert into workflow_service.connector_allowlist
          (id, tenant_id, connector_code, step_kind, created_by, updated_by)
        values (?, ?, 'runnable', 'source', ?, ?)
        """,
        new UuidV7().generate(),
        HTTP_TENANT,
        ACTOR,
        ACTOR);
    try (var client = HttpClient.newHttpClient();
        var app = startWorkflow("arkaa.workflow.run-checkpoint-key=" + "A".repeat(43) + "=")) {
      int port = ((ServletWebServerApplicationContext) app).getWebServer().getPort();
      String root = "http://127.0.0.1:" + port + "/api/workflow/v1";
      String definition =
          """
          {"schemaVersion":1,"code":"runnable","steps":[{"kind":"source","connector":"runnable"}]}
          """;
      String upload = UUID.randomUUID().toString();
      var created = exchange(client, root + "/pipelines", "POST", "admin", definition, upload);
      assertEquals(201, created.statusCode(), created.body());
      String version = root + "/pipelines/runnable/versions/1";
      String rows = "{\"rows\":[{\"item\":\"runnable\"}]}";
      String publish = UUID.randomUUID().toString();
      var published = exchange(client, version + ":publish", "POST", "admin", rows, publish);
      assertEquals(204, published.statusCode(), published.body());

      String key = UUID.randomUUID().toString();
      assertEquals(403, exchange(client, version + "/runs", "POST", "admin", "", key).statusCode());
      assertEquals(
          400, exchange(client, version + "/runs", "POST", "runner", "", "not-a-key").statusCode());
      assertEquals(
          404,
          exchange(client, root + "/pipelines/absent/versions/1/runs", "POST", "runner", "", key)
              .statusCode());
      var started = exchange(client, version + "/runs", "POST", "runner", "", key);
      assertEquals(202, started.statusCode(), started.body());
      var run = JSON.readTree(started.body());
      assertEquals("PENDING", run.path("status").asString());
      assertEquals("runnable", run.path("pipelineCode").asString());
      var repeated = exchange(client, version + "/runs", "POST", "runner", "", key);
      assertEquals(run.path("id").asString(), JSON.readTree(repeated.body()).path("id").asString());

      String read = root + "/pipeline-runs/" + run.path("id").asString();
      var found = exchange(client, read, "GET", "runner", "", key);
      assertEquals(200, found.statusCode(), found.body());
      assertEquals(run.path("id").asString(), JSON.readTree(found.body()).path("id").asString());
      assertEquals(403, exchange(client, read, "GET", "foreign", "", key).statusCode());
      assertEquals(404, exchange(client, read, "GET", "foreign-runner", "", key).statusCode());
      assertEquals(
          404,
          exchange(client, root + "/pipeline-runs/" + UUID.randomUUID(), "GET", "runner", "", key)
              .statusCode());
    }
  }

  private static org.springframework.context.ConfigurableApplicationContext startWorkflow(
      String... extra) {
    return new SpringApplicationBuilder(WorkflowApplication.class, TestTokens.class)
        .properties(extra)
        .properties(
            "server.port=0",
            "spring.datasource.url=" + DATABASE.getJdbcUrl(),
            "spring.datasource.username=workflow_runtime",
            "spring.datasource.password=synthetic",
            "spring.main.lazy-initialization=true",
            "spring.security.oauth2.resourceserver.jwt.issuer-uri=http://127.0.0.1:1",
            "arkaa.security.audience=sample")
        .run();
  }

  private static HttpResponse<String> exchange(
      HttpClient client, String url, String method, String token, String body) throws Exception {
    return exchange(client, url, method, token, body, "sample-operation");
  }

  private static HttpResponse<String> exchange(
      HttpClient client, String url, String method, String token, String body, String key)
      throws Exception {
    UUID tenant = token.startsWith("foreign") ? HTTP_FOREIGN : HTTP_TENANT;
    var request =
        HttpRequest.newBuilder(URI.create(url))
            .header("X-Tenant-Id", tenant.toString())
            .header("X-Facility-Id", ACTOR.toString())
            .header("Authorization", "Bearer " + token)
            .header("Idempotency-Key", key)
            .header("Content-Type", "application/json")
            .method(method, HttpRequest.BodyPublishers.ofString(body))
            .build();
    return client.send(request, HttpResponse.BodyHandlers.ofString());
  }

  static class TestTokens {
    @Bean
    FacilityTaskRoles taskRoles() {
      return (tenant, facility, actor) ->
          HTTP_TENANT.equals(tenant) && ACTOR.equals(facility) && ACTOR.equals(actor)
              ? Optional.of(Set.of("BILLING_MANAGER"))
              : Optional.empty();
    }

    @Bean
    @Primary
    JwtDecoder testDecoder() {
      return value ->
          Jwt.withTokenValue(value)
              .header("alg", "RS256")
              .subject(ACTOR.toString())
              .claim(
                  "tenant_id",
                  (value.startsWith("foreign") ? HTTP_FOREIGN : HTTP_TENANT).toString())
              .claim("facility_id", ACTOR.toString())
              .claim(
                  "realm_access",
                  Map.of("roles", value.equals("role-only") ? List.of("tenant-admin") : List.of()))
              .claim(
                  "permissions",
                  switch (value) {
                    case "viewer", "role-only" -> Map.of();
                    case "admin" ->
                        Map.of("HUB.EDITOR.EDIT", "TENANT", "HUB.PIPELINE.PUBLISH", "TENANT");
                    case "runner", "foreign-runner" ->
                        Map.of("HUB.EDITOR.EDIT", "TENANT", "HUB.PIPELINE.RUN", "TENANT");
                    case "facility" ->
                        Map.of("HUB.EDITOR.EDIT", "TENANT", "HUB.PIPELINE.PUBLISH", "FACILITY");
                    default -> Map.of("HUB.EDITOR.EDIT", "TENANT");
                  })
              .build();
    }
  }

  private static void setTenant(JdbcTemplate jdbc, UUID tenant) {
    jdbc.execute("set local role workflow_runtime");
    jdbc.queryForObject(
        "select set_config('app.tenant_id', ?, true)", String.class, tenant.toString());
  }
}
