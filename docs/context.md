# Context - arkaa-platform

Phase 0 starts with a Java 25 and Spring Boot 4 Maven reactor. It contains the
Arkaa BOM, shared kernel, platform starter, service placeholders and a runnable
compact application. Run `./mvnw verify` from the repository root with a Java 25
JDK to run static analysis, check the domain layer, and generate coverage reports.
Register new services as test dependencies in `architecture-tests/pom.xml` so
the domain rule includes their classes.

The file module provides `initiate`, `complete` and `download`, versioned
object storage and scanning adapters, and tenant-scoped `file_store`
metadata. Import `FileConfiguration` and supply the access, download audit
and scanner beans. Grant the runtime role schema usage and SELECT, INSERT
and UPDATE on the table. Upload and download links default to five minutes
and 60 seconds respectively. The `fil.file.available.v1` and
`fil.file.quarantined.v1` events, pending cleanup after 24 hours, and deriving
`retain_until` are follow-up work.

Pull requests verify the reactor, publish coverage and test reports, and scan
the dependency inventory. Domain and application code in changed modules must
meet 80% line coverage. Pull requests build and scan the compact
application image without publishing it (`image-check`, the DEP-008 reusable workflow pinned
by commit; `scripts/test_ci_workflow.py` guards it). Pushes to main and version tags publish and
scan the compact application image by digest. The runtime stage applies
Alpine security updates at build time (`apk upgrade --no-cache`) and runs as
`10001:10001`; `scripts/test_dockerfile.py` guards both. Version tags publish a release
after the scan passes. The scheduled dependency check runs when the repository
has an `NVD_API_KEY` secret.

The shared kernel provides immutable tenant and facility contexts, UUID v7,
typed clinical references, exact decimal money and quantity, and RFC 9457 problem
details with stable codes. Its Maven build enforces 90% line coverage.

Services using PostgreSQL import `PersistenceConfiguration` and bind a
`PersistenceContext` before entering a transaction. JPA and JDBC share that
transaction's tenant setting. `AuditedEntity` fills the audit metadata and JPA
maintains the optimistic lock version.

Run `ServiceMigrations.migrate` with migration credentials for each service's
`<name>service` schema. Add migrations under `db/migration/<name>service` and
call `enable_tenant_rls` for each tenant-owned table. Give the runtime role the
required grants without ownership, superuser or BYPASSRLS privileges.

Publish an `EventEnvelope` through `EventPublisher` in the state-change
transaction. Import `EventingConfiguration` and set `arkaa.events.schema` to
the migrated service schema. Compact runtimes include
`spring-modulith-starter-jdbc`, set `spring.modulith.events.jdbc.schema` to that
schema, and disable its schema initialization. Use synchronous transactional
listeners to retain the scoped tenant. Retry failed publications under the same
tenant and a worker actor.

Distributed runtimes enable `distributed`, supply a broker producer with
acknowledgements, and set `arkaa.events.topic`. Register an
`EventMaintenance.TenantSource` to run tenant-scoped relay and cleanup under a
system actor. Set `arkaa.events.batch-delay` to control the interval and
`arkaa.events.retention` to an approved ISO-8601 duration to enable cleanup of
completed records. Grant the worker delete access only when cleanup is enabled.
Delivery is at least once and ordered per subject. `ProcessedEvents` guards
database effects in the consumer transaction.

The audit module supplies capture and store configurations for audited writes
and reads. Supply a transactional event sink, tenant enumeration and alert
routing. Run migrations with the migration role and grant the audit runtime
schema and sequence usage plus SELECT and INSERT on the log. The runtime role
holds no DDL rights and production partitions come from the deploy migration
step. To opt into the scheduler outside that path, set
`arkaa.audit.partition-provisioner.enabled=true` and supply a separate
`auditPartitionMigrationDataSource` with migration credentials. Missing
partitions are reported by UTC month. The integrity job checks each tenant chain nightly. Signed checkpoints for
detecting tail deletion are follow-up work.

Servlet APIs import `ResourceServerConfiguration` and configure
`spring.security.oauth2.resourceserver.jwt.issuer-uri` and
`arkaa.security.audience`. Keycloak access tokens carry UUID `sub`,
`tenant_id`, `facility_id`, optional `department_id`, and a `permissions`
object mapping permission codes to `OWN`, `DEPARTMENT`, `FACILITY`, or
`TENANT`. The tenant and facility request headers must match the signed claims.
Use `@RequiresPermission` on protected methods and
`RequestDataScope.requireAccess` with trusted record attributes. The request
filter also binds the actor and tenant for persistence. IAM can implement
`BreakGlassHook` to initiate its emergency-access workflow.

The notification module supplies tenant-scoped template, rule and delivery
log tables. Run `ServiceMigrations.migrate` for `notification_service` and
grant the runtime role schema usage and only the required table privileges.
The provider port accepts rendered SMS, WhatsApp and email messages. Pass
the console stream to `ConsoleNotificationProvider` to simulate submission.
It prints the channel and synthetic receipt. Event routing, rule evaluation
and live delivery are follow-up work.

The configuration module resolves effective settings in department, facility,
tenant and platform-default order. Migrate `configuration_service` and grant runtime
read access. Use `ConfigurationStore` in a tenant transaction with trusted scope
IDs. On entity writes, pass required-rule and option lookups to `ExtValidator`.
Call `NumberSeriesStore` within the transaction that finalises the record. Provision
invoice series and facility registration mappings through trusted billing configuration;
the allocation runtime reads those mappings and updates only counters and the ledger.
Facilities in one tenant with the same registration share the financial-year sequence.
Cancellation records the reason while preserving the allocation.
CFG-101: `BILL_OF_SUPPLY` and `CREDIT_NOTE` series also belong to a GST registration, with the
same tenant-wide, gap-free, financial-year rules as `INVOICE`; each needs the invoice series of that
registration in the same tenant, a registration has one series per code across tenants, and their
numbers are limited to 16 characters (letters, digits, `-` and `/`).
`GlobalIndicatorLookup` serves selectable values with tenant display overrides.
Use a read-only tenant transaction for the five-minute cache. Phase 0 detail
seeds are demo-only. Enable them explicitly for demo environments.
The configuration executable serves the Global Indicators API for tenant administrators.
Grant its runtime read access to both catalog tables and read/insert/update/delete on
`global_indicator_label`. Setting or clearing display text evicts the affected tenant's
cached values after commit. The catalog owner maintains shared values and codes.

The gateway executable loads routes from runtime configuration. Set the token
issuer and audience, the shared counter address, tenant host mappings, and
positive tenant and public limits before startup. Public document verification
uses a per-client-address limit. A configured trusted ingress must overwrite
forwarded host and address headers with single authoritative values.

The workflow executable serves immutable pipeline versions. Migrate `workflow_service`.
Platform operations maintain `connector_allowlist` for each tenant, connector and step
kind. Give the application read-only access to the allow-list and insert/read access
to version rows. Unknown combinations are denied. The tenant-scoped `HUB.EDITOR.EDIT` grant allows upload
and test. Publishing requires tenant-scoped `HUB.PIPELINE.PUBLISH`, reserved for tenant
administrators, and only succeeds after
validation and successful evaluation of supplied sample rows. Dry runs invoke no
connectors and persist no results.

The organisation executable exposes the current tenant profile and facility administration.
Migrate `organisation_service` and grant the runtime tenant-scoped access to profiles,
facilities and the event outbox. Facility codes are immutable. Deactivation preserves the
record and its effective date. Tenant onboarding and occupancy-dependent bed changes
remain separate workflows. The service relays its outbox per tenant under a fixed system
actor; it lists tenants through `organisation_service.list_tenant_ids()`, which returns ids
only and is executable by `organisation_service_app` alone (CORE-044).

CORE-033 in progress: service schemas use the `<name>_service` suffix and migration
baselines use timestamped names. Tenant policies use table-specific names, and
the shared indicator catalogue uses the reserved platform tenant. Schema tests apply
the fresh baseline and check names, required columns and row security. Run
`config/provision-service-schemas.sql` with the database administrator before applying
the migrations as each schema owner, then run it again to assign runtime privileges.
The deployment partition job still needs to be aligned with the renamed audit schema.

CORE-018 registers profiles without employment. GET and POST /api/v1/practitioners/{id}/facilities
use tenant PRC.S01.VIEW and PRC.S02.EDIT. Trusted organisation and credentialing imports must
maintain department_location and credential_approval (one record per approved interval, soft-delete
to revoke). The application has read-only access to these inputs. Missing evidence rejects assignment.
An unverified assignment returns HTTP 422 with problem code PRC-ASSIGNMENT-UNVERIFIED.
The response omits identifiers and does not disclose which evidence exists.
Assignments are historical records and do not authorize clinical operations.

CORE-019 serves search, duplicates, export and imports under `/api/v1/patients`.
Migrate `patient_service` and reapply runtime grants. Supply `arkaa.patient.key-version`,
`encryption-key` and `search-key` under the same prefix with distinct 32-byte
base64 keys. All operations use the signed tenant and selected facility.
Search and duplicate checks require `PAT.PATIENT.READ`. CSV export also requires
`PAT.PATIENT.EXPORT`. Use a facility or tenant grant and an Idempotency-Key per
request. Follow nextCursor or X-Next-Cursor for subsequent pages. The append-only
patient_access table records the actor, operation and subject keys before release.

Only a trusted administrator can classify a record STANDARD. Unknown, restricted,
VIP and medico-legal records stay hidden, including active protective flags.
No patient access exception is enabled. The import endpoint accepts a normalized
adult row from `arkaa.patient.pipeline-actor` with `PAT.PATIENT.IMPORT` and a
matching unexpired patient_import_allocation. The trusted number allocator
provisions that reservation for the facility, pipeline actor and request key.
Imports remain unclassified and initiate neither billing nor a visit.
File parsing belongs to the import pipeline. Manual registration is required
for ambiguous matches and minors.

CORE-037: `POST /api/v1/patients` registers a patient at the selected facility (facility or
tenant `PAT.PATIENT.CREATE`, Idempotency-Key per registrar). The UHID is the facility prefix and an
eight-digit number from `patient_uhid_series`, which an administrator provisions per facility with a
prefix unique in the tenant (import UHIDs must not use a series prefix); the application role may
only read and advance it, and a facility without a series answers 422
`UHID_SERIES_MISSING`. New patients stay UNKNOWN for disclosure until classified. Possible duplicates
(same mobile and name, any classification) are kept in `patient_duplicate_candidate` and never
returned; a match on a verified identifier would be refused with 409 `PATIENT_DUPLICATE`, which
cannot happen until identity numbers are accepted. Registration is audited as REGISTER and publishes `pat.patient.registered.v1` (patient id
only) through the outbox to `patient.events`; Aadhaar, PAN and passport are not accepted here.
CORE-038: `GET /api/v1/patients/{id}` (`PAT.PATIENT.READ`) answers a patient visible at the facility,
or one the caller registered there that is not yet classified (never VIP or medico-legal); anything
else is 404 `PATIENT_NOT_FOUND`. Reads are audited as READ; the mobile is masked. List and duplicate
rows carry the UHID and the masked mobile (first two and last two digits, as every response).
PAT-101: `POST /api/v1/patients/{id}/documents` (`PAT.CARD.PRINT`) issues a registration card
(CR80) or slip (A5) through the document service; a reprint needs a reason, prints `REPRINT n` and
is audited; only a rendered document is recorded (append-only `patient_printed_document`) and
announced as `pat.patient.document-issued.v1` (patient id, type and reprint number only).
`GET /api/v1/patients/{id}/documents` (`PAT.PATIENT.READ`) lists them newest first, 50 a page, and
is audited as READ_PRINTED_DOCUMENTS. Without `arkaa.patient.document-service.url` and a service
credential every print answers 503 `DOCUMENT_SERVICE_UNAVAILABLE` (print later from the details).

Next: see issues labelled `status:ready`.

CORE-034 exposes `GET /api/v1/me` in the compact runtime. Set
`SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_ISSUER_URI` to the development issuer and
`ARKAA_SESSION_PREVIEW_USER` to the synthetic account's subject from that realm.
The resource audience defaults to `arkaa-platform`. The session can be loaded before
facility selection. Access defaults to denied. IAM and licensing will replace the
synthetic lookup. The on-prem demo profile is tracked separately under DEP-014.

CORE-014 stores versioned document templates and generated document metadata in
`document_service`. The public verification route returns status, document type,
document number, hospital and issue time for an exact opaque code. Clinical fields
and the stored file stay behind authenticated access. The gateway limits requests
to the public route.

CORE-017 creates facility-scoped human tasks once per identifier and lists open
user or role assignments with a stable due-time cursor. A task decision is
recorded once by an eligible assignee; requesters cannot decide their own
approvals. The auth service reads active role grants for the signed facility.
Timer and correlated event waits are persisted and can resume once. A resumed
wait can be read by tenant, facility, run and step after a restart. Process
definitions validate condition branches, parallel successors and compensation
order. The signed inbox endpoint serves direct assignments and only serves
role assignments when a trusted directory confirms them. Set `arkaa.workflow.identity-address` to the trusted identity service to enable
facility role lookup. The lookup uses the signed session and facility selection;
missing configuration or unavailable evidence denies role access. Process
progress now waits at joins for active upstream branches and tracks completion
order for compensation. Completion checkpoints can be replayed against the same
process definition. Checkpoints have scoped storage and optimistic version checks. The dispatcher advances ready steps independently. External notification delivery and
worker scheduling remain pending. A worker pass restores the pinned definition
version and saves its progress only if the checkpoint version still matches.
Parallel splits and terminal steps advance without calling an external handler.
The discount sample binds approvals to a run and requester. Supply a stable task ID
and an idempotent notification callback keyed by run and step. Task decisions
refresh facility roles before each write. Grant the runtime role select, insert
and update on human_task, process_wait and process_checkpoint.

CORE-007 serves production sessions from auth. Route GET /api/v1/me to auth
and keep compact's synthetic lookup for preview. Its fixed demo menu permissions
remain until the shell supports selection. Use the configured issuer
and audience, tenant realms, audit actor and module manifests under
`arkaa.auth.identity`. Apply auth_service migrations before startup. Set
`arkaa.auth.facility-key` to a dedicated base64-encoded random secret of at
least 32 bytes shared by auth replicas. Active local accounts are reconciled
every five minutes by default. Each request checks upstream status live.
Re-enabling an upstream identity does not restore local access. The local
account must be re-enabled separately.

Bootstrap returns active assigned facilities and no menu permissions. Facility
names come from auth_service.facility_label, kept from organisation facility
events (CORE-043); a facility without a label shows its ID, and a facility
whose label is inactive is neither listed nor selectable. A facility event
published before CORE-043 (no code, name or active) is recorded in the inbox
and changes no label; it is not sent to the dead-letter topic (CORE-044). The bearer may supply name, tenant_name and
licensed_modules. Clear menus on selection or token change. POST a facilityId
to /api/auth/v1/me/facility and use the returned facilityToken as
X-Facility-Token with X-Tenant-Id, X-Facility-Id and the same bearer on
GET /api/auth/v1/me/permissions. Build menus from that result and licences.
Repeat selection after bearer refresh or five minutes, whichever comes first.
The web shell must adopt this sequence separately.

CORE-008 resolves module access and flags from the verified tenant on
`GET /api/v1/entitlements/{moduleCode}`. Operator licence changes validate the
tenant's proposed dependency set before saving. Configure the gateway's
`arkaa.gateway.entitlement` service address and route-prefix mappings to enforce
licences on module requests. A suspended licence is read-only for 30 days by
default, and an expired licence is read-only.

CORE-021 work in progress reads the compact customer manifest and selects
identity, organisation, configuration and workflow services. Each service
starts in an isolated context with a separate database account and a local
listener. With IAM selected, the session and facility endpoints use the
identity service and its credentials and directory configuration. The existing
demo session remains available without a manifest. The approved
Phase 0 smoke scope excludes patient registration.

CORE-040 adds the patient service to the compact runtime: `PAT` in the manifest
starts it with its own database account (`arkaa.compact.services.patient.*`),
events schema `patient_service` and topic `patient.events`, and routes
`/api/v1/patients` and its sub-paths to it. Without `PAT` those paths answer 404.
Identifier keys (`arkaa.patient.*`) reach only the patient service. The compact
smoke test registers a patient through the runtime with a front-office token,
reads it back, and is refused without `PAT.PATIENT.CREATE`.

CORE-031 exposes effective settings and source levels by module or key. The
override API derives its scope from the signed session and appends audited
revisions for writes, clears and rollbacks. It rejects approval-required
changes, masks sensitive values in responses and checks the revision before
each write.

CORE-035 defines the tenant identity settings contract and sign-in policy. The
default keeps local login enabled and single sign-on off. Turning off local login
requires single sign-on on and an enabled provider that passed its latest test.
A failed re-test is audited and preserves the provider's enabled state for
existing sign-in, but no longer counts towards switching local login off. Settings changes are tenant-scoped and
audited with before and after values in the same transaction as the change, in the
append-only, tenant-isolated `auth_service.audit_log` (the runtime may only insert and read); provider changes (created, tested, test failed,
enabled, disabled, deleted) are audited the same way, without secrets; the password policy may only be stricter
than the platform defaults (minimum length 12, upper and lower case and a digit,
lockout after 5 failures). Providers start disabled and untested; only a
successful discovery test allows enabling, client secrets go only to the secret
vault, and disabling or deleting the last working provider is refused while local
login is off. Settings, providers and encrypted client secrets have tenant-isolated tables
(row-level security, audit columns); secrets sit in their own table that no read
path selects. Client secrets are encrypted with AES-GCM bound to tenant and provider; the
vault has no read operation for the API. The service serves `/api/v1/identity/settings`
(GET, PUT) and `/api/v1/identity/providers` (list, create, update, test, enable, disable,
delete); every route takes tenant and actor only from the signed session and needs tenant-wide
ADMIN.IDENTITY.READ or ADMIN.IDENTITY.MANAGE. Updating a provider's type, issuer, client or
secret clears its test result and disables it until it is tested again. The provider test
fetches the discovery document or metadata only from HTTPS hosts whose every resolved address
is public. It connects to a validated address with the original hostname for TLS, with no
redirects, a 10 second limit for the whole exchange and a 256 KiB limit. Set
`arkaa.auth.identity.provider-secret-key`
(base64, 256-bit) and `arkaa.auth.identity.provider-secret-key-reference`; without a key,
adding a provider or a new secret is refused before anything is stored. The secret is written
after the provider row in a separate transaction; if that fails, the new provider row is removed
again (audited as PROVIDER_DELETED), so no provider is left without its secret. User endpoints and live sign-in integration remain
pending.

CORE-028 work in progress runs published workflow versions through tenant-scoped
connector ports. Run and step records use encrypted checkpoints and stable
operation keys to support restart and retry. Execution checks that the original
actor has execution access before queuing a published run and rechecks access
before claiming and running each step. The export adapter forwards the run scope
and retry key to one file-service port. The client sends the tenant and facility
headers from that same run scope alongside the signed worker credential.
Every named write requests a fresh worker credential for its operation, including
retries. A missing credential prevents delivery. Credential issuance and the receiving file
operation still need production wiring. The receiving use case checks that the
verified grant matches the run and step and passes the original actor and stable
key to its audited storage port.
Pipeline runs are started and read over HTTP (contract
services/workflow/contracts/pipeline-runs.yaml) only with HUB.PIPELINE.RUN at
tenant scope, and only for the caller's own runs in the current facility; other
runs answer 404 and responses carry no payload rows. The run endpoints are
served only when arkaa.workflow.run-checkpoint-key (base64, 256-bit) is set.

CORE-041: GET /api/workflow/v1/pipelines (contract services/workflow/contracts/pipelines.yaml) lists
the tenant's pipelines for the workflow library in code order, with an opaque cursor and 1-100 rows
a page: code, latest and published version, last change. It needs HUB.EDITOR.EDIT at tenant scope,
like the editor, and returns no definition, sample rows or payload.

CORE-020 encounter service (`encounter_service`, services/encounter): POST and GET /api/v1/encounters,
POST /api/v1/encounters/{id}/finish, and the same for /api/v1/care-episodes, with facility-scoped
ENC.ENCOUNTER.VIEW and ENC.ENCOUNTER.MANAGE (no role has them by default). Only patients in the
read-only patient_reference table can have encounters; patient events from CORE-019 must fill it.
One open IP encounter per patient; finished encounters and closed episodes never change. Starting and
finishing publish enc.encounter.started.v1 and enc.encounter.finished.v1 with identifiers only.
Reads, starts, finishes, opening and closing are recorded in the access and change audit
(enc.audit.recorded.v1 through the outbox, identifiers and status only).

CORE-020 order service (`order_service`, services/order): POST and GET /api/v1/orderable-items
(tenant ORD.ITEM.MANAGE to add), POST and GET /api/v1/service-orders and POST
/api/v1/service-orders/{id}/cancel (facility ORD.ORDER.PLACE and ORD.ORDER.VIEW). Orders need an open
encounter in the read-only encounter_reference table (filled from encounter events) and active items;
only a placed order can be cancelled, with a reason. ord.order.placed.v1 and ord.order.cancelled.v1
carry identifiers only, never the clinical note.
CORE-036 reference consumers: in distributed runtimes that set `arkaa.reference-consumer.datasource.url`,
`username` and `password`, the encounter service keeps patient_reference from `patient.events`
(pat.patient.registered, deactivated, deceased and merged .v1) and the order service keeps
encounter_reference from `encounter.events` (started, finished). Grant the consumer's login role
membership of `encounter_service_reference` or `order_service_reference` (created by
config/provision-service-schemas.sql): it may write only the reference table and the inbox
(processed_event); the `_app` roles stay read-only on the reference tables. Each event is applied once
per event id; statuses only move forward (patient ACTIVE, INACTIVE, DECEASED, MERGED; encounter OPEN,
FINISHED), so repeated and out-of-order events converge. Malformed events go straight to the
`<topic>-dlt` topic; other failures retry for up to 10 minutes first. The patient service does not
publish the patient events yet; until it does, patient_reference stays empty outside tests.

CORE-047 adds tenant and facility scoped history, search and export registration.
Import AuditApi alongside AuditStoreConfiguration with the tenant directory
(DirectoryNames implemented by UserDirectory). Search uses inclusive UTC dates.
Only approved status and boolean export filters are retained.

CORE-048 adds the AUD compact runtime and transactional audit delivery from six
producer schemas. See services/audit/README.md for grants and directory settings.
Organisation currently implements tenant and facility only. Department, ward and
bed CRUD remain dependencies for end-to-end verification.
