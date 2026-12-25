package com.arkaa.patient.adapter.out.persistence;

import com.arkaa.patient.adapter.out.document.DocumentRenderer;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * PAT-101: the name printed on registration documents, read from the facility labels kept from
 * organisation facility events. Unknown and deactivated facilities have no name, so nothing is
 * rendered for them.
 */
public final class FacilityNames implements DocumentRenderer.Facilities {
  private final JdbcClient jdbc;

  public FacilityNames(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<String> name(UUID tenant, UUID facility) {
    return jdbc.sql(
            """
            SELECT name FROM patient_service.facility_label
            WHERE tenant_id=:tenant AND facility_id=:facility AND active AND deleted_at IS NULL
            """)
        .param("tenant", tenant)
        .param("facility", facility)
        .query(String.class)
        .optional();
  }
}
