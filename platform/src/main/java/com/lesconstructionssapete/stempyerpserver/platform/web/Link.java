package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.platform.entity.Operator;

/**
 * Where a click leads (docs/ARCHITECTURE.md §23.15 C10 to C12): a report, a
 * record, a record found by its document type, or a filtered list, with
 * values taken from where the user clicked. Described in GET /meta; the
 * client fills the values in from the row it already holds and opens the
 * target, which checks everything again. No route of its own.
 *
 * <pre>
 * Link.toReport("glAccountLedger").param("accountNo", Link.row("accountNo")).param("from", Link.param("from"))
 * Link.toRecord("glJournalEntry", Link.row("entryId"))
 * Link.toSource(Link.row("sourceType"), Link.row("sourceId"))
 * Link.toList("glJournalEntry").where("sourceId", Operator.EQUALS, Link.row("id"))
 * </pre>
 *
 * Targets are named by key (a report's, a resource's): they often belong to
 * another module. ResourceCatalog.checkLinks() checks them when the catalog
 * is frozen, and ModuleHost refuses to start on a bad one.
 */
public final class Link {

  public enum Kind {
    REPORT, RECORD, SOURCE, LIST
  }

  /**
   * A value: from the clicked row ("row"), the report's parameters ("param"),
   * a constant ("value"), or a date the server fills in ("relative", cues).
   */
  public sealed interface Value {

    /** As /meta writes it: {"row": path}, {"param": name}, {"value": x}. */
    Map<String, Object> json();
  }

  /** A path into the clicked row (a report's row, a record or a list's row). */
  public record Row(String path) implements Value {
    public Row {
      if (path == null || !path.matches("[a-z][A-Za-z0-9]*(\\.[a-z][A-Za-z0-9]*)*")) {
        throw new IllegalArgumentException("Invalid row path: " + path);
      }
    }

    @Override
    public Map<String, Object> json() {
      return Map.of("row", path);
    }
  }

  /** One of the source report's parameters, as the user set it. */
  public record Param(String name) implements Value {
    public Param {
      Objects.requireNonNull(name, "name");
    }

    @Override
    public Map<String, Object> json() {
      return Map.of("param", name);
    }
  }

  /** A constant: a scalar, or a list for "in". */
  public record Constant(Object value) implements Value {
    public Constant {
      Objects.requireNonNull(value, "value");
    }

    @Override
    public Map<String, Object> json() {
      return Map.of("value", value);
    }
  }

  /**
   * A date the server fills in when it answers (docs/ARCHITECTURE.md §23.15
   * D15): the company's today, or the first day of its month. Only a cue's
   * link (Cue) takes one: the server resolves it before the client sees it.
   */
  public record Relative(String name) implements Value {
    public static final String TODAY = "today";
    public static final String START_OF_MONTH = "startOfMonth";

    public Relative {
      if (!TODAY.equals(name) && !START_OF_MONTH.equals(name)) {
        throw new IllegalArgumentException("Unknown relative date " + name);
      }
    }

    /** Its date, from the company's today. */
    public java.time.LocalDate resolve(java.time.LocalDate today) {
      return name.equals(TODAY) ? today : today.withDayOfMonth(1);
    }

    @Override
    public Map<String, Object> json() {
      return Map.of("relative", name);
    }
  }

  /** One condition of a list link; the conditions are and-ed. */
  public record Condition(String field, Operator op, Value value) {
  }

  private final Kind kind;
  private final String target;
  private final Map<String, Value> params = new LinkedHashMap<>();
  private final List<Condition> where = new ArrayList<>();
  private final Value id;
  private final Value type;
  private String unless;

  private Link(Kind kind, String target, Value id, Value type) {
    this.kind = kind;
    this.target = target;
    this.id = id;
    this.type = type;
  }

  public static Value row(String path) {
    return new Row(path);
  }

  public static Value param(String name) {
    return new Param(name);
  }

  public static Value value(Object value) {
    return new Constant(value);
  }

  /** The company's today, filled in by the server (cues only). */
  public static Value today() {
    return new Relative(Relative.TODAY);
  }

  /** The first day of the company's current month, filled in by the server (cues only). */
  public static Value startOfMonth() {
    return new Relative(Relative.START_OF_MONTH);
  }

  /** Opens a report with parameters ({@link #param(String, Value)}); those not given start empty. */
  public static Link toReport(String reportKey) {
    return new Link(Kind.REPORT, Objects.requireNonNull(reportKey, "reportKey"), null, null);
  }

  /** Opens one record of a resource. */
  public static Link toRecord(String resourceKey, Value id) {
    return new Link(Kind.RECORD, Objects.requireNonNull(resourceKey, "resourceKey"),
        Objects.requireNonNull(id, "id"), null);
  }

  /**
   * Opens the document a row came from: the resource that declared
   * {@code type}'s value as one of its document types
   * (EntityEndpoints.source), at {@code id}.
   */
  public static Link toSource(Value type, Value id) {
    return new Link(Kind.SOURCE, null, Objects.requireNonNull(id, "id"), Objects.requireNonNull(type, "type"));
  }

  /** Opens a resource's list, filtered ({@link #where}). */
  public static Link toList(String resourceKey) {
    return new Link(Kind.LIST, Objects.requireNonNull(resourceKey, "resourceKey"), null, null);
  }

  public Link param(String name, Value value) {
    if (kind != Kind.REPORT) {
      throw new IllegalStateException("param() is for a report link");
    }
    if (params.put(Objects.requireNonNull(name, "name"), Objects.requireNonNull(value, "value")) != null) {
      throw new IllegalArgumentException("Report link parameter " + name + " given twice");
    }
    return this;
  }

  public Link where(String field, Operator op, Value value) {
    if (kind != Kind.LIST) {
      throw new IllegalStateException("where() is for a list link");
    }
    where.add(new Condition(Objects.requireNonNull(field, "field"), Objects.requireNonNull(op, "op"),
        Objects.requireNonNull(value, "value")));
    return this;
  }

  /** Not on a row where this boolean path is true (a heading, whose amounts are sums). */
  public Link unless(String booleanPath) {
    this.unless = new Row(booleanPath).path();
    return this;
  }

  public Kind kind() {
    return kind;
  }

  /** The report's or resource's key; null for a source link. */
  public String target() {
    return target;
  }

  /** The report parameters, in the order given. */
  public Map<String, Value> params() {
    return Collections.unmodifiableMap(params);
  }

  public List<Condition> where() {
    return List.copyOf(where);
  }

  public Value id() {
    return id;
  }

  /** A source link's document type. */
  public Value type() {
    return type;
  }

  public String unless() {
    return unless;
  }

  /** Whether it holds a relative date, which only a cue's link may. */
  boolean hasRelative() {
    return values().stream().anyMatch(Relative.class::isInstance);
  }

  /** Every value it holds: parameters, conditions, id, type. */
  List<Value> values() {
    List<Value> values = new ArrayList<>(params.values());
    where.forEach(c -> values.add(c.value()));
    if (id != null) {
      values.add(id);
    }
    if (type != null) {
      values.add(type);
    }
    return values;
  }

  /** Every parameter value it reads ({"param": name}), to check against its report's. */
  List<String> paramNames() {
    return values().stream().filter(Param.class::isInstance).map(v -> ((Param) v).name()).toList();
  }
}
