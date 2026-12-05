package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.LabelKeys;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;

/**
 * A list's rows as a file (QUERY {path}/export, docs/ARCHITECTURE.md §23.15
 * B6): the columns in the order asked, headed by their labels, with values as
 * the list shows them. A reference is its target's title, an enum value its
 * label, in the caller's language. As csv or xlsx, no title above the table:
 * the header is the first line (TableWriter). As a PDF (PdfExport), the
 * resource's name and what the list shows (search, filtered, row count) head
 * the page.
 */
final class ListExport {

  /** The most rows one export holds; more is refused (TOO_MANY_ROWS) rather than cut. */
  static final int MAX_ROWS = 50_000;

  private final Messages messages;
  private final Language language;
  private final String resourceKey;
  private final List<? extends Field<?, ?>> columns;
  private final ZoneId zone;

  /** @param zone the reader's: timestamps are written as they were there, the column says which (§23.15 C13) */
  ListExport(Messages messages, Language language, String resourceKey, List<? extends Field<?, ?>> columns,
      ZoneId zone) {
    this.messages = messages;
    this.language = language;
    this.resourceKey = resourceKey;
    this.columns = List.copyOf(columns);
    this.zone = zone;
  }

  /** As csv or xlsx (TableWriter): the table without a title, its header on the first line. */
  ExportFile write(ExportFormat format, List<Map<String, Object>> rows, LocalDate today) {
    ExportTable table = table(rows, false, List.of());
    String title = title();
    return new ExportFile(ExportFile.name(title, today, format), format.contentType,
        TableWriter.write(format, table, title, zone));
  }

  /** The resource's name: the file's, and a PDF's title. */
  String title() {
    return messages.label(language, resourceKey, LabelKeys.resource(resourceKey));
  }

  /**
   * The rows as a table; {@code titled} (a PDF) gives it the resource's name
   * and {@code details} as its preamble.
   */
  ExportTable table(List<Map<String, Object>> rows, boolean titled, List<ExportTable.Entry> details) {
    List<ExportTable.Column> cols = new ArrayList<>();
    for (Field<?, ?> f : columns) {
      cols.add(new ExportTable.Column(header(f), f.type(), f.format(), f.scale() != null ? f.scale() : 2));
    }
    List<ExportTable.Line> lines = new ArrayList<>(rows.size());
    for (Map<String, Object> row : rows) {
      List<Object> values = new ArrayList<>(columns.size());
      for (Field<?, ?> f : columns) {
        values.add(value(f, row));
      }
      lines.add(ExportTable.Line.plain(values));
    }
    return new ExportTable(titled ? title() : null, titled ? details : List.of(), cols, lines, null,
        yes(messages, language), no(messages, language), null);
  }

  static String yes(Messages messages, Language language) {
    return messages.label(language, "true", "value.true");
  }

  static String no(Messages messages, Language language) {
    return messages.label(language, "false", "value.false");
  }

  private String header(Field<?, ?> f) {
    String label = messages.label(language, f.name(), LabelKeys.field(resourceKey, f.name()));
    return f.type() == FieldType.INSTANT ? label + " (" + (zone.equals(ZoneOffset.UTC) ? "UTC" : zone.getId()) + ")"
        : label;
  }

  /**
   * The cell's value: a reference's title (from _refs), an enum's label;
   * anything else as read.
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
}
