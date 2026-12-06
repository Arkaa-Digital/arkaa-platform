package com.arkaa.configuration.application;

import java.time.LocalDate;
import java.time.YearMonth;
import java.util.Locale;
import java.util.regex.Pattern;

public final class NumberPattern {
  private static final Pattern TOKEN = Pattern.compile("\\{([^{}]+)}");

  private NumberPattern() {}

  public enum Reset {
    NEVER,
    YEARLY,
    FINANCIAL_YEAR,
    MONTHLY,
    DAILY;

    public String period(LocalDate date) {
      return switch (this) {
        case NEVER -> "";
        case YEARLY -> String.format(Locale.ROOT, "%04d", date.getYear());
        case FINANCIAL_YEAR ->
            String.format(
                Locale.ROOT, "%04d-%02d", financialYear(date), (financialYear(date) + 1) % 100);
        case MONTHLY -> YearMonth.from(date).toString();
        case DAILY -> date.toString();
      };
    }
  }

  public static String render(String template, String facility, LocalDate date, long number) {
    var result = new StringBuilder();
    var tokens = TOKEN.matcher(template);
    boolean sequence = false;
    while (tokens.find()) {
      String token = tokens.group(1);
      if (token.matches("SEQ:[1-9][0-9]?")) {
        if (sequence) throw new IllegalArgumentException("Only one sequence token is allowed");
        int width = Integer.parseInt(token.substring(4));
        if (width > 40) throw new IllegalArgumentException("Sequence width exceeds 40");
        tokens.appendReplacement(result, String.format(Locale.ROOT, "%0" + width + "d", number));
        sequence = true;
      } else {
        tokens.appendReplacement(
            result,
            switch (token) {
              case "FAC" -> checkedFacility(facility);
              case "YYYY" -> String.format(Locale.ROOT, "%04d", date.getYear());
              case "YY" -> String.format(Locale.ROOT, "%02d", date.getYear() % 100);
              case "MM" -> String.format(Locale.ROOT, "%02d", date.getMonthValue());
              case "FY" ->
                  String.format(
                      Locale.ROOT,
                      "%02d%02d",
                      financialYear(date) % 100,
                      (financialYear(date) + 1) % 100);
              default -> throw new IllegalArgumentException("Unknown numbering token");
            });
      }
    }
    tokens.appendTail(result);
    String rendered = result.toString();
    if (!sequence || rendered.length() > 40 || rendered.contains("{") || rendered.contains("}")) {
      throw new IllegalArgumentException("Numbering pattern is invalid");
    }
    return rendered;
  }

  private static int financialYear(LocalDate date) {
    return date.getMonthValue() < 4 ? date.getYear() - 1 : date.getYear();
  }

  private static String checkedFacility(String code) {
    if (code == null || !code.matches("[A-Za-z0-9_-]+")) {
      throw new IllegalArgumentException("A valid facility code is required by this pattern");
    }
    return code;
  }
}
