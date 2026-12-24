package com.arkaa.order.application;

import com.arkaa.order.domain.OrderInput;
import com.arkaa.order.domain.OrderableItemInput;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface OrderRepository {
  record OrderableItem(UUID id, OrderableItemInput details, boolean active, long version) {}

  record EncounterRef(UUID id, UUID facilityId, UUID patientId, boolean open) {}

  record ServiceOrder(
      UUID id,
      UUID facilityId,
      UUID patientId,
      OrderInput details,
      String status,
      Instant placedAt,
      String cancelReason,
      long version) {}

  Optional<OrderableItem> findItem(UUID tenant, UUID id);

  /** Empty when the code is already used in the tenant. */
  Optional<OrderableItem> insertItem(UUID tenant, UUID actor, UUID id, OrderableItemInput input);

  /** Number of the given items that exist and are active. */
  int activeItems(UUID tenant, List<UUID> ids);

  Optional<EncounterRef> encounter(UUID tenant, UUID id);

  Optional<ServiceOrder> find(UUID tenant, UUID id);

  Optional<ServiceOrder> findByRequest(UUID tenant, UUID request);

  /** Empty when the request key was already used. */
  Optional<ServiceOrder> insert(
      UUID tenant,
      UUID facility,
      UUID actor,
      UUID id,
      UUID request,
      UUID patient,
      OrderInput input,
      Instant at);

  Optional<ServiceOrder> cancel(
      UUID tenant, UUID actor, UUID id, long version, String reason, Instant at);
}
