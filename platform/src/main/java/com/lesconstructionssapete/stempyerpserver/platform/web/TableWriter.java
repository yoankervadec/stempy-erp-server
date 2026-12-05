package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

import org.dhatim.fastexcel.StyleSetter;
import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;

import com.lesconstructionssapete.stempyerpserver.platform.entity.Format;
import com.lesconstructionssapete.stempyerpserver.platform.web.ExportTable.Column;
import com.lesconstructionssapete.stempyerpserver.platform.web.ExportTable.Line;

/**
 * Writes an ExportTable as a file.
 *
 * <ul>
 * <li>{@code csv}: the table only (no title or preamble, so any tool reads
 * it as rows), then the totals row. RFC 4180 (comma, CRLF, quotes doubled),
 * UTF-8 with a BOM so Excel reads accents; numbers with a dot at their scale,
 * dates ISO, timestamps "yyyy-MM-dd HH:mm:ss" in UTC. A text starting with
 * = + - @ gets a leading apostrophe, so a spreadsheet never runs it as a
 * formula.</li>
 * <li>{@code xlsx}: one sheet: the title and preamble, then the table with a
 * bold frozen header and filters, rows indented by level and in bold when
 * marked, the totals row in bold. Numbers, dates and booleans are typed cells
 * (no locale guessing), decimals at their scale.</li>
 * </ul>
 */
final class TableWriter {

  private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

  private TableWriter() {
  }

  /** @param zone the reader's: moments are written as the date and time they were there (§23.15 C13) */
  static byte[] write(ExportFormat format, ExportTable table, String sheetName, ZoneId zone) {
    ExportTable local = table.inZone(zone);
    return format == ExportFormat.CSV ? csv(local) : xlsx(local, sheetName);
  }

  // ---- CSV ----

  static byte[] csv(ExportTable t) {
    StringBuilder out = new StringBuilder(64 * (t.rows().size() + 2));
    out.append('﻿');
    List<String> cells = new ArrayList<>(t.columns().size());
    for (Column c : t.columns()) {
      cells.add(c.label());
    }
    csvLine(out, cells);
    List<Line> lines = new ArrayList<>(t.rows());
    if (t.totals() != null) {
      lines.add(t.totals());
    }
    for (Line line : lines) {
      cells.clear();
      for (int i = 0; i < t.columns().size(); i++) {
        cells.add(csvText(t, t.columns().get(i), line.values().get(i)));
      }
      csvLine(out, cells);
    }
    return out.toString().getBytes(StandardCharsets.UTF_8);
  }

  private static String csvText(ExportTable t, Column c, Object v) {
    if (v == null) {
      return "";
    }
    return switch (v) {
      case BigDecimal d -> scaled(d, c.scale()).toPlainString();
      case LocalDateTime time -> TIMESTAMP.format(time);
      case Instant i -> TIMESTAMP.format(LocalDateTime.ofInstant(i, ZoneOffset.UTC));
      case Boolean b -> b ? t.yes() : t.no();
      case String s -> defused(s);
      default -> v.toString();
    };
  }

  /** At least {@code scale} decimals, never fewer than the value has. */
  private static BigDecimal scaled(BigDecimal d, int scale) {
    return d.setScale(Math.max(scale, d.stripTrailingZeros().scale()), RoundingMode.UNNECESSARY);
  }

  /** A text a spreadsheet would read as a formula gets a leading apostrophe (CSV injection). */
  static String defused(String s) {
    return !s.isEmpty() && "=+-@\t\r".indexOf(s.charAt(0)) >= 0 ? "'" + s : s;
  }

  private static void csvLine(StringBuilder out, List<String> cells) {
    for (int i = 0; i < cells.size(); i++) {
      if (i > 0) {
        out.append(',');
      }
      String c = cells.get(i);
      if (c.indexOf(',') >= 0 || c.indexOf('"') >= 0 || c.indexOf('\n') >= 0 || c.indexOf('\r') >= 0) {
        out.append('"').append(c.replace("\"", "\"\"")).append('"');
      } else {
        out.append(c);
      }
    }
    out.append("\r\n");
  }

  // ---- xlsx ----

  static byte[] xlsx(ExportTable t, String sheetName) {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    int n = t.columns().size();
    try (Workbook wb = new Workbook(bytes, "Stempy ERP", "1.0")) {
      Worksheet ws = wb.newWorksheet(sheetName(sheetName));
      int[] widths = new int[n];
      int r = 0;
      if (t.title() != null) {
        ws.value(r, 0, t.title());
        ws.style(r, 0).bold().fontSize(14).set();
        r += 1;
        for (ExportTable.Entry e : t.preamble()) {
          ws.value(r, 0, e.label());
          ws.style(r, 0).bold().set();
          cell(ws, r, 1, e.kind(), e.value(), 0, false);
          r += 1;
        }
        r += 1; // a blank line before the table
      }
      int header = r;
      for (int c = 0; c < n; c++) {
        Column col = t.columns().get(c);
        ws.value(header, c, col.label());
        ws.style(header, c).bold().set();
        widths[c] = col.label().length();
      }
      r = header + 1;
      for (Line line : t.rows()) {
        writeLine(ws, r++, t, line, widths);
      }
      int lastRow = r - 1;
      if (t.totals() != null) {
        writeLine(ws, r, t, new Line(t.totals().values(), 0, true), widths);
      }
      for (int c = 0; c < n; c++) {
        ws.width(c, Math.min(60, widths[c] + 2));
      }
      if (n > 0) {
        ws.freezePane(0, header + 1);
        ws.setAutoFilter(header, 0, Math.max(header, lastRow), n - 1);
      }
      wb.finish();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return bytes.toByteArray();
  }

  private static void writeLine(Worksheet ws, int r, ExportTable t, Line line, int[] widths) {
    for (int c = 0; c < t.columns().size(); c++) {
      int shown = cell(ws, r, c, t.columns().get(c), line.values().get(c), c == 0 ? line.level() : 0, line.bold());
      widths[c] = Math.max(widths[c], shown + (c == 0 ? 2 * line.level() : 0));
    }
  }

  /**
   * Writes one cell with its format, indentation and weight in one style;
   * answers about how many characters it shows, for the column's width.
   */
  private static int cell(Worksheet ws, int r, int c, Column col, Object v, int indent, boolean bold) {
    String format = null;
    int shown;
    switch (v) {
      case null -> shown = 0;
      case BigDecimal d -> {
        ws.value(r, c, d);
        int scale = col == null ? 2 : col.scale();
        String grouping = col != null && col.format() == Format.MONEY ? "#,##0" : "0";
        format = scale <= 0 ? grouping : grouping + "." + "0".repeat(scale);
        shown = d.toPlainString().length() + 2;
      }
      case Long l -> {
        ws.value(r, c, l);
        shown = l.toString().length();
      }
      case Integer i -> {
        ws.value(r, c, i);
        shown = i.toString().length();
      }
      case Boolean b -> {
        ws.value(r, c, b);
        shown = 5;
      }
      case LocalDate d -> {
        ws.value(r, c, d);
        format = "yyyy-mm-dd";
        shown = 10;
      }
      case LocalDateTime time -> {
        ws.value(r, c, time);
        format = "yyyy-mm-dd hh:mm:ss";
        shown = 19;
      }
      case Instant i -> {
        ws.value(r, c, LocalDateTime.ofInstant(i, ZoneOffset.UTC));
        format = "yyyy-mm-dd hh:mm:ss";
        shown = 19;
      }
      default -> {
        String s = v.toString();
        ws.value(r, c, s);
        shown = s.length();
      }
    }
    if (format != null || indent > 0 || bold) {
      StyleSetter style = ws.style(r, c);
      if (format != null) {
        style = style.format(format);
      }
      if (indent > 0) {
        style = style.indent(indent);
      }
      if (bold) {
        style = style.bold();
      }
      style.set();
    }
    return shown;
  }

  /** At most 31 characters, none of []:*?/\ (Excel's rules). */
  static String sheetName(String title) {
    String s = title == null ? "" : title.replaceAll("[\\[\\]:*?/\\\\]", " ").strip();
    if (s.isEmpty()) {
      s = "Export";
    }
    return s.length() > 31 ? s.substring(0, 31) : s;
  }
}
