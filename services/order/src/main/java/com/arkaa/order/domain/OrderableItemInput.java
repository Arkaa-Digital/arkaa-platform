package com.arkaa.order.domain;

/** A tenant catalogue entry that can be ordered. */
public record OrderableItemInput(String code, String name, Category category) {
  public enum Category {
    LAB,
    RADIOLOGY,
    PROCEDURE,
    NURSING,
    DIET,
    CONSULT,
    OTHER
  }

  public OrderableItemInput {
    if (code == null
        || !code.matches("[A-Z0-9][A-Z0-9_-]{0,29}")
        || name == null
        || name.isBlank()
        || name.length() > 150
        || category == null) {
      throw new IllegalArgumentException("Code, name and category are required");
    }
  }
}
