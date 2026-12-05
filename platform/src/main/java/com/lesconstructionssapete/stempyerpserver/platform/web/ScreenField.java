package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;

/**
 * One field of a screen's record (docs/ARCHITECTURE.md §23.12), described in
 * GET /meta like a resource's field (§23.6) so the client renders it with the
 * same inputs: a schedule's cron expression, a run's status, a member's roles.
 * The screen's routes still validate everything they get.
 *
 * <pre>
 * ScreenField.oneOf("scheduleType", "scheduleType").required()
 * ScreenField.string("cronExpression").visibleWhen("scheduleType", "CRON")
 * ScreenField.oneOf("scope", "scope").createOnly()
 * ScreenField.timestamp("nextRunAt").readOnly()
 * ScreenField.string("roles").multiple().lookup(() -> Role.DEF, "code")
 * </pre>
 *
 * Its label is the screen's text of the same name ("screen.{key}.text.{name}",
 * else "field.{name}"); a field is a text of its screen without being declared
 * twice. {@code oneOf} and {@code map} take their values from one of the
 * screen's value lists, labels included.
 */
public final class ScreenField {

  private static final String NAME = "[a-z][A-Za-z0-9]*";

  private final String name;
  private final String type;
  private final String valueList;
  private boolean required;
  private boolean multiple;
  private Integer maxLength;
  private BigDecimal min;
  private BigDecimal max;
  private boolean create = true;
  private boolean update = true;
  private ActionParam lookup;
  private String visibleField;
  private List<String> visibleValues;

  private ScreenField(String name, String type, String valueList) {
    if (name == null || !name.matches(NAME)) {
      throw new IllegalArgumentException("Invalid screen field name: " + name);
    }
    this.name = name;
    this.type = type;
    this.valueList = valueList;
  }

  public static ScreenField string(String name) {
    return new ScreenField(name, "string", null);
  }

  public static ScreenField integer(String name) {
    return new ScreenField(name, "integer", null);
  }

  public static ScreenField decimal(String name) {
    return new ScreenField(name, "decimal", null);
  }

  public static ScreenField bool(String name) {
    return new ScreenField(name, "boolean", null);
  }

  public static ScreenField date(String name) {
    return new ScreenField(name, "date", null);
  }

  public static ScreenField timestamp(String name) {
    return new ScreenField(name, "timestamp", null);
  }

  /** A JSON object the screen edits as such: a schedule's parameters. */
  public static ScreenField json(String name) {
    return new ScreenField(name, "json", null);
  }

  /** One code of the screen's value list {@code list}: sent as type "enum" with its labelled values. */
  public static ScreenField oneOf(String name, String list) {
    return new ScreenField(name, "enum", requireName(list, "value list"));
  }

  /**
   * An object whose values are codes of the screen's value list {@code list}
   * (its keys are the screen's business: a member's overrides, permission to
   * GRANT or DENY). Sent as type "map" with the labelled values.
   */
  public static ScreenField map(String name, String list) {
    return new ScreenField(name, "map", requireName(list, "value list"));
  }

  public ScreenField required() {
    this.required = true;
    return this;
  }

  /** A list of such values (a member's roles). */
  public ScreenField multiple() {
    this.multiple = true;
    return this;
  }

  public ScreenField maxLength(int maxLength) {
    this.maxLength = maxLength;
    return this;
  }

  public ScreenField min(String min) {
    this.min = new BigDecimal(min);
    return this;
  }

  public ScreenField max(String max) {
    this.max = new BigDecimal(max);
    return this;
  }

  /** Shown, never sent: computed or kept by the server. */
  public ScreenField readOnly() {
    this.create = false;
    this.update = false;
    return this;
  }

  /** Set when the record is created, fixed afterwards (a schedule's scope). */
  public ScreenField createOnly() {
    this.update = false;
    return this;
  }

  /** Changed on an existing record only (there is no create form for it). */
  public ScreenField updateOnly() {
    this.create = false;
    return this;
  }

  /**
   * A string naming a record of {@code target} by one of its fields, with a
   * picker, as an action parameter's lookup (§23.15 A4): a member's roles by
   * code. Sent only when the caller can read that resource and field.
   */
  public ScreenField lookup(Supplier<? extends EntityDefinition<?>> target, String field) {
    if (!type.equals("string")) {
      throw new IllegalArgumentException(name + ": only a string field can look up a record");
    }
    this.lookup = ActionParam.string(name).lookup(target, field);
    return this;
  }

  /**
   * Shown and sent only while the group's {@code field} (a oneOf field) has
   * one of {@code values}: a schedule's cron expression for CRON schedules.
   * Hidden, the client doesn't send it; the screen's routes say what they do
   * when it is left out.
   */
  public ScreenField visibleWhen(String field, String... values) {
    if (values.length == 0) {
      throw new IllegalArgumentException(name + ": visibleWhen needs at least one value");
    }
    this.visibleField = requireName(field, "visibleWhen field");
    this.visibleValues = List.of(values);
    return this;
  }

  /** Fails on what the screen can't satisfy: a missing value list, a visibleWhen on no oneOf field. */
  void check(String owner, Screen screen, List<ScreenField> group) {
    if (valueList != null && !screen.values().containsKey(valueList)) {
      throw new IllegalStateException(owner + "." + name + ": the screen has no value list " + valueList);
    }
    if (visibleField != null) {
      ScreenField on = group.stream().filter(f -> f.name.equals(visibleField)).findFirst()
          .orElseThrow(() -> new IllegalStateException(owner + "." + name + ": visibleWhen names no field "
              + visibleField + " of its group"));
      if (!on.type.equals("enum") || on.multiple) {
        throw new IllegalStateException(owner + "." + name + ": visibleWhen needs a oneOf field, " + visibleField
            + " isn't one");
      }
      List<String> codes = screen.values().get(on.valueList);
      for (String v : visibleValues) {
        if (!codes.contains(v)) {
          throw new IllegalStateException(owner + "." + name + ": " + v + " is not in the value list "
              + on.valueList);
        }
      }
    }
    if (lookup != null) {
      lookup.checkLookup(owner, List.of(lookup));
    }
  }

  private static String requireName(String value, String what) {
    if (value == null || !value.matches(NAME)) {
      throw new IllegalArgumentException("Invalid " + what + ": " + value);
    }
    return value;
  }

  public String name() {
    return name;
  }

  /** The type on the wire: string, integer, decimal, boolean, date, timestamp, enum, json or map. */
  public String type() {
    return type;
  }

  /** The screen's value list of an enum or map field; null otherwise. */
  public String valueList() {
    return valueList;
  }

  public boolean isRequired() {
    return required;
  }

  public boolean isMultiple() {
    return multiple;
  }

  public Integer maxLength() {
    return maxLength;
  }

  public BigDecimal min() {
    return min;
  }

  public BigDecimal max() {
    return max;
  }

  public boolean isCreatable() {
    return create;
  }

  public boolean isUpdatable() {
    return update;
  }

  /** The lookup, as an action parameter's (MetaRoutes renders both alike); empty without one. */
  Optional<ActionParam> lookup() {
    return Optional.ofNullable(lookup);
  }

  /** The field visibleWhen names; null when always shown. */
  public String visibleField() {
    return visibleField;
  }

  public List<String> visibleValues() {
    return visibleValues == null ? List.of() : visibleValues;
  }
}
