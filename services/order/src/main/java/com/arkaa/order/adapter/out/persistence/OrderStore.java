package com.arkaa.order.adapter.out.persistence;

import com.arkaa.kernel.domain.UuidV7;
import com.arkaa.order.application.OrderRepository;
import com.arkaa.order.domain.OrderInput;
import com.arkaa.order.domain.OrderableItemInput;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

public final class OrderStore implements OrderRepository {
  private static final String ORDER =
      """
      id, facility_id, encounter_id, patient_id, priority, clinical_note, status, placed_at,
      cancel_reason, version
      """;
  private final JdbcClient jdbc;
  private final UuidV7 ids = new UuidV7();

  public OrderStore(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<OrderableItem> findItem(UUID tenant, UUID id) {
    return jdbc.sql(
            """
            SELECT id, code, name, category, is_active, version
            FROM order_service.orderable_item_master
            WHERE tenant_id = ? AND id = ? AND deleted_at IS NULL
            """)
        .params(tenant, id)
        .query(OrderStore::item)
        .optional();
  }

  @Override
  public Optional<OrderableItem> insertItem(
      UUID tenant, UUID actor, UUID id, OrderableItemInput input) {
    return jdbc.sql(
            """
            INSERT INTO order_service.orderable_item_master
                (id, tenant_id, code, name, category, created_by, updated_by)
            VALUES (?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (tenant_id, code) DO NOTHING
            RETURNING id, code, name, category, is_active, version
            """)
        .params(
            id, tenant, input.code(), input.name().strip(), input.category().name(), actor, actor)
        .query(OrderStore::item)
        .optional();
  }

  @Override
  public int activeItems(UUID tenant, List<UUID> ids) {
    int count = 0;
    for (var id : ids) {
      count +=
          jdbc.sql(
                  """
                  SELECT count(*) FROM order_service.orderable_item_master
                  WHERE tenant_id = ? AND id = ? AND is_active AND deleted_at IS NULL
                  """)
              .params(tenant, id)
              .query(Integer.class)
              .single();
    }
    return count;
  }

  @Override
  public Optional<EncounterRef> encounter(UUID tenant, UUID id) {
    return jdbc.sql(
            """
            SELECT id, facility_id, patient_id, status FROM order_service.encounter_reference
            WHERE tenant_id = ? AND id = ? AND deleted_at IS NULL
            """)
        .params(tenant, id)
        .query((r, i) ->
            new EncounterRef(
                r.getObject("id", UUID.class),
                r.getObject("facility_id", UUID.class),
                r.getObject("patient_id", UUID.class),
                "OPEN".equals(r.getString("status"))))
        .optional();
  }

  @Override
  public Optional<ServiceOrder> find(UUID tenant, UUID id) {
    return jdbc.sql(
            "SELECT "
                + ORDER
                + " FROM order_service.service_order"
                + " WHERE tenant_id = ? AND id = ? AND deleted_at IS NULL")
        .params(tenant, id)
        .query((r, i) -> order(r, items(tenant, r.getObject("id", UUID.class))))
        .optional();
  }

  @Override
  public Optional<ServiceOrder> findByRequest(UUID tenant, UUID request) {
    return jdbc.sql(
            "SELECT "
                + ORDER
                + " FROM order_service.service_order WHERE tenant_id = ? AND request_key = ?")
        .params(tenant, request)
        .query((r, i) -> order(r, items(tenant, r.getObject("id", UUID.class))))
        .optional();
  }

  @Override
  public Optional<ServiceOrder> insert(
      UUID tenant,
      UUID facility,
      UUID actor,
      UUID id,
      UUID request,
      UUID patient,
      OrderInput input,
      Instant at) {
    int inserted =
        jdbc.sql(
                """
                INSERT INTO order_service.service_order
                    (id, tenant_id, facility_id, encounter_id, patient_id, priority, clinical_note,
                     placed_at, request_key, created_by, updated_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (tenant_id, request_key) DO NOTHING
                """)
            .params(
                id,
                tenant,
                facility,
                input.encounterId(),
                patient,
                input.priority().name(),
                input.clinicalNote(),
                Timestamp.from(at),
                request,
                actor,
                actor)
            .update();
    if (inserted == 0) return Optional.empty();
    for (var item : input.orderableItemIds()) {
      jdbc.sql(
              """
              INSERT INTO order_service.service_order_item
                  (id, tenant_id, facility_id, service_order_id, orderable_item_id, created_by,
                   updated_by)
              VALUES (?, ?, ?, ?, ?, ?, ?)
              """)
          .params(ids.generate(), tenant, facility, id, item, actor, actor)
          .update();
    }
    return find(tenant, id);
  }

  @Override
  public Optional<ServiceOrder> cancel(
      UUID tenant, UUID actor, UUID id, long version, String reason, Instant at) {
    int changed =
        jdbc.sql(
                """
                UPDATE order_service.service_order
                SET status = 'CANCELLED', cancelled_at = ?, cancel_reason = ?, updated_by = ?
                WHERE tenant_id = ? AND id = ? AND version = ? AND status = 'PLACED'
                  AND deleted_at IS NULL
                """)
            .params(Timestamp.from(at), reason, actor, tenant, id, version)
            .update();
    if (changed == 0) return Optional.empty();
    jdbc.sql(
            """
            UPDATE order_service.service_order_item SET status = 'CANCELLED', updated_by = ?
            WHERE tenant_id = ? AND service_order_id = ? AND status = 'PLACED'
            """)
        .params(actor, tenant, id)
        .update();
    return find(tenant, id);
  }

  private List<UUID> items(UUID tenant, UUID order) {
    return jdbc.sql(
            """
            SELECT orderable_item_id FROM order_service.service_order_item
            WHERE tenant_id = ? AND service_order_id = ? AND deleted_at IS NULL
            ORDER BY orderable_item_id
            """)
        .params(tenant, order)
        .query(UUID.class)
        .list();
  }

  private static OrderableItem item(ResultSet row, int index) throws SQLException {
    return new OrderableItem(
        row.getObject("id", UUID.class),
        new OrderableItemInput(
            row.getString("code"),
            row.getString("name"),
            OrderableItemInput.Category.valueOf(row.getString("category"))),
        row.getBoolean("is_active"),
        row.getLong("version"));
  }

  private static ServiceOrder order(ResultSet row, List<UUID> items) throws SQLException {
    var placed = row.getObject("placed_at", OffsetDateTime.class);
    return new ServiceOrder(
        row.getObject("id", UUID.class),
        row.getObject("facility_id", UUID.class),
        row.getObject("patient_id", UUID.class),
        new OrderInput(
            row.getObject("encounter_id", UUID.class),
            OrderInput.Priority.valueOf(row.getString("priority")),
            items,
            row.getString("clinical_note")),
        row.getString("status"),
        placed.toInstant(),
        row.getString("cancel_reason"),
        row.getLong("version"));
  }
}
