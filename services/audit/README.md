# Audit service

Import `AuditCaptureConfiguration` in event producers and supply an
`AuditEventSink` that writes to the producer's transactional outbox. Register
`AuditWriteListener` on entities implementing `AuditSubject`. Include only
approved fields in snapshots. For updates, provide the earlier snapshot.
Mark sensitive operations with `@ReadAudit` and pass their subject first.
Keep the audited call inside the transaction that records the event.

Apply the audit migrations with the migration role. Give the runtime role
schema usage, SELECT and INSERT on the partitioned audit table, and USAGE on
its chain sequence. Import `AuditStoreConfiguration` in the consumer and
dispatch events to `AuditLog.append` with the corresponding tenant context.
Repeated event IDs within a tenant are ignored. Call `audit_service.create_month`
as the migration role to provision future months or months needed for replay.

Supply an `AuditIntegrityJob.Scope` that enumerates tenant contexts and
routes chain breaks to incident reporting. The default schedule runs at
02:00 UTC and can be changed using `arkaa.audit.integrity-cron`.

Provide facility, patient and request provenance through
`AuditSubject.auditDetails()` when available. Failed reads are captured in a
separate transaction so a rollback of the read does not discard the audit
event. Register `AuditPartitionProvisioner` with a migration-role connection
to keep monthly partitions provisioned a year ahead. Signed checkpoints in
independent storage are a follow-up for detecting removal of a chain tail.

## Compact audit delivery

Enable AUD in the compact manifest and configure the audit database credentials
under `arkaa.compact.services.audit`. Set `arkaa.audit.identity.realms` and
`arkaa.audit.identity.actor` using the directory settings shape and a read-only
directory client. The configured tenants drive both delivery and integrity checks.
Set `arkaa.audit.producers` to a comma-separated list of migrated producer schemas
in the same database. Each requires schema usage and SELECT, DELETE and
UPDATE(version) on audit_pending for the audit role. Row locks need the column
update grant. Producers need no grants on the central log.

The producer migration projects approved fields into a tenant-scoped outbox in
the write transaction. The relay locks up to 100 changes per tenant and schema
and removes them only with the central append. Keep partitions provisioned.
Event source is stored as reserved metadata in after_json to preserve chaining.
Department, ward and bed bindings require their master tables at migration time.
If introduced later, install their triggers in the table creation migrations.
