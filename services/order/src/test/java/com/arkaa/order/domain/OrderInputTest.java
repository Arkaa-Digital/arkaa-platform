package com.arkaa.order.domain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.arkaa.order.domain.OrderInput.Priority;
import com.arkaa.order.domain.OrderableItemInput.Category;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class OrderInputTest {
  private static final UUID ENCOUNTER = UUID.randomUUID();

  @Test
  void orders_needOneToFiftyDistinctItems() {
    var item = UUID.randomUUID();
    var input = new OrderInput(ENCOUNTER, Priority.STAT, List.of(item), null);
    assertEquals(List.of(item), input.orderableItemIds());
    assertThrows(
        IllegalArgumentException.class,
        () -> new OrderInput(ENCOUNTER, Priority.STAT, List.of(), null));
    assertThrows(
        IllegalArgumentException.class,
        () -> new OrderInput(ENCOUNTER, Priority.STAT, List.of(item, item), null));
    var many = new ArrayList<UUID>();
    for (int i = 0; i <= OrderInput.MAX_ITEMS; i++) many.add(UUID.randomUUID());
    assertThrows(
        IllegalArgumentException.class, () -> new OrderInput(ENCOUNTER, Priority.STAT, many, null));
    assertThrows(
        IllegalArgumentException.class,
        () -> new OrderInput(ENCOUNTER, Priority.STAT, Collections.singletonList(null), null));
    assertThrows(
        IllegalArgumentException.class,
        () -> new OrderInput(null, Priority.STAT, List.of(item), null));
    assertThrows(
        IllegalArgumentException.class, () -> new OrderInput(ENCOUNTER, null, List.of(item), null));
    assertThrows(
        IllegalArgumentException.class,
        () -> new OrderInput(ENCOUNTER, Priority.STAT, List.of(item), "x".repeat(1001)));
    assertThrows(
        IllegalArgumentException.class, () -> new OrderInput(ENCOUNTER, Priority.STAT, null, null));
  }

  @Test
  void items_needACodeNameAndCategory() {
    assertEquals("CBC", new OrderableItemInput("CBC", "Complete blood count", Category.LAB).code());
    assertThrows(
        IllegalArgumentException.class, () -> new OrderableItemInput("cbc", "Blood", Category.LAB));
    assertThrows(
        IllegalArgumentException.class, () -> new OrderableItemInput("CBC", " ", Category.LAB));
    assertThrows(
        IllegalArgumentException.class, () -> new OrderableItemInput("CBC", "Blood", null));
    assertThrows(
        IllegalArgumentException.class, () -> new OrderableItemInput(null, "Blood", Category.LAB));
  }
}
