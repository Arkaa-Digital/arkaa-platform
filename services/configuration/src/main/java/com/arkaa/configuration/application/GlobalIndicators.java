package com.arkaa.configuration.application;

import com.arkaa.configuration.application.GlobalIndicatorCatalog.Indicator;
import com.arkaa.configuration.application.GlobalIndicatorLookup.Option;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class GlobalIndicators {
  private final GlobalIndicatorCatalog catalog;

  GlobalIndicators(GlobalIndicatorCatalog catalog) {
    this.catalog = catalog;
  }

  public List<Indicator> list(String module) {
    return catalog.indicators(module);
  }

  public List<Option> values(String indicator) {
    if (!catalog.indicatorExists(indicator)) throw new Missing();
    return catalog.lookup(indicator);
  }

  @Transactional
  public void override(String indicator, String value, String label, boolean labelOnly) {
    if (!labelOnly) throw new Immutable();
    if (label == null || label.isBlank() || label.length() > 200) throw new InvalidLabel();
    if (!catalog.overrideLabel(indicator, value, label)) throw new Missing();
  }

  @Transactional
  public void clear(String indicator, String value) {
    if (values(indicator).stream().noneMatch(option -> option.code().equals(value))) {
      throw new Missing();
    }
    catalog.clearLabel(indicator, value);
  }

  public static final class Missing extends RuntimeException {}

  public static final class Immutable extends RuntimeException {}

  public static final class InvalidLabel extends RuntimeException {}
}
