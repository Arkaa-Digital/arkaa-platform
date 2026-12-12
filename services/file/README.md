# File service

The service stores metadata in `file_service.file_store`. File contents go to a
private, encrypted, versioned object bucket. Apply the schema migration with
the migration role. Give the runtime role schema usage and SELECT, INSERT and
UPDATE on the metadata table.

Import `FileConfiguration` alongside the platform tenant transaction
configuration. Bind the authenticated persistence context before calling the
service. Supply a `FileAccessPort` implementation that verifies facility,
module and record permissions, a transactional `DownloadAuditPort`
implementation for patient file access, and a `FileContentInspection.Scanner`
implementation. A streaming scanner adapter is available for deployments with
a private scanning endpoint. Inspection errors leave the file pending for
retry.

1. Call `initiate` with the file metadata. Upload the exact declared number of
   bytes to the signed PUT URL with the returned headers.
2. Call `complete` after upload. The service validates the length, scans the
   contents, checks the detected MIME type and records the inspected version
   and digest.
3. Call `download` when the file is available. Authorization runs before
   signing a GET URL scoped to the inspected version.

Example settings:

```yaml
arkaa:
  file:
    bucket: private-files
    upload-expiry: 5m
    download-expiry: 60s
    policies:
      patient:
        mime-types: [application/pdf, image/jpeg, image/png]
        max-bytes: 2000000
```

Set `region`, `endpoint` and `path-style` according to the deployment.
The endpoint in signed links must be reachable by clients. Supply credentials
through the deployment environment. Configure bucket lifecycle rules to
expire abandoned uploads and preserve objects under retention or legal hold.

Pending records have no digest or immutable object version. A rejected record
can also lack a digest if inspection could not safely read the full body.
Available records require both. The database lifecycle follows the file
specification. Track dictionary alignment for lifecycle names, digest
nullability, and the object-version column.

Follow-up work covers file-available and file-quarantined events, duplicate
hash handling, pending metadata cleanup after 24 hours, deriving
`retain_until` from the retention class, and isolating quarantined object
versions within storage.
