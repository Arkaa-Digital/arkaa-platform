# Context - arkaa-platform

Phase 0 starts with a Java 25 and Spring Boot 4 Maven reactor. It contains the
Arkaa BOM, shared kernel, platform starter, service placeholders and a runnable
compact application. Run `./mvnw verify` from the repository root with a Java 25
JDK to exercise formatting, style, architecture and domain coverage gates.

The file module provides `initiate`, `complete` and `download`, versioned
object storage and scanning adapters, and tenant-scoped `file_store`
metadata. Import `FileConfiguration` and supply the access, download audit
and scanner beans. Grant the runtime role schema usage and SELECT, INSERT
and UPDATE on the table. Upload and download links default to five minutes
and 60 seconds respectively. The `fil.file.available.v1` and
`fil.file.quarantined.v1` events, pending cleanup after 24 hours, and deriving
`retain_until` are follow-up work.

Pull requests build and test the reactor, publish the test results and scan the
Maven SBOM with Trivy. The scheduled OWASP check runs when the repository has an
`NVD_API_KEY` secret.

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

Next: CORE-004 adds transactional event publishing.
