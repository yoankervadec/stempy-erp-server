package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Format;

/**
 * A report described for the generic report page (docs/ARCHITECTURE.md
 * §23.11): its parameter form, the rows' columns, the totals, and the
 * function that makes its answer (data(...), §29.2). EntityEndpoints.report
 * serves GET {path}?param=... (the answer as JSON) and GET {path}/export
 * (?format=csv|xlsx, the same answer as a file); GET /meta lists the report
 * to callers holding its permission, in the module's menu group.
 *
 * <pre>
 * Report.of("glTrialBalance", "/gl/reports/trial-balance").permission("gl.report.read")
 *     .param(ActionParam.date("from").required()).param(ActionParam.date("to").required())
 *     .rows("rows").level("level").emphasis("isHeading")
 *     .column("accountNo", FieldType.STRING)
 *     .column("amounts.closing", FieldType.DECIMAL, Format.MONEY).summedAs("closing")
 *     .totals("totals")
 *     .data((rc, params) -> service.trialBalance(rc, params.date("from"), params.date("to")))
 * </pre>
 *
 * A column is a path into a row ("amounts.closing"); its total, if any, is
 * the path summedAs() names inside the totals object. A figure is a value of
 * the whole answer (a path into the response), shown above the rows. Labels
 * (LabelKeys): "report.{key}", each parameter "report.{key}.param.{name}"
 * (else "field.{name}"), each column "report.{key}.column.{path}", each figure
 * "report.{key}.figure.{path}"; ModuleHost refuses to start when one is
 * missing.
 */
public final class Report {

  /**
   * One column: a path into a row, its type, how to show it, and where its
   * total is in the totals object (null: no total).
   */
  public record Column(String path, FieldType<?> type, Format format, String total) {
  }

  /** A value of the whole answer, shown above the rows (an account's opening balance). */
  public record Figure(String path, FieldType<?> type, Format format) {
  }

  /**
   * Makes the report's answer for the caller and the parameters: any object
   * the JSON mapper writes (a view record). It checks what the report needs
   * (permission, required parameters) and throws ErpExceptions like a route.
   */
  @FunctionalInterface
  public interface Source {
    Object answer(RequestContext rc, ReportParams params);
  }

  private final String key;
  private final String path;
  private String permission;
  private final List<ActionParam> params = new ArrayList<>();
  private final List<Column> columns = new ArrayList<>();
  private final List<Figure> figures = new ArrayList<>();
  private String rows;
  private String level;
  private String emphasis;
  private String totals;
  private String currency;
  private Source source;
  private Link rowDrillDown;
  private final Map<String, Link> columnDrillDowns = new LinkedHashMap<>();
  private final Map<String, Link> figureDrillDowns = new LinkedHashMap<>();
  /** Whether the last thing declared was a figure (drillDown() then applies to it). */
  private boolean lastIsFigure;
  private boolean figuresOnly;
  private boolean hidden;

  private Report(String key, String path) {
    if (key == null || !key.matches("[a-z][A-Za-z0-9]*")) {
      throw new IllegalArgumentException("Invalid report key: " + key);
    }
    if (path == null || !path.matches("(/[a-z][a-z0-9-]*)+")) {
      throw new IllegalArgumentException(key + ": path like /gl/reports/trial-balance expected, got " + path);
    }
    this.key = key;
    this.path = path;
  }

  public static Report of(String key, String path) {
    return new Report(key, path);
  }

  public Report permission(String permission) {
    this.permission = Objects.requireNonNull(permission, "permission");
    return this;
  }

  public Report param(ActionParam param) {
    if (params.stream().anyMatch(p -> p.name().equals(param.name()))) {
      throw new IllegalArgumentException(key + ": parameter " + param.name() + " declared twice");
    }
    params.add(param);
    return this;
  }

  /** The response's array of rows. */
  public Report rows(String rowsPath) {
    this.rows = requirePath(rowsPath);
    return this;
  }

  /** A row's indentation depth (an integer field of the row), for hierarchies such as a chart. */
  public Report level(String levelPath) {
    this.level = requirePath(levelPath);
    return this;
  }

  /** A boolean field of the row that marks rows to show in bold (headings, subtotals). */
  public Report emphasis(String emphasisPath) {
    this.emphasis = requirePath(emphasisPath);
    return this;
  }

  public Report column(String columnPath, FieldType<?> type) {
    return column(columnPath, type, null);
  }

  public Report column(String columnPath, FieldType<?> type, Format format) {
    requirePath(columnPath);
    if (columns.stream().anyMatch(c -> c.path().equals(columnPath))) {
      throw new IllegalArgumentException(key + ": column " + columnPath + " declared twice");
    }
    columns.add(new Column(columnPath, Objects.requireNonNull(type, "type"), format, null));
    lastIsFigure = false;
    return this;
  }

  /** The last column's total is at this path in the totals object. */
  public Report summedAs(String totalPath) {
    if (columns.isEmpty()) {
      throw new IllegalStateException(key + ": summedAs() follows a column");
    }
    Column last = columns.remove(columns.size() - 1);
    columns.add(new Column(last.path(), last.type(), last.format(), requirePath(totalPath)));
    return this;
  }

  /**
   * Where the last column's cell, or the last figure, leads (§23.15 C10,
   * D16): a report, a record, a list. Its {@code Link.param} values are this
   * report's parameters.
   */
  public Report drillDown(Link link) {
    Objects.requireNonNull(link, "link");
    if (lastIsFigure) {
      figureDrillDowns.put(figures.get(figures.size() - 1).path(), link);
    } else if (!columns.isEmpty()) {
      columnDrillDowns.put(columns.get(columns.size() - 1).path(), link);
    } else {
      throw new IllegalStateException(key + ": drillDown() follows a column or a figure; rowDrillDown() for the row");
    }
    return this;
  }

  /** Where a row leads when the user opens it (double-click, Enter), §23.15 C10. */
  public Report rowDrillDown(Link link) {
    this.rowDrillDown = Objects.requireNonNull(link, "link");
    return this;
  }

  /** A value of the whole answer, shown above the rows. */
  public Report figure(String figurePath, FieldType<?> type, Format format) {
    requirePath(figurePath);
    if (figures.stream().anyMatch(f -> f.path().equals(figurePath))) {
      throw new IllegalArgumentException(key + ": figure " + figurePath + " declared twice");
    }
    figures.add(new Figure(figurePath, Objects.requireNonNull(type, "type"), format));
    lastIsFigure = true;
    return this;
  }

  /**
   * Where the currency of the money columns and figures is: a path from the
   * answer's root to an ISO 4217 code ("currency": "CAD"), the same for every
   * row. Sent as each money column's and figure's "currencyField". Without it,
   * clients show the amounts in the company's currency.
   */
  public Report currency(String currencyPath) {
    this.currency = requirePath(currencyPath);
    return this;
  }

  /**
   * A report of figures only, no rows (§23.15 D16): a FactBox's statistics,
   * a KPI's source. It has no export (nothing to tabulate).
   */
  public Report figuresOnly() {
    this.figuresOnly = true;
    return this;
  }

  /**
   * Left out of the menu, still described in GET /meta (labels, formats) and
   * served: a report that only makes sense opened from a record, such as a
   * FactBox's (§23.15 D16).
   */
  public Report hidden() {
    this.hidden = true;
    return this;
  }

  /** What makes the answer; required (EntityEndpoints.report serves it). */
  public Report data(Source source) {
    this.source = Objects.requireNonNull(source, "source");
    return this;
  }

  /** The response's totals object (same column paths). */
  public Report totals(String totalsPath) {
    this.totals = requirePath(totalsPath);
    return this;
  }

  /** Fails on a report missing its permission, rows or columns (figures, for a figures-only one). */
  void check() {
    if (figuresOnly) {
      if (permission == null || figures.isEmpty() || rows != null || !columns.isEmpty() || totals != null
          || rowDrillDown != null || source == null) {
        throw new IllegalStateException("Report " + key
            + " (figures only) needs a permission, at least one figure and data(...), and no rows or columns");
      }
    } else if (permission == null || rows == null || columns.isEmpty() || source == null) {
      throw new IllegalStateException("Report " + key + " needs a permission, rows, at least one column and data(...)");
    }
    params.forEach(p -> p.checkLookup("Report " + key, params));
  }

  /** Null when a row leads nowhere. */
  public Link rowDrillDown() {
    return rowDrillDown;
  }

  /** Each column's drill-down, by column path. */
  public Map<String, Link> columnDrillDowns() {
    return Collections.unmodifiableMap(columnDrillDowns);
  }

  /** Each figure's drill-down, by figure path. */
  public Map<String, Link> figureDrillDowns() {
    return Collections.unmodifiableMap(figureDrillDowns);
  }

  public boolean isFiguresOnly() {
    return figuresOnly;
  }

  public boolean isHidden() {
    return hidden;
  }

  public String key() {
    return key;
  }

  public String path() {
    return path;
  }

  public String permission() {
    return permission;
  }

  public List<ActionParam> params() {
    return List.copyOf(params);
  }

  public List<Column> columns() {
    return List.copyOf(columns);
  }

  public List<Figure> figures() {
    return List.copyOf(figures);
  }

  public String rows() {
    return rows;
  }

  /** Null when the rows are flat. */
  public String level() {
    return level;
  }

  /** Null when no row stands out. */
  public String emphasis() {
    return emphasis;
  }

  /** Null when the report has no totals. */
  public Source source() {
    return source;
  }

  /** The path of the answer's currency code (currency(...)); null when undeclared. */
  public String currency() {
    return currency;
  }

  public String totals() {
    return totals;
  }

  private String requirePath(String p) {
    if (p == null || !p.matches("[a-z][A-Za-z0-9]*(\\.[a-z][A-Za-z0-9]*)*")) {
      throw new IllegalArgumentException(key + ": invalid path " + p);
    }
    return p;
  }
}
