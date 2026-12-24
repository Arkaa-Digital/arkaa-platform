package com.arkaa.order.domain;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/** An order placed against an open encounter: one to fifty distinct orderable items. */
public record OrderInput(
    UUID encounterId, Priority priority, List<UUID> orderableItemIds, String clinicalNote) {
  public static final int MAX_ITEMS = 50;

  public enum Priority {
    ROUTINE,
    URGENT,
    STAT
  }

  public OrderInput {
    if (encounterId == null
        || priority == null
        || orderableItemIds == null
        || orderableItemIds.isEmpty()
        || orderableItemIds.size() > MAX_ITEMS
        || orderableItemIds.stream().anyMatch(Objects::isNull)
        || new HashSet<>(orderableItemIds).size() != orderableItemIds.size()
        || (clinicalNote != null && clinicalNote.length() > 1000)) {
      throw new IllegalArgumentException(
          "Encounter, priority and one to fifty distinct items are required");
    }
    orderableItemIds = List.copyOf(orderableItemIds);
  }
}
