# Context - arkaa-platform

Phase 0 starts with a Java 25 and Spring Boot 4 Maven reactor. It contains the
Arkaa BOM, shared kernel, platform starter, service placeholders and a runnable
compact application. Run `./mvnw verify` from the repository root with a Java 25
JDK to exercise formatting, style, architecture and domain coverage gates.

Pull requests use the shared Java 25 workflow to verify, test and build the
reactor. Pushes to main and version tags also publish the compact application
image and scan it by digest. Version tags publish a release after the scan
passes. The scheduled dependency check runs when the repository has an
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
