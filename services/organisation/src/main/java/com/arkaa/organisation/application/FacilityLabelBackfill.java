package com.arkaa.organisation.application;

import com.arkaa.kernel.domain.TenantContext;
import com.arkaa.platform.events.EventMaintenance;
import com.arkaa.platform.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Runs the one-time facility label republish for every tenant at start-up (CORE-044). A tenant that
 * fails is retried at the next start; a tenant already done publishes nothing.
 */
@Component
public class FacilityLabelBackfill {
  private static final Logger LOG = LoggerFactory.getLogger(FacilityLabelBackfill.class);
  private final EventMaintenance.TenantSource tenants;
  private final OrganisationAdministration administration;

  FacilityLabelBackfill(
      EventMaintenance.TenantSource tenants, OrganisationAdministration administration) {
    this.tenants = tenants;
    this.administration = administration;
  }

  @EventListener(ApplicationReadyEvent.class)
  public void run() {
    Iterable<TenantContext> all;
    try {
      all = tenants.tenants();
    } catch (RuntimeException failure) {
      LOG.warn("Facility label republish skipped: tenants could not be listed", failure);
      return;
    }
    for (var tenant : all) {
      try {
        PersistenceContext.run(
            tenant, tenants.systemActor(), administration::republishFacilityLabels);
      } catch (RuntimeException failure) {
        LOG.warn("Facility label republish failed for tenant {}", tenant.tenantId(), failure);
      }
    }
  }
}
