package com.arkaa.patient.adapter.out.persistence;

import com.arkaa.patient.application.RegistrationExport.Cursor;
import com.arkaa.patient.application.RegistrationExport.Demographic;
import com.arkaa.patient.application.RegistrationExport.Page;
import com.arkaa.patient.application.RegistrationExport.Reader;
import com.arkaa.patient.application.RegistrationExport.Scope;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

public final class RegistrationExportReader implements Reader {
  private final JdbcClient jdbc;

  public RegistrationExportReader(JdbcClient jdbc) {
    this.jdbc = Objects.requireNonNull(jdbc, "jdbc");
  }

  @Override
  public Page read(Scope scope, Cursor cursor, int limit) {
    var rows =
        jdbc.sql(
                """
                SELECT cursor_id, cursor_created_at, first_name, middle_name, last_name, date_of_birth, gender
                FROM patient_service.fn_registration_export_page(:facility, :before, :id, :limit)
                WHERE CAST(:tenant AS uuid) = NULLIF(pg_catalog.current_setting('app.tenant_id', true), '')::uuid
                ORDER BY cursor_created_at DESC, cursor_id DESC
                """)
            .param("facility", scope.facility())
            .param("tenant", scope.tenant())
            .param("before", cursor == null ? null : cursor.createdAt().atOffset(ZoneOffset.UTC))
            .param("id", cursor == null ? null : cursor.id())
            .param("limit", limit)
            .query((row, index) ->
                new Entry(
                    new Cursor(
                        row.getObject("cursor_created_at", OffsetDateTime.class).toInstant(),
                        row.getObject("cursor_id", UUID.class)),
                    new Demographic(
                        row.getString("first_name"),
                        row.getString("middle_name"),
                        row.getString("last_name"),
                        row.getObject("date_of_birth", LocalDate.class),
                        row.getString("gender"))))
            .list();
    return new Page(
        rows.stream().map(Entry::demographic).toList(),
        !rows.isEmpty() && rows.size() == limit ? rows.getLast().cursor() : null);
  }

  private record Entry(Cursor cursor, Demographic demographic) {}
}
