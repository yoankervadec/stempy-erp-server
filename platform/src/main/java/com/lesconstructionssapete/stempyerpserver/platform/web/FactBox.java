package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * A panel beside a record (docs/ARCHITECTURE.md §23.15 D16): a report's
 * figures, or the first rows of a related list, opened with values from the
 * record ({@code Link.row}) or constants. Declared with
 * EntityEndpoints.factbox(entity, factbox) by the module that owns the data,
 * on its own resources or another module's (sales puts its statistics on the
 * customer), and described in GET /meta under the resource's layout.
 *
 * <pre>
 * FactBox.report("salesStatistics", Link.toReport("salesCustomerStatistics").param("customerId", Link.row("id")))
 * FactBox.list("salesInvoices", Link.toList("salesInvoice").where("customerId", Operator.EQUALS, Link.row("id")))
 *     .columns("invoiceNo", "invoiceDate", "status", "total").limit(5)
 * </pre>
 *
 * A report FactBox shows a figures-only report; a list one its columns, in
 * the list's own order. Label "{resource}.factbox.{name}"; ModuleHost refuses
 * to start without it, or on a link that leads nowhere.
 */
public final class FactBox {

  /** Rows a list FactBox shows by default, and at most. */
  public static final int DEFAULT_ROWS = 5;
  public static final int MAX_ROWS = 20;

  private final String name;
  private final Link link;
  private final List<String> columns = new ArrayList<>();
  private int limit;

  private FactBox(String name, Link link, Link.Kind kind) {
    if (name == null || !name.matches("[a-z][A-Za-z0-9]*")) {
      throw new IllegalArgumentException("Invalid FactBox name: " + name);
    }
    Objects.requireNonNull(link, "link");
    if (link.kind() != kind) {
      throw new IllegalArgumentException("FactBox " + name + ": a " + kind.name().toLowerCase(java.util.Locale.ROOT)
          + " link expected");
    }
    if (link.unless() != null) {
      throw new IllegalArgumentException("FactBox " + name + ": unless() is for a row of a list");
    }
    for (Link.Value v : link.values()) {
      if (!(v instanceof Link.Row) && !(v instanceof Link.Constant)) {
        throw new IllegalArgumentException("FactBox " + name
            + ": values come from the record (Link.row) or are constants");
      }
    }
    this.name = name;
    this.link = link;
    this.limit = kind == Link.Kind.LIST ? DEFAULT_ROWS : 0;
  }

  /** A report's figures (a figures-only report), its parameters from the record. */
  public static FactBox report(String name, Link link) {
    return new FactBox(name, link, Link.Kind.REPORT);
  }

  /** The first rows of a filtered list; give its columns. */
  public static FactBox list(String name, Link link) {
    return new FactBox(name, link, Link.Kind.LIST);
  }

  /** A list's columns, field names of the list's resource, in order. */
  public FactBox columns(String... fieldNames) {
    requireList("columns");
    for (String f : fieldNames) {
      if (f == null || !f.matches("[a-z][A-Za-z0-9]*") || columns.contains(f)) {
        throw new IllegalArgumentException("FactBox " + name + ": invalid or repeated column " + f);
      }
      columns.add(f);
    }
    return this;
  }

  /** How many rows a list shows (1 to MAX_ROWS; DEFAULT_ROWS if not given). */
  public FactBox limit(int rows) {
    requireList("limit");
    if (rows < 1 || rows > MAX_ROWS) {
      throw new IllegalArgumentException("FactBox " + name + ": 1 to " + MAX_ROWS + " rows");
    }
    this.limit = rows;
    return this;
  }

  private void requireList(String what) {
    if (link.kind() != Link.Kind.LIST) {
      throw new IllegalStateException("FactBox " + name + ": " + what + " are for a list");
    }
  }

  /** Fails on a list without columns. */
  void check() {
    if (link.kind() == Link.Kind.LIST && columns.isEmpty()) {
      throw new IllegalStateException("FactBox " + name + ": a list FactBox needs its columns");
    }
  }

  public String name() {
    return name;
  }

  public Link link() {
    return link;
  }

  /** A list's columns; empty for a report. */
  public List<String> columns() {
    return List.copyOf(columns);
  }

  /** A list's rows; 0 for a report. */
  public int limit() {
    return limit;
  }
}
