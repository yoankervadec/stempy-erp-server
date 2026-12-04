package com.lesconstructionssapete.stempyerpserver.platform.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Format;
import com.lesconstructionssapete.stempyerpserver.platform.error.ServiceUnavailableException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.CompanyHeaders;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfDocument;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfPages;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfRenderer;
import com.lesconstructionssapete.stempyerpserver.platform.security.UserDirectory;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.FakeDataSource;

/** A table as a PDF page (docs/ARCHITECTURE.md §29.3), with a renderer that keeps the HTML; real renders in GL tests. */
class PdfExportTest {

  private final Messages messages = Messages.load(PdfExportTest.class.getClassLoader(), List.of("platform"));
  private final PdfPages pages = new PdfPages(messages);
  private final AtomicReference<PdfDocument> rendered = new AtomicReference<>();
  private final PdfRenderer renderer = doc -> {
    rendered.set(doc);
    return "%PDF-fake".getBytes(StandardCharsets.ISO_8859_1);
  };
  private final CompanyHeaders companies = (uow, id) -> Optional.of(new CompanyHeaders.Header("Sapete & fils",
      new PdfPages.Logo("logo.png", new byte[] { 1 })));
  private final UserDirectory users = (uow, ids) -> Map.of(7L, new UserDirectory.UserSummary(7, "U7", "Yoan K."));
  private final RequestContext rc = new RequestContext("r", 7, 42, Set.of(), Language.FR);

  private PdfExport export(PdfRenderer r) {
    return new PdfExport(new PdfExport.Support(r, pages, () -> Optional.of(companies), () -> Optional.of(users)),
        messages, new UnitOfWorkFactory(new FakeDataSource(List.of())));
  }

  private static ExportTable table(List<ExportTable.Line> rows, List<ExportTable.Column> columns) {
    ExportTable.Column money = new ExportTable.Column("Ouverture", FieldType.DECIMAL, Format.MONEY, 2);
    return new ExportTable("Balance de vérification", List.of(
        new ExportTable.Entry("Du", LocalDate.of(2026, 1, 1), null),
        new ExportTable.Entry("Zéros", true, null),
        new ExportTable.Entry("Ouverture", new BigDecimal("-1500.5"), money)),
        columns, rows,
        new ExportTable.Line(new ArrayList<>(List.of("Total", new BigDecimal("97.5"))), 0, true),
        "Oui", "Non", "CAD");
  }

  private static final List<ExportTable.Column> TWO = List.of(
      new ExportTable.Column("Compte", FieldType.STRING, null, 2),
      new ExportTable.Column("Solde", FieldType.DECIMAL, Format.MONEY, 2));

  private static List<ExportTable.Line> rows() {
    return List.of(
        new ExportTable.Line(List.of("1000 <Actif>", new BigDecimal("100")), 0, true),
        new ExportTable.Line(List.of("1010 Banque", new BigDecimal("-2.5")), 1, false));
  }

  @Test
  void aReportPageHasItsCompanyDetailsRowsAndTotals() {
    ExportFile file = export(renderer).write(rc, table(rows(), TWO), LocalDate.of(2026, 12, 3),
        Instant.parse("2026-12-03T19:05:00Z"));

    assertEquals("Balance de vérification 2026-12-03.pdf", file.fileName());
    assertEquals("application/pdf", file.contentType());
    PdfDocument doc = rendered.get();
    String html = doc.html();
    assertTrue(doc.files().containsKey("logo.png"));
    assertTrue(html.contains("Sapete &amp; fils"), html);
    // details: a long date, yes / no, a figure with its currency
    assertTrue(html.contains("<dt>Du</dt><dd>1 janvier 2026</dd>"), html);
    assertTrue(html.contains("<dt>Zéros</dt><dd>Oui</dd>"), html);
    assertTrue(html.contains("<dd>-1 500,50 $</dd>"), html);
    // rows: a bold heading, an indented child, escaped text, amounts without their sign, the totals last
    assertTrue(html.contains("<tr class=\"strong\"><td>1000 &lt;Actif&gt;</td><td class=\"num\">100,00</td></tr>"),
        html);
    assertTrue(html.contains("<td style=\"padding-left: 16px\">1010 Banque</td><td class=\"num\">-2,50</td>"), html);
    assertTrue(html.contains("<tr class=\"total\"><td>Total</td><td class=\"num\">97,50</td></tr>"), html);
    // every page's footer: company, printed at (UTC), by whom; a CSS string, so "&" is the escape \26
    assertTrue(html.contains("content: \"Sapete \\26  fils · imprimé le 2026-12-03 19:05 UTC par Yoan K.\""),
        html);
    assertTrue(html.contains("size: Letter;"), html);
  }

  @Test
  void manyWideColumnsGoLandscape() {
    List<ExportTable.Column> wide = new ArrayList<>();
    List<Object> values = new ArrayList<>();
    for (int i = 0; i < 9; i++) {
      wide.add(new ExportTable.Column("Colonne " + i, FieldType.STRING, null, 2));
      values.add("une valeur assez longue " + i);
    }
    ExportTable t = new ExportTable("Large", List.of(), wide, List.of(ExportTable.Line.plain(values)), null, "Oui",
        "Non", null);
    export(renderer).write(rc, t, LocalDate.of(2026, 12, 3), Instant.now());
    assertTrue(rendered.get().html().contains("size: Letter landscape;"));
  }

  @Test
  void aReferenceShownByItsTitleIsTextNotANumber() {
    List<ExportTable.Column> cols = List.of(new ExportTable.Column("Code", FieldType.STRING, null, 2),
        new ExportTable.Column("Catégorie", FieldType.LONG, null, 2),
        new ExportTable.Column("Quantité", FieldType.LONG, null, 2));
    ExportTable t = new ExportTable("Produits", List.of(), cols,
        List.of(ExportTable.Line.plain(List.of("P-1", "HW", 12L))), null, "Oui", "Non", null);
    export(renderer).write(rc, t, LocalDate.of(2026, 12, 3), Instant.now());
    String html = rendered.get().html();
    assertTrue(html.contains("<td>P-1</td><td>HW</td><td class=\"num\">12</td>"), html);
    assertTrue(html.contains("<th>Catégorie</th><th class=\"num\">Quantité</th>"), html);
  }

  @Test
  void anEmptyReportSaysSo() {
    ExportTable t = new ExportTable("Vide", List.of(), TWO, List.of(), null, "Oui", "Non", null);
    export(renderer).write(rc, t, LocalDate.of(2026, 12, 3), Instant.now());
    assertTrue(rendered.get().html().contains("Aucune ligne."), rendered.get().html());
    assertFalse(rendered.get().html().contains("<thead>"));
  }

  @Test
  void tooManyRowsForAPdfIsRefusedAndAnUnavailableRendererIs503() {
    List<ExportTable.Line> many = Collections.nCopies(PdfExport.MAX_ROWS + 1,
        ExportTable.Line.plain(List.of("x", BigDecimal.ONE)));
    ValidationFailedException e = assertThrows(ValidationFailedException.class,
        () -> export(renderer).write(rc, table(many, TWO), LocalDate.now(), Instant.now()));
    assertEquals("TOO_MANY_ROWS", e.fieldErrors().get(0).code());
    assertEquals("format", e.fieldErrors().get(0).field());

    assertThrows(ServiceUnavailableException.class, () -> export(PdfRenderer.unconfigured())
        .write(rc, table(rows(), TWO), LocalDate.now(), Instant.now()));
  }
}
