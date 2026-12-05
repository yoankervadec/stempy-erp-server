package com.lesconstructionssapete.stempyerpserver.platform.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipFile;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Format;
import com.lesconstructionssapete.stempyerpserver.platform.error.BadRequestException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestStock;

/** A report's parameters and its export (docs/ARCHITECTURE.md §29.2); the routes are in GlReportsMySqlTest. */
class ReportExportTest {

  private static Report report() {
    return Report.of("stockReport", "/stock/report").permission("p")
        .param(ActionParam.date("from").required())
        .param(ActionParam.bool("zero"))
        .param(ActionParam.integer("depth"))
        .param(ActionParam.enumeration("status", TestStock.Status.class))
        .param(ActionParam.string("note"))
        .figure("opening", FieldType.DECIMAL, Format.MONEY)
        .rows("rows").level("level").emphasis("heading")
        .column("code", FieldType.STRING)
        .column("status", FieldType.enumOf(TestStock.Status.class))
        .column("amounts.value", FieldType.DECIMAL, Format.MONEY).summedAs("value")
        .totals("totals")
        .currency("currency")
        .data((rc, p) -> Map.of());
  }

  private static ReportParams params(String... keyValues) {
    Map<String, String> raw = new HashMap<>();
    for (int i = 0; i < keyValues.length; i += 2) {
      raw.put(keyValues[i], keyValues[i + 1]);
    }
    return ReportParams.of(report(), raw);
  }

  private final Messages messages = Messages.load(ReportExportTest.class.getClassLoader(), List.of("platform"));

  private static JsonNode answer(String currency) {
    return JsonMapperFactory.newObjectMapper().valueToTree(Map.of(
        "currency", currency,
        "opening", "1500.5",
        "rows", List.of(
            Map.of("code", "A", "status", "AVAILABLE", "level", 0, "heading", true, "amounts", Map.of("value", "100")),
            Map.of("code", "A-1", "status", "RESERVED", "level", 1, "heading", false,
                "amounts", Map.of("value", "-2.5"))),
        "totals", Map.of("value", "97.5")));
  }

  private ExportFile export(ExportFormat format, String currency) {
    return new ReportExport(messages, Language.FR, report(), ZoneOffset.UTC)
        .write(format, params("from", "2026-01-01", "zero", "TRUE", "status", "RESERVED"), answer(currency),
            LocalDate.of(2026, 12, 3));
  }

  @Test
  void parametersAreReadByTheirDeclaredTypes() {
    ReportParams p = params("from", " 2026-01-31 ", "zero", "true", "depth", "3", "status", "RESERVED", "note", "  ");

    assertEquals(LocalDate.of(2026, 1, 31), p.date("from"));
    assertTrue(p.bool("zero"));
    assertEquals(3L, p.integer("depth"));
    assertEquals(TestStock.Status.RESERVED, p.enumeration("status", TestStock.Status.class));
    assertNull(p.string("note")); // blank is absent
    assertFalse(params().bool("zero")); // absent is false
    assertThrows(IllegalArgumentException.class, () -> p.string("undeclared"));
  }

  @Test
  void aValueOfTheWrongTypeIsInvalidParameter() {
    for (String[] bad : List.of(new String[] { "from", "yesterday" }, new String[] { "zero", "yes" },
        new String[] { "depth", "1.5" }, new String[] { "status", "GONE" })) {
      BadRequestException e = assertThrows(BadRequestException.class, () -> params(bad));
      assertEquals("INVALID_PARAMETER", e.code());
      assertTrue(e.getMessage().startsWith(bad[0] + " "), e.getMessage());
    }
  }

  @Test
  void aCsvIsTheTableThenTheTotalsAtTheCurrencysDecimals() {
    String text = new String(export(ExportFormat.CSV, "CAD").bytes(), StandardCharsets.UTF_8);
    assertEquals(List.of("Code,Status,Value", "A,Available,100.00", "A-1,Reserved,-2.50", "Total,,97.50"),
        List.of(text.substring(1).split("\r\n")));

    String yen = new String(export(ExportFormat.CSV, "JPY").bytes(), StandardCharsets.UTF_8);
    assertTrue(yen.contains("A,Available,100\r\n"), yen); // no decimals in yen; -2.5 keeps its own
  }

  @Test
  void anXlsxHasTheTitleParametersFiguresThenTheTable() throws Exception {
    ExportFile file = export(ExportFormat.XLSX, "CAD");
    assertEquals("Stock report 2026-12-03.xlsx", file.fileName());

    Path path = Files.createTempFile("report", ".xlsx");
    try {
      Files.write(path, file.bytes());
      try (ZipFile zip = new ZipFile(path.toFile())) {
        String strings = new String(zip.getInputStream(zip.getEntry("xl/sharedStrings.xml")).readAllBytes(),
            StandardCharsets.UTF_8);
        String sheet = new String(zip.getInputStream(zip.getEntry("xl/worksheets/sheet1.xml")).readAllBytes(),
            StandardCharsets.UTF_8);
        String styles = new String(zip.getInputStream(zip.getEntry("xl/styles.xml")).readAllBytes(),
            StandardCharsets.UTF_8);
        // title, the parameters given (a boolean as a cell, the enum by its label), the currency, the figure
        for (String s : List.of("Stock report", "From", "Zero", "Status", "Reserved", "Devise", "CAD", "Opening")) {
          assertTrue(strings.contains(s), s + " in " + strings);
        }
        assertFalse(strings.contains("Depth"), "an absent parameter is left out");
        assertTrue(sheet.contains("<v>1500.5</v>"), sheet); // the figure, a number
        assertTrue(sheet.contains("<autoFilter ref=\"A8:C10\""), sheet); // title, 5 lines, a blank: header on row 8
        assertTrue(styles.contains("indent=\"1\""), styles); // the level-1 row
        assertTrue(styles.contains("#,##0.00"), styles);
      }
    } finally {
      Files.delete(path);
    }
  }
}
