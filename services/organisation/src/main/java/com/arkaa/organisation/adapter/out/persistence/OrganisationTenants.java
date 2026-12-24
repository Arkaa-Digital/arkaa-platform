package com.arkaa.organisation.adapter.out.persistence;

import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.events.EventMaintenance;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcOperations;

/**
 * Tenants whose outbox the organisation service relays and maintains. Reads tenant ids only,
 * through organisation_service.list_tenant_ids(); tenant details stay under tenant isolation.
 */
public final class OrganisationTenants implements EventMaintenance.TenantSource {
  /** Fixed actor recorded on relay and maintenance changes made by the organisation service. */
  public static final UUID SYSTEM_ACTOR =
      UUID.nameUUIDFromBytes("arkaa:organisation_service:system".getBytes(StandardCharsets.UTF_8));

  private final JdbcOperations jdbc;

  public OrganisationTenants(JdbcOperations jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public List<TenantContext> tenants() {
    return jdbc.query(
        "SELECT tenant_id FROM organisation_service.list_tenant_ids()",
        (row, index) -> new TenantContext(row.getObject(1, UUID.class)));
  }

  @Override
  public UUID systemActor() {
    return SYSTEM_ACTOR;
  }
}
