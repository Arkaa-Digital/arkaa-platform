package com.arkaa.configuration.application;

import java.util.List;

public interface GlobalIndicatorCatalog extends GlobalIndicatorLookup {
  List<Indicator> indicators(String module);

  boolean indicatorExists(String code);

  boolean overrideLabel(String indicatorCode, String valueCode, String label);

  void clearLabel(String indicatorCode, String valueCode);

  record Indicator(String code, String name, boolean locked) {}
}
