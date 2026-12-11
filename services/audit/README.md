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
