package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Format;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.LabelKeys;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;

/**
 * A report's answer as a file (GET {path}/export, docs/ARCHITECTURE.md
 * §29.2): read by the paths its descriptor declares, from the answer as the
 * JSON route writes it, so the file shows what the report page shows. Above
 * the table (xlsx only): the report's title, the parameters given, the
 * currency, the figures. The table: the columns in declaration order, the
 * rows indented by level and in bold when emphasised, the totals as a last
 * row. Money at its currency's decimals.
 */
final class ReportExport {

  private final Messages messages;
  private final Language language;
  private final Report report;
  private final ZoneId zone;

  /** @param zone the reader's, for timestamps in a csv or xlsx (§23.15 C13) */
  ReportExport(Messages messages, Language language, Report report, ZoneId zone) {
    this.messages = messages;
    this.language = language;
    this.report = report;
    this.zone = zone;
  }

  /** As csv or xlsx (TableWriter); pdf goes through PdfExport with table(...). */
  ExportFile write(ExportFormat format, ReportParams params, JsonNode answer, LocalDate today) {
    ExportTable table = table(params, answer);
    return new ExportFile(ExportFile.name(table.title(), today, format), format.contentType,
        TableWriter.write(format, table, table.title(), zone));
  }

  /** The report's answer as a table: title, parameters, currency and figures, columns, rows, totals. */
  ExportTable table(ReportParams params, JsonNode answer) {
    String title = messages.label(language, report.key(), LabelKeys.report(report.key()));
    String currency = report.currency() == null ? null : text(at(answer, report.currency()));
    int moneyScale = moneyScale(currency);

    List<ExportTable.Entry> preamble = new ArrayList<>();
    for (Map.Entry<String, Object> p : params.values().entrySet()) {
      if (p.getValue() != null) {
        ActionParam param = params.param(p.getKey()).orElseThrow();
        String label = messages.label(language, param.name(), LabelKeys.reportParam(report.key(), param.name()));
        preamble.add(new ExportTable.Entry(label, display(p.getValue()), null));
      }
    }
    if (currency != null) {
      preamble.add(new ExportTable.Entry(messages.label(language, "currency", "export.currency"), currency, null));
    }
    for (Report.Figure f : report.figures()) {
      ExportTable.Column kind = column(lastSegment(f.path()), f.type(), f.format(), moneyScale);
      preamble.add(new ExportTable.Entry(
          messages.label(language, lastSegment(f.path()), LabelKeys.reportFigure(report.key(), f.path())),
          value(at(answer, f.path()), f.type()), kind));
    }

    List<ExportTable.Column> columns = new ArrayList<>();
    for (Report.Column c : report.columns()) {
      String label = messages.label(language, lastSegment(c.path()), LabelKeys.reportColumn(report.key(), c.path()));
      columns.add(column(label, c.type(), c.format(), moneyScale));
    }

    JsonNode rowsNode = at(answer, report.rows());
    List<ExportTable.Line> rows = new ArrayList<>();
    if (rowsNode != null && rowsNode.isArray()) {
      if (rowsNode.size() > ListExport.MAX_ROWS) {
        throw ValidationFailedException.field("from", "TOO_MANY_ROWS",
            "more than " + ListExport.MAX_ROWS + " rows; narrow the report first", Map.of("max", ListExport.MAX_ROWS));
      }
      for (JsonNode row : rowsNode) {
        List<Object> values = new ArrayList<>(columns.size());
        for (Report.Column c : report.columns()) {
          values.add(value(at(row, c.path()), c.type()));
        }
        int level = report.level() == null ? 0 : Math.max(0, at(row, report.level()) == null ? 0
            : at(row, report.level()).asInt());
        boolean bold = report.emphasis() != null && at(row, report.emphasis()) != null
            && at(row, report.emphasis()).asBoolean();
        rows.add(new ExportTable.Line(values, level, bold));
      }
    }

    ExportTable.Line totals = null;
    JsonNode totalsNode = report.totals() == null ? null : at(answer, report.totals());
    if (totalsNode != null && report.columns().stream().anyMatch(c -> c.total() != null)) {
      List<Object> values = new ArrayList<>(columns.size());
      for (Report.Column c : report.columns()) {
        values.add(c.total() == null ? null : value(at(totalsNode, c.total()), c.type()));
      }
      if (report.columns().get(0).total() == null) {
        values.set(0, messages.label(language, "total", "export.total"));
      }
      totals = new ExportTable.Line(values, 0, true);
    }

    return new ExportTable(title, preamble, columns, rows, totals,
        ListExport.yes(messages, language), ListExport.no(messages, language), currency);
  }

  private static ExportTable.Column column(String label, FieldType<?> type, Format format, int moneyScale) {
    int scale = format == Format.MONEY ? moneyScale : 2;
    return new ExportTable.Column(label, type, format, scale);
  }

  /** The currency's decimals (0 for JPY); 2 without a known currency. */
  private static int moneyScale(String code) {
    if (code == null) {
      return 2;
    }
    try {
      return Math.max(0, Currency.getInstance(code).getDefaultFractionDigits());
    } catch (IllegalArgumentException e) {
      return 2;
    }
  }

  /** A parameter's value as shown: an enum by its label. */
  private Object display(Object v) {
    return v instanceof Enum<?> e ? messages.label(language, e.name(), LabelKeys.enumValue(e)) : v;
  }

  /**
   * A JSON value as a cell of {@code type}: decimals (written as strings by
   * the JSON mapper) as BigDecimal, dates and timestamps parsed, an enum by
   * its label. Null for a missing or null value.
   */
  private Object value(JsonNode n, FieldType<?> type) {
    if (n == null || n.isNull() || n.isMissingNode()) {
      return null;
    }
    if (type == FieldType.STRING) {
      return n.asText();
    }
    if (type == FieldType.LONG) {
      return n.asLong();
    }
    if (type == FieldType.DECIMAL) {
      return n.isNumber() ? n.decimalValue() : new BigDecimal(n.asText());
    }
    if (type == FieldType.BOOLEAN) {
      return n.asBoolean();
    }
    if (type == FieldType.DATE) {
      return LocalDate.parse(n.asText());
    }
    if (type == FieldType.INSTANT) {
      return Instant.parse(n.asText());
    }
    Class<?> javaType = type.javaType();
    if (javaType.isEnum()) {
      for (Object constant : javaType.getEnumConstants()) {
        Enum<?> e = (Enum<?>) constant;
        if (e.name().equals(n.asText())) {
          return messages.label(language, e.name(), LabelKeys.enumValue(e));
        }
      }
    }
    return n.asText();
  }

  private static String text(JsonNode n) {
    return n == null || n.isNull() || n.isMissingNode() ? null : n.asText();
  }

  /** The node at a dotted path ("amounts.closing"); null when a step is missing. */
  static JsonNode at(JsonNode node, String path) {
    JsonNode n = node;
    for (String step : path.split("\\.")) {
      if (n == null || !n.isObject()) {
        return null;
      }
      n = n.get(step);
    }
    return n;
  }

  private static String lastSegment(String path) {
    return path.substring(path.lastIndexOf('.') + 1);
  }
}
