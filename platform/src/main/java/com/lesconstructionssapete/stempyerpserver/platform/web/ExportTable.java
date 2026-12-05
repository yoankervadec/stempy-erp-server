package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Format;

/**
 * What an export writes, whatever the format (TableWriter): an optional title
 * and "label: value" lines above the table (a report's parameters and
 * figures), the columns, the rows, an optional totals row. Values are already
 * what the user reads: a reference's title, an enum's label; else a String,
 * Long, BigDecimal, Boolean, LocalDate or Instant, typed cells in a
 * spreadsheet.
 *
 * @param title    null: the table starts on the first line (a list)
 * @param yes      a true boolean in a CSV ("Oui")
 * @param no       a false one ("Non")
 * @param currency the money's currency code when it is one for the whole
 *                 table (a report's), else null
 */
record ExportTable(String title, List<Entry> preamble, List<Column> columns, List<Line> rows, Line totals,
    String yes, String no, String currency) {

  /** A labelled value above the table. */
  record Entry(String label, Object value, Column kind) {
  }

  /**
   * @param scale decimals shown for a DECIMAL (its declared scale, or its
   *              currency's)
   */
  record Column(String label, FieldType<?> type, Format format, int scale) {
  }

  /**
   * @param level indentation of the first cell (a chart's depth), 0 for none
   * @param bold  a heading or a subtotal
   */
  record Line(List<Object> values, int level, boolean bold) {

    static Line plain(List<Object> values) {
      return new Line(values, 0, false);
    }

    Line inZone(ZoneId zone) {
      List<Object> out = new ArrayList<>(values.size());
      values.forEach(v -> out.add(local(v, zone)));
      return new Line(out, level, bold);
    }
  }

  /**
   * The same table with every moment (Instant) as the date and time it was in
   * {@code zone}, the reader's (§23.15 C13): what a csv or xlsx shows.
   */
  ExportTable inZone(ZoneId zone) {
    List<Entry> entries = new ArrayList<>(preamble.size());
    preamble.forEach(e -> entries.add(new Entry(e.label(), local(e.value(), zone), e.kind())));
    List<Line> lines = new ArrayList<>(rows.size());
    rows.forEach(l -> lines.add(l.inZone(zone)));
    return new ExportTable(title, entries, columns, lines, totals == null ? null : totals.inZone(zone), yes, no,
        currency);
  }

  private static Object local(Object value, ZoneId zone) {
    return value instanceof Instant i ? LocalDateTime.ofInstant(i, zone) : value;
  }
}
