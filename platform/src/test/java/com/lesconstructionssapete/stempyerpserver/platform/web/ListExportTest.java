package com.lesconstructionssapete.stempyerpserver.platform.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestStock;

/** How a list export writes its values (docs/ARCHITECTURE.md §23.15 B6); the route is in ItemRoutesMySqlTest. */
class ListExportTest {

  static final class Row {
    Long id;
    String code;
    BigDecimal amount;
    BigDecimal quantity;
    Boolean enabled;
    LocalDate day;
    Instant at;
    TestStock.Status status;
    Long partId;
  }

  private static final EntityDefinition<Row> DEF = EntityDefinition.of("part", "rows", Row::new);
  private static final Field<Row, String> CODE = DEF.string("code", "code", r -> r.code, (r, v) -> r.code = v);
  private static final Field<Row, BigDecimal> AMOUNT = DEF.decimal("amount", "amount", r -> r.amount,
      (r, v) -> r.amount = v).money();
  private static final Field<Row, BigDecimal> QUANTITY = DEF.decimal("quantity", "quantity", r -> r.quantity,
      (r, v) -> r.quantity = v).scale(3);
  private static final Field<Row, Boolean> ENABLED = DEF.bool("enabled", "enabled", r -> r.enabled,
      (r, v) -> r.enabled = v);
  private static final Field<Row, LocalDate> DAY = DEF.date("day", "day", r -> r.day, (r, v) -> r.day = v);
  private static final Field<Row, Instant> AT = DEF.instant("at", "at", r -> r.at, (r, v) -> r.at = v);
  private static final Field<Row, TestStock.Status> STATUS = DEF.enumeration("status", "status",
      TestStock.Status.class, r -> r.status, (r, v) -> r.status = v);
  private static final Field<Row, Long> PART_ID = DEF.integer("partId", "part_id", r -> r.partId,
      (r, v) -> r.partId = v);

  static {
    DEF.id("id", r -> r.id, (r, v) -> r.id = v);
  }

  /** The platform's texts (yes / no, field.code); other labels fall back to their humanized names. */
  private final Messages messages = Messages.load(ListExportTest.class.getClassLoader(), List.of("platform"));

  private static Map<String, Object> row(String code, String amount, Boolean enabled) {
    Map<String, Object> row = new HashMap<>();
    row.put("code", code);
    row.put("amount", amount == null ? null : new BigDecimal(amount));
    row.put("quantity", new BigDecimal("2.5"));
    row.put("enabled", enabled);
    row.put("day", LocalDate.of(2026, 12, 3));
    row.put("at", Instant.parse("2026-12-03T23:45:06Z"));
    row.put("status", TestStock.Status.AVAILABLE);
    row.put("partId", 7L);
    row.put("_refs", Map.of("partId", Map.of("id", 7, "title", "P-7")));
    return row;
  }

  private ExportFile export(Language language, ExportFormat kind, List<Map<String, Object>> rows) {
    return export(language, kind, rows, ZoneOffset.UTC);
  }

  private ExportFile export(Language language, ExportFormat kind, List<Map<String, Object>> rows, ZoneId zone) {
    return new ListExport(messages, language, "part", List.of(CODE, AMOUNT, QUANTITY, ENABLED, DAY, AT, STATUS,
        PART_ID), zone).write(kind, rows, LocalDate.of(2026, 12, 3));
  }

  @Test
  void aCsvHasLabelledHeadersAndValuesAsTheListShowsThem() {
    ExportFile file = export(Language.FR, ExportFormat.CSV, List.of(
        row("A-1", "1234.5", true),
        row("=SUM(A1)", null, false),
        row("Say \"hi\", then go", "-3", null)));

    String text = new String(file.bytes(), StandardCharsets.UTF_8);
    assertTrue(text.startsWith("﻿"));
    String[] lines = text.substring(1).split("\r\n");
    assertEquals("Code,Amount,Quantity,Enabled,Day,At (UTC),Status,Part id", lines[0]);
    assertEquals("A-1,1234.50,2.500,Oui,2026-12-03,2026-12-03 23:45:06,Available,P-7", lines[1]);
    // a formula is defused; a missing amount is empty
    assertEquals("'=SUM(A1),,2.500,Non,2026-12-03,2026-12-03 23:45:06,Available,P-7", lines[2]);
    // quotes doubled inside a quoted cell; a negative number stays a number; no boolean is empty
    assertEquals("\"Say \"\"hi\"\", then go\",-3.00,2.500,,2026-12-03,2026-12-03 23:45:06,Available,P-7",
        lines[3]);
    assertEquals("Part 2026-12-03.csv", file.fileName());
    assertEquals("text/csv; charset=utf-8", file.contentType());
  }

  @Test
  void timestampsAreWrittenInTheReadersZoneWhichTheColumnNames() {
    String text = new String(export(Language.FR, ExportFormat.CSV, List.of(row("A-1", "1", true)),
        ZoneId.of("America/Toronto")).bytes(), StandardCharsets.UTF_8);

    String[] lines = text.substring(1).split("\r\n");
    assertTrue(lines[0].contains(",At (America/Toronto),"), lines[0]);
    // 23:45 UTC on 3 December is 18:45 in Toronto (EST, UTC-5)
    assertTrue(lines[1].contains(",2026-12-03 18:45:06,"), lines[1]);
  }

  @Test
  void aReferenceWithoutATitleIsItsId() {
    Map<String, Object> row = row("A-1", "1", true);
    row.remove("_refs");
    String text = new String(export(Language.EN, ExportFormat.CSV, List.of(row)).bytes(), StandardCharsets.UTF_8);
    assertTrue(text.split("\r\n")[1].endsWith(",Available,7"), text);
  }

  @Test
  void anXlsxIsAZipNamedForItsResource() {
    ExportFile file = export(Language.EN, ExportFormat.XLSX, List.of(row("A-1", "1", true)));

    assertEquals('P', file.bytes()[0]);
    assertEquals('K', file.bytes()[1]);
    assertEquals("Part 2026-12-03.xlsx", file.fileName());
  }

  @Test
  void theFileNameSurvivesInTheHeaderAndTheSheetNameFollowsExcelsRules() {
    ExportFile file = new ExportFile("Pièces 2026-12-03.csv", "text/csv", new byte[0]);
    assertEquals("attachment; filename=\"Pi_ces 2026-12-03.csv\"; filename*=UTF-8''Pi%C3%A8ces%202026-12-03.csv",
        file.contentDisposition());
    assertEquals("A b c", TableWriter.sheetName("A/b?c"));
    assertEquals(31, TableWriter.sheetName("x".repeat(40)).length());
    assertEquals("Export", TableWriter.sheetName("[]"));
  }

  @Test
  void onlyKnownFormatsAreAccepted() {
    assertEquals(ExportFormat.XLSX, ExportFormat.parse(" XLSX "));
    assertNull(ExportFormat.parse("docx"));
    assertNull(ExportFormat.parse(null));
    // lists and reports both take csv, xlsx and pdf
    var e = assertThrows(com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException.class,
        () -> ExportFormat.require("docx", ExportFormat.LIST));
    assertEquals("must be one of csv, xlsx, pdf", e.fieldErrors().get(0).message());
    assertEquals(ExportFormat.PDF, ExportFormat.require("pdf", ExportFormat.LIST));
    assertEquals(ExportFormat.PDF, ExportFormat.require("pdf", ExportFormat.REPORT));
  }

  @Test
  void aListPdfsTableHasTheResourcesNameAndItsDetails() {
    var details = List.of(new ExportTable.Entry("Recherche", "bolt", null));
    ListExport export = new ListExport(messages, Language.FR, "part", List.of(CODE, AMOUNT), ZoneOffset.UTC);
    ExportTable titled = export.table(List.of(row("A-1", "1", true)), true, details);
    ExportTable plain = export.table(List.of(row("A-1", "1", true)), false, details);

    assertEquals("Part", titled.title());
    assertEquals(details, titled.preamble());
    assertEquals(null, plain.title()); // csv and xlsx start with the header
    assertEquals(List.of(), plain.preamble());
    assertEquals(List.of("A-1", new java.math.BigDecimal("1")), titled.rows().get(0).values());
  }
}
