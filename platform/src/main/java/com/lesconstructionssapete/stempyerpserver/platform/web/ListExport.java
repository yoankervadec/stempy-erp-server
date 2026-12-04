package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.dhatim.fastexcel.Workbook;
import org.dhatim.fastexcel.Worksheet;

import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Format;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.LabelKeys;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;

/**
 * A list's rows as a file (QUERY {path}/export, docs/ARCHITECTURE.md §23.15
 * B6): the columns in the order asked, headed by their labels, with values as
 * the list shows them. A reference is its target's title, an enum value its
 * label, in the caller's language.
 *
 * <ul>
 * <li>{@code csv}: RFC 4180 (comma, CRLF, quotes doubled), UTF-8 with a BOM
 * so Excel reads accents; numbers with a dot, dates ISO, timestamps
 * "yyyy-MM-dd HH:mm:ss" in UTC. A text starting with = + - @ gets a leading
 * apostrophe, so a spreadsheet never runs it as a formula.</li>
 * <li>{@code xlsx}: one sheet; numbers, dates and booleans as typed cells
 * (no locale guessing), decimals at their scale, a bold frozen header row
 * with filters.</li>
 * </ul>
 */
final class ListExport {

  /** The most rows one export holds; more is refused (TOO_MANY_ROWS) rather than cut. */
  static final int MAX_ROWS = 50_000;

  enum Kind {
    CSV("csv", "text/csv; charset=utf-8"),
    XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    final String extension;
    final String contentType;

    Kind(String extension, String contentType) {
      this.extension = extension;
      this.contentType = contentType;
    }

    /** From the {@code format} query parameter; null when it is none of them. */
    static Kind parse(String format) {
      for (Kind k : values()) {
        if (k.extension.equalsIgnoreCase(format == null ? "" : format.strip())) {
          return k;
        }
      }
      return null;
    }
  }

  /** The file, ready to send. */
  record File(String fileName, String contentType, byte[] bytes) {

    /** attachment, with an ASCII name for old clients and the real one (RFC 6266 / 5987). */
    String contentDisposition() {
      String ascii = fileName.replaceAll("[^A-Za-z0-9 ._-]", "_");
      String encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20");
      return "attachment; filename=\"" + ascii + "\"; filename*=UTF-8''" + encoded;
    }
  }

  private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

  private final Messages messages;
  private final Language language;
  private final String resourceKey;
  private final List<? extends Field<?, ?>> columns;

  ListExport(Messages messages, Language language, String resourceKey, List<? extends Field<?, ?>> columns) {
    this.messages = messages;
    this.language = language;
    this.resourceKey = resourceKey;
    this.columns = List.copyOf(columns);
  }

  File write(Kind kind, List<Map<String, Object>> rows, LocalDate today) {
    String title = messages.label(language, resourceKey, LabelKeys.resource(resourceKey));
    String fileName = title.replaceAll("[\\\\/:*?\"<>|]", " ").strip() + " " + today + "." + kind.extension;
    byte[] bytes = kind == Kind.CSV ? csv(rows) : xlsx(title, rows);
    return new File(fileName, kind.contentType, bytes);
  }

  // ---- shared ----

  private String header(Field<?, ?> f) {
    String label = messages.label(language, f.name(), LabelKeys.field(resourceKey, f.name()));
    return f.type() == FieldType.INSTANT ? label + " (UTC)" : label;
  }

  /**
   * The cell's value before formatting: a reference's title (from _refs), an
   * enum's label; anything else as read.
   */
  private Object value(Field<?, ?> f, Map<String, Object> row) {
    Object v = row.get(f.name());
    if (v == null) {
      return null;
    }
    if (row.get("_refs") instanceof Map<?, ?> refs && refs.get(f.name()) instanceof Map<?, ?> ref
        && ref.get("title") != null) {
      return String.valueOf(ref.get("title"));
    }
    if (v instanceof Enum<?> e) {
      return messages.label(language, e.name(), LabelKeys.enumValue(e));
    }
    return v;
  }

  private int scale(Field<?, ?> f) {
    return f.scale() != null ? f.scale() : 2;
  }

  // ---- CSV ----

  private byte[] csv(List<Map<String, Object>> rows) {
    StringBuilder out = new StringBuilder(64 * (rows.size() + 1));
    out.append('﻿');
    List<String> line = new ArrayList<>(columns.size());
    for (Field<?, ?> f : columns) {
      line.add(header(f));
    }
    csvLine(out, line);
    for (Map<String, Object> row : rows) {
      line.clear();
      for (Field<?, ?> f : columns) {
        line.add(csvText(f, value(f, row)));
      }
      csvLine(out, line);
    }
    return out.toString().getBytes(StandardCharsets.UTF_8);
  }

  private String csvText(Field<?, ?> f, Object v) {
    if (v == null) {
      return "";
    }
    return switch (v) {
      case BigDecimal d -> d.setScale(Math.max(scale(f), d.stripTrailingZeros().scale()),
          RoundingMode.UNNECESSARY).toPlainString();
      case Instant i -> TIMESTAMP.format(LocalDateTime.ofInstant(i, ZoneOffset.UTC));
      case Boolean b -> messages.label(language, b.toString(), b ? "value.true" : "value.false");
      case String s -> defused(s);
      default -> v.toString();
    };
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

  private byte[] xlsx(String title, List<Map<String, Object>> rows) {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    try (Workbook wb = new Workbook(bytes, "Stempy ERP", "1.0")) {
      Worksheet ws = wb.newWorksheet(sheetName(title));
      int[] widths = new int[columns.size()];
      for (int c = 0; c < columns.size(); c++) {
        String h = header(columns.get(c));
        ws.value(0, c, h);
        widths[c] = h.length();
      }
      ws.range(0, 0, 0, Math.max(0, columns.size() - 1)).style().bold().set();
      for (int r = 0; r < rows.size(); r++) {
        Map<String, Object> row = rows.get(r);
        for (int c = 0; c < columns.size(); c++) {
          Field<?, ?> f = columns.get(c);
          int shown = xlsxCell(ws, r + 1, c, f, value(f, row));
          widths[c] = Math.max(widths[c], shown);
        }
      }
      for (int c = 0; c < columns.size(); c++) {
        ws.width(c, Math.min(60, widths[c] + 2));
      }
      if (!columns.isEmpty()) {
        ws.freezePane(0, 1);
        ws.setAutoFilter(0, 0, columns.size() - 1);
      }
      wb.finish();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
    return bytes.toByteArray();
  }

  /** Writes one cell; answers about how many characters it shows, for the column's width. */
  private int xlsxCell(Worksheet ws, int r, int c, Field<?, ?> f, Object v) {
    switch (v) {
      case null -> {
        return 0;
      }
      case BigDecimal d -> {
        ws.value(r, c, d);
        int scale = scale(f);
        String grouping = f.format() == Format.MONEY ? "#,##0" : "0";
        ws.style(r, c).format(scale == 0 ? grouping : grouping + "." + "0".repeat(scale)).set();
        return d.toPlainString().length() + 2;
      }
      case Long n -> {
        ws.value(r, c, n);
        return n.toString().length();
      }
      case Boolean b -> {
        ws.value(r, c, b);
        return 5;
      }
      case LocalDate d -> {
        ws.value(r, c, d);
        ws.style(r, c).format("yyyy-mm-dd").set();
        return 10;
      }
      case Instant i -> {
        ws.value(r, c, LocalDateTime.ofInstant(i, ZoneOffset.UTC));
        ws.style(r, c).format("yyyy-mm-dd hh:mm:ss").set();
        return 19;
      }
      default -> {
        String s = v.toString();
        ws.value(r, c, s);
        return s.length();
      }
    }
  }

  /** At most 31 characters, none of []:*?/\ (Excel's rules). */
  static String sheetName(String title) {
    String s = title.replaceAll("[\\[\\]:*?/\\\\]", " ").strip();
    if (s.isEmpty()) {
      s = "Export";
    }
    return s.length() > 31 ? s.substring(0, 31) : s;
  }
}
