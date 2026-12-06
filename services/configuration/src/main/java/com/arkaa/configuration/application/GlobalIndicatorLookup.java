package com.arkaa.configuration.application;

import java.util.List;

public interface GlobalIndicatorLookup {
  /** Returns selectable values and tenant display text for an indicator. */
  List<Option> lookup(String indicatorCode);

  record Option(String code, String value, String label, boolean demoOnly) {}
}
