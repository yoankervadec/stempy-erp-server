package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.error.BadRequestException;

import io.javalin.http.Context;

/**
 * A report's parameters as its route received them (docs/ARCHITECTURE.md
 * §29.2), read by the types the report declares: the same for its JSON and
 * its exports. A blank value is absent (null); a value that isn't of its type
 * is 400 INVALID_PARAMETER. Whether a parameter is required is the report's
 * own rule (its service reports REQUIRED like any other field error).
 */
public final class ReportParams {

  private final Report report;
  private final Map<String, Object> values;

  private ReportParams(Report report, Map<String, Object> values) {
    this.report = report;
    this.values = values;
  }

  public static ReportParams from(Context ctx, Report report) {
    Map<String, String> raw = new LinkedHashMap<>();
    for (ActionParam p : report.params()) {
      raw.put(p.name(), ctx.queryParam(p.name()));
    }
    return of(report, raw);
  }

  /** From the raw text of each parameter (absent: no key or null). */
  static ReportParams of(Report report, Map<String, String> raw) {
    Map<String, Object> values = new LinkedHashMap<>();
    for (ActionParam p : report.params()) {
      String text = raw.get(p.name());
      values.put(p.name(), text == null || text.isBlank() ? null : parse(p, text.strip()));
    }
    return new ReportParams(report, values);
  }

  private static Object parse(ActionParam p, String text) {
    FieldType<?> type = p.type();
    String name = p.name();
    if (type == FieldType.STRING) {
      return text;
    }
    if (type == FieldType.DATE) {
      try {
        return LocalDate.parse(text);
      } catch (DateTimeParseException e) {
        throw invalid(name, "must be a date such as 2026-04-30");
      }
    }
    if (type == FieldType.BOOLEAN) {
      if (text.equalsIgnoreCase("true")) {
        return true;
      }
      if (text.equalsIgnoreCase("false")) {
        return false;
      }
      throw invalid(name, "must be true or false");
    }
    if (type == FieldType.LONG) {
      try {
        return Long.parseLong(text);
      } catch (NumberFormatException e) {
        throw invalid(name, "must be a whole number");
      }
    }
    if (type == FieldType.DECIMAL) {
      try {
        return new BigDecimal(text);
      } catch (NumberFormatException e) {
        throw invalid(name, "must be a number such as 12.50");
      }
    }
    Class<?> javaType = type.javaType();
    if (javaType.isEnum()) {
      for (Object constant : javaType.getEnumConstants()) {
        if (((Enum<?>) constant).name().equals(text)) {
          return constant;
        }
      }
      throw invalid(name, "is not one of the allowed values");
    }
    throw new IllegalStateException(name + ": unsupported parameter type " + type.name());
  }

  private static BadRequestException invalid(String name, String message) {
    return new BadRequestException("INVALID_PARAMETER", name + " " + message);
  }

  public String string(String name) {
    return get(name, String.class);
  }

  public LocalDate date(String name) {
    return get(name, LocalDate.class);
  }

  /** False when absent. */
  public boolean bool(String name) {
    return Boolean.TRUE.equals(get(name, Boolean.class));
  }

  /** An integer, or a reference parameter's id. */
  public Long integer(String name) {
    return get(name, Long.class);
  }

  public BigDecimal decimal(String name) {
    return get(name, BigDecimal.class);
  }

  public <V extends Enum<V>> V enumeration(String name, Class<V> type) {
    return get(name, type);
  }

  /** Every declared parameter with its typed value (null: absent), in declaration order. */
  public Map<String, Object> values() {
    return Collections.unmodifiableMap(values);
  }

  /** The declared parameter of that name; for labels. */
  Optional<ActionParam> param(String name) {
    return report.params().stream().filter(p -> p.name().equals(name)).findFirst();
  }

  private <T> T get(String name, Class<T> type) {
    if (!values.containsKey(name)) {
      throw new IllegalArgumentException(report.key() + " declares no parameter " + name);
    }
    Object v = values.get(name);
    if (v != null && !type.isInstance(v)) {
      throw new IllegalArgumentException(report.key() + "." + name + " is not a " + type.getSimpleName());
    }
    return type.cast(v);
  }
}
