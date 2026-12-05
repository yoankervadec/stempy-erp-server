package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Format;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.CompanyHeaders;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfFormats;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfPages;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfRenderer;
import com.lesconstructionssapete.stempyerpserver.platform.security.UserDirectory;

/**
 * An ExportTable as a PDF (docs/ARCHITECTURE.md §29.3): the shared page
 * (PdfPages) with the company's name and logo, the title, the parameters and
 * figures as details, then the table (pdf/table.html): rows indented by level
 * and in bold when marked, the totals as the last bold row. Values in the
 * page's language; amounts at their scale without a currency sign (the
 * details say the currency once, and figures carry it). Landscape when the
 * columns' text would not fit a portrait page. At most MAX_ROWS rows: a PDF is
 * for reading and sending, the xlsx is for data.
 */
final class PdfExport {

  /** The most rows one PDF holds; more is 422 TOO_MANY_ROWS (on "format": the xlsx takes them). */
  static final int MAX_ROWS = 5_000;

  /** Characters of text across a portrait Letter page at 9pt, roughly; wider goes landscape. */
  private static final int PORTRAIT_CHARS = 120;

  /** What a PDF needs from the platform; ModuleHost passes it to EntityEndpoints.usePdf(...). */
  record Support(PdfRenderer renderer, PdfPages pages, Supplier<Optional<CompanyHeaders>> companies,
      Supplier<Optional<UserDirectory>> users) {

    Support {
      Objects.requireNonNull(renderer, "renderer");
      Objects.requireNonNull(pages, "pages");
      Objects.requireNonNull(companies, "companies");
      Objects.requireNonNull(users, "users");
    }
  }

  private final Support support;
  private final Messages messages;
  private final UnitOfWorkFactory uowFactory;

  PdfExport(Support support, Messages messages, UnitOfWorkFactory uowFactory) {
    this.support = support;
    this.messages = messages;
    this.uowFactory = uowFactory;
  }

  /** What a document's page is printed with (DocumentPrint): the language, formats, company, who and when. */
  DocumentPrint.Context context(RequestContext rc, Language language, Instant now) {
    Who who = who(rc);
    return new DocumentPrint.Context(language, new PdfFormats(language, rc.zone()), messages, support.pages(), who.company(),
        who.user(), now);
  }

  /** Renders a document's page. */
  byte[] render(PdfPages.Page page) {
    return support.renderer().render(support.pages().document(page));
  }

  private record Who(CompanyHeaders.Header company, String user) {
  }

  /** The company's header and the caller's name, in a read-only transaction. */
  private Who who(RequestContext rc) {
    return uowFactory.executeReadOnly(uow -> new Who(
        support.companies().get().flatMap(c -> c.find(uow, rc.companyId())).orElse(null),
        support.users().get().map(d -> d.find(uow, List.of(rc.userId())).get(rc.userId()))
            .map(UserDirectory.UserSummary::name).orElse(null)));
  }

  ExportFile write(RequestContext rc, ExportTable table, LocalDate today, Instant now) {
    if (table.rows().size() > MAX_ROWS) {
      throw ValidationFailedException.field("format", "TOO_MANY_ROWS",
          "more than " + MAX_ROWS + " rows for a PDF; filter, or export as xlsx", Map.of("max", MAX_ROWS));
    }
    Language language = rc.language();
    PdfFormats formats = new PdfFormats(language, rc.zone());

    Who who = who(rc);
    String company = who.company() == null ? null : who.company().name();

    List<PdfPages.Detail> details = new ArrayList<>();
    for (ExportTable.Entry e : table.preamble()) {
      details.add(new PdfPages.Detail(e.label(), detailText(e, table, formats)));
    }

    List<List<String>> texts = new ArrayList<>();
    List<ExportTable.Line> lines = new ArrayList<>(table.rows());
    if (table.totals() != null) {
      lines.add(table.totals());
    }
    for (ExportTable.Line line : lines) {
      List<String> cells = new ArrayList<>();
      for (int c = 0; c < table.columns().size(); c++) {
        cells.add(cellText(table.columns().get(c), line.values().get(c), table, formats));
      }
      texts.add(cells);
    }

    String body = support.pages().template("pdf/table.html").execute(tableModel(table, lines, texts, language));
    String printed = String.join(" ", messages.label(language, "printed", "pdf.printed"), formats.timestamp(now));
    if (who.user() != null) {
      printed += " " + messages.label(language, "by", "pdf.by") + " " + who.user();
    }
    String runningBottom = company == null ? printed : company + " · " + printed;
    PdfPages.Page page = new PdfPages.Page(language, table.title(), company, details, table.title(), runningBottom,
        landscape(table, texts), body, who.company() == null ? null : who.company().logo());
    byte[] pdf = support.renderer().render(support.pages().document(page));
    return new ExportFile(ExportFile.name(table.title(), today, ExportFormat.PDF), ExportFormat.PDF.contentType, pdf);
  }

  private Map<String, Object> tableModel(ExportTable table, List<ExportTable.Line> lines, List<List<String>> texts,
      Language language) {
    List<Boolean> numeric = new ArrayList<>();
    List<Map<String, Object>> columns = new ArrayList<>();
    for (int c = 0; c < table.columns().size(); c++) {
      numeric.add(numeric(table.columns().get(c), table.rows(), c));
      columns.add(Map.of("label", table.columns().get(c).label(), "num", numeric.get(c)));
    }
    List<Map<String, Object>> rows = new ArrayList<>();
    for (int r = 0; r < lines.size(); r++) {
      ExportTable.Line line = lines.get(r);
      boolean total = table.totals() != null && r == lines.size() - 1;
      List<Map<String, Object>> cells = new ArrayList<>();
      for (int c = 0; c < table.columns().size(); c++) {
        Map<String, Object> cell = new HashMap<>();
        cell.put("text", texts.get(r).get(c));
        cell.put("num", numeric.get(c));
        cell.put("indent", c == 0 && line.level() > 0 ? String.valueOf(4 + 12 * line.level()) : false);
        cells.add(cell);
      }
      Map<String, Object> row = new HashMap<>();
      row.put("cls", total ? "total" : line.bold() ? "strong" : false);
      row.put("cells", cells);
      rows.add(row);
    }
    Map<String, Object> model = new HashMap<>();
    model.put("hasRows", !table.rows().isEmpty());
    model.put("columns", columns);
    model.put("rows", rows);
    model.put("noRows", messages.label(language, "noRows", "pdf.noRows"));
    return model;
  }

  /**
   * Right-aligned: a number column whose rows hold numbers (the totals row's
   * "Total" label aside). A reference is an integer field shown by its target's
   * title ("HW"): text, left-aligned.
   */
  private static boolean numeric(ExportTable.Column c, List<ExportTable.Line> rows, int index) {
    if (c.type() != FieldType.DECIMAL && c.type() != FieldType.LONG) {
      return false;
    }
    for (ExportTable.Line row : rows) {
      Object v = row.values().get(index);
      if (v != null && !(v instanceof Number)) {
        return false;
      }
    }
    return true;
  }

  private String cellText(ExportTable.Column c, Object v, ExportTable table, PdfFormats f) {
    return switch (v) {
      case null -> "";
      case BigDecimal d -> f.number(d, c.scale());
      case Long l -> f.integer(l);
      case Integer i -> f.integer(i);
      case Boolean b -> b ? table.yes() : table.no();
      case LocalDate d -> f.shortDate(d);
      case Instant i -> f.timestamp(i);
      default -> v.toString();
    };
  }

  /** A detail as a sentence would say it: a long date, an amount with its currency. */
  private String detailText(ExportTable.Entry e, ExportTable table, PdfFormats f) {
    Object v = e.value();
    if (v instanceof BigDecimal d && e.kind() != null && e.kind().format() == Format.MONEY
        && table.currency() != null) {
      return f.money(d, table.currency());
    }
    if (v instanceof LocalDate d) {
      return f.date(d);
    }
    return e.kind() == null ? cellText(new ExportTable.Column("", FieldType.STRING, null, 2), v, table, f)
        : cellText(e.kind(), v, table, f);
  }

  /** Landscape when the widest text of each column, side by side, would not fit across a portrait page. */
  private static boolean landscape(ExportTable table, List<List<String>> texts) {
    int total = 0;
    for (int c = 0; c < table.columns().size(); c++) {
      int width = table.columns().get(c).label().length();
      for (List<String> row : texts) {
        width = Math.max(width, Math.min(40, row.get(c).length()));
      }
      total += width + 2;
    }
    return total > PORTRAIT_CHARS;
  }
}
