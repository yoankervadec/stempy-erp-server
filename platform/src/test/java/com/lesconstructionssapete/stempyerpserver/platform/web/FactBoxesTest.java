package com.lesconstructionssapete.stempyerpserver.platform.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Format;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Operator;
import com.lesconstructionssapete.stempyerpserver.platform.events.EventBus;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.query.QueryLimits;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.FakeDataSource;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestEntry;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestPart;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;

/**
 * FactBoxes and KPIs (docs/ARCHITECTURE.md §23.15 D16): figures-only and
 * hidden reports, figure drill-downs, FactBoxes in GET /meta for callers who
 * may or may not open them, KPIs on GET /home, and the startup checks.
 */
class FactBoxesTest {

  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();
  private static final LocalDate TODAY = LocalDate.of(2026, 12, 5);

  private ResourceCatalog catalog;
  private PermissionChecker permissions;

  /** The figures a part's FactBox shows, and a period's, whose source echoes what it was asked. */
  private static Report partFigures() {
    return Report.of("partFigures", "/inv/reports/part-figures").permission("inv.report.read")
        .param(ActionParam.string("partCode").required())
        .figuresOnly().hidden()
        .figure("moves", FieldType.LONG, null).drillDown(Link.toList("entry")
            .where("sourceType", Operator.EQUALS, Link.param("partCode")))
        .figure("value", FieldType.DECIMAL, Format.MONEY)
        .currency("currency")
        .data((rc, p) -> Map.of("moves", 3, "value", new BigDecimal("12.50"), "currency", "CAD"));
  }

  private static Report periodFigures() {
    return Report.of("periodFigures", "/inv/reports/period-figures").permission("inv.report.read")
        .param(ActionParam.date("from").required()).param(ActionParam.date("to").required())
        .figuresOnly()
        .figure("from", FieldType.DATE, null)
        .figure("total", FieldType.DECIMAL, Format.MONEY)
        .currency("currency")
        .data((rc, p) -> {
          Map<String, Object> out = new LinkedHashMap<>();
          out.put("from", p.date("from"));
          out.put("total", new BigDecimal("100.00"));
          out.put("currency", "CAD");
          return out;
        });
  }

  @BeforeEach
  void declare() {
    catalog = new ResourceCatalog();
    catalog.enterModule("inventory");
    catalog.add("/parts", TestPart.DEF, "inv.part", Set.of(Action.READ));
    catalog.add("/entries", TestEntry.DEF, "inv.entry", Set.of(Action.READ));
    catalog.report(partFigures());
    catalog.report(periodFigures());
    catalog.factbox(TestPart.DEF, FactBox.report("figures", Link.toReport("partFigures")
        .param("partCode", Link.row("code"))));
    catalog.factbox(TestPart.DEF, FactBox.list("entries", Link.toList("entry")
        .where("sourceType", Operator.EQUALS, Link.row("code"))).columns("sourceNo", "nope", "sourceType").limit(3));
    catalog.kpi(Kpi.of("monthTotal", Link.toReport("periodFigures")
        .param("from", Link.startOfMonth()).param("to", Link.today()), "total"));
    catalog.freeze();
    permissions = new PermissionChecker(new PermissionRegistry().declare(AuditLog.READ_PERMISSION, "histories")
        .declareEntity("inv.part", "parts").declareEntity("inv.entry", "entries")
        .declare("inv.report.read", "the reports"));
  }

  private RequestContext caller(String... permissionNames) {
    return new RequestContext("r", 7, 42, Set.of(permissionNames), Language.FR, ZoneId.of("America/Toronto"),
        ZoneId.of("America/Toronto"), TODAY, null);
  }

  private JsonNode meta(String... permissionNames) {
    return JSON.valueToTree(new MetaRoutes(catalog, permissions, Messages.empty()).describe(caller(permissionNames)));
  }

  private static JsonNode find(JsonNode list, String key) {
    for (JsonNode n : list) {
      if (n.get("key").asText().equals(key)) {
        return n;
      }
    }
    throw new AssertionError("no " + key + " in " + list);
  }

  @Test
  void aRecordsFactBoxesAreInItsLayoutAmongThoseTheCallerCanOpen() {
    JsonNode all = find(meta("inv.part.read", "inv.entry.read", "inv.report.read").get("resources"), "part")
        .get("layout").get("factboxes");

    assertEquals(2, all.size());
    assertEquals("figures", all.get(0).get("name").asText());
    assertEquals("{\"report\":\"partFigures\",\"params\":{\"partCode\":{\"row\":\"code\"}}}",
        all.get(0).get("link").toString());
    assertFalse(all.get(0).has("columns"));
    // a list's columns are those the caller can read (an unknown one never shows), its rows the declared limit
    assertEquals("[\"sourceNo\",\"sourceType\"]", all.get(1).get("columns").toString());
    assertEquals(3, all.get(1).get("limit").asInt());

    // no report permission: no figures; no entries: no list
    JsonNode some = find(meta("inv.part.read", "inv.entry.read").get("resources"), "part").get("layout")
        .get("factboxes");
    assertEquals(1, some.size());
    assertEquals("entries", some.get(0).get("name").asText());
    assertEquals("[]", find(meta("inv.part.read").get("resources"), "part").get("layout").get("factboxes")
        .toString());
  }

  @Test
  void aHiddenReportIsDescribedButNotInTheMenuAndAFigureMayLeadSomewhere() {
    JsonNode meta = meta("inv.part.read", "inv.entry.read", "inv.report.read");

    JsonNode figures = find(meta.get("reports"), "partFigures");
    assertTrue(figures.get("hidden").asBoolean());
    assertEquals("[]", figures.get("export").toString()); // figures only: nothing to tabulate
    assertTrue(figures.get("rows").isNull());
    assertEquals("{\"list\":\"entry\",\"where\":{\"and\":[{\"field\":\"sourceType\",\"op\":\"equals\","
        + "\"value\":{\"param\":\"partCode\"}}]}}", figures.get("figures").get(0).get("drillDown").toString());
    assertTrue(figures.get("figures").get(1).get("drillDown").isNull());
    assertEquals("currency", figures.get("figures").get(1).get("currencyField").asText());
    assertEquals("[\"periodFigures\"]", meta.get("menu").get(0).get("reports").toString());
  }

  @Test
  void aKpiIsItsReportsFigureRunWithTheCompanysDates() {
    var eventBus = new EventBus();
    eventBus.freeze();
    var endpoints = new EntityEndpoints(new UnitOfWorkFactory(new FakeDataSource(List.of())), QueryLimits.defaults(),
        permissions, eventBus, Clock.systemUTC(), new AuditLog(JSON), Optional::empty, catalog, Messages.empty());
    HomeRoutes home = new HomeRoutes(catalog, permissions, Messages.empty(), endpoints);

    JsonNode kpis = JSON.valueToTree(home.describe(caller("inv.report.read"))).get("groups").get(0).get("kpis");

    assertEquals(1, kpis.size());
    JsonNode kpi = kpis.get(0);
    assertEquals("monthTotal", kpi.get("key").asText());
    assertEquals(0, new BigDecimal("100.00").compareTo(new BigDecimal(kpi.get("value").asText())));
    assertEquals("money", kpi.get("format").asText());
    assertEquals("CAD", kpi.get("currency").asText());
    assertEquals("{\"report\":\"periodFigures\",\"params\":{\"from\":{\"value\":\"2026-12-01\"},"
        + "\"to\":{\"value\":\"2026-12-05\"}}}", kpi.get("link").toString());
    // whoever may not run the report has no KPI, and no group for it
    assertEquals("[]", JSON.valueToTree(home.describe(caller("inv.part.read"))).get("groups").toString());
  }

  @Test
  void theDeclaredFactBoxesAndKpisLeadSomewhereAndNeedTheirLabels() {
    assertEquals(List.of("resource part FactBox entries: entry has no field nope"), catalog.checkLinks());
    List<String> missing = catalog.missingLabels(Messages.empty());
    assertTrue(missing.contains("en: kpi.monthTotal"), missing.toString());
    assertTrue(missing.contains("en: part.factbox.figures"), missing.toString());
  }

  @Test
  void aFactBoxOrKpiThatLeadsNowhereIsFoundAtStartup() {
    var bad = new ResourceCatalog();
    bad.enterModule("inventory");
    bad.add("/parts", TestPart.DEF, "inv.part", Set.of(Action.READ));
    bad.report(Report.of("rowsReport", "/r").permission("p").rows("rows").column("a", FieldType.STRING)
        .data((rc, p) -> null));
    bad.report(periodFigures());
    bad.factbox(TestPart.DEF, FactBox.report("rows", Link.toReport("rowsReport")));
    bad.factbox(TestPart.DEF, FactBox.report("nowhere", Link.toReport("missing")));
    bad.kpi(Kpi.of("noFigure", Link.toReport("periodFigures").param("from", Link.today()), "nope"));
    bad.freeze();

    assertEquals(List.of(
        "KPI noFigure: report periodFigures has no figure nope",
        "resource part FactBox rows: report rowsReport has rows; a FactBox shows a figures-only report",
        "resource part FactBox nowhere: no report missing"), bad.checkLinks());
  }

  @Test
  void declarationsAreCheckedWhenMade() {
    // a FactBox: its kind's link, values from the record or constants, a list's columns and limit
    assertThrows(IllegalArgumentException.class, () -> FactBox.report("a", Link.toList("part")));
    assertThrows(IllegalArgumentException.class, () -> FactBox.list("a", Link.toReport("r")));
    assertThrows(IllegalArgumentException.class,
        () -> FactBox.report("a", Link.toReport("r").param("x", Link.param("y"))));
    assertThrows(IllegalArgumentException.class,
        () -> FactBox.report("a", Link.toReport("r").param("x", Link.today())));
    assertThrows(IllegalStateException.class, () -> FactBox.report("a", Link.toReport("r")).columns("x"));
    assertThrows(IllegalArgumentException.class, () -> FactBox.list("a", Link.toList("part")).limit(21));
    var c = new ResourceCatalog();
    c.enterModule("inventory");
    assertThrows(IllegalStateException.class, () -> c.factbox(TestPart.DEF, FactBox.report("a", Link.toReport("r"))));
    c.add("/parts", TestPart.DEF, "inv.part", Set.of(Action.READ));
    assertThrows(IllegalStateException.class, () -> c.factbox(TestPart.DEF, FactBox.list("a", Link.toList("part"))));
    c.factbox(TestPart.DEF, FactBox.report("a", Link.toReport("r")));
    assertThrows(IllegalStateException.class, () -> c.factbox(TestPart.DEF, FactBox.report("a", Link.toReport("r"))));

    // a KPI: a report link with constants or relative dates; once by key
    assertThrows(IllegalArgumentException.class, () -> Kpi.of("k", Link.toList("part"), "f"));
    assertThrows(IllegalArgumentException.class,
        () -> Kpi.of("k", Link.toReport("r").param("x", Link.row("y")), "f"));
    c.kpi(Kpi.of("k", Link.toReport("r"), "f"));
    assertThrows(IllegalStateException.class, () -> c.kpi(Kpi.of("k", Link.toReport("r"), "f")));

    // a figures-only report has figures and no rows; a figure takes a drill-down like a column
    assertThrows(IllegalStateException.class, () -> Report.of("r", "/r").permission("p").figuresOnly()
        .data((rc, p) -> null).check());
    assertThrows(IllegalStateException.class, () -> Report.of("r", "/r").permission("p").figuresOnly()
        .figure("a", FieldType.LONG, null).rows("rows").data((rc, p) -> null).check());
    assertThrows(IllegalStateException.class, () -> Report.of("r", "/r").drillDown(Link.toList("part")));
    Report r = Report.of("r", "/r").figure("a", FieldType.LONG, null).drillDown(Link.toList("part"));
    assertEquals(Set.of("a"), r.figureDrillDowns().keySet());
  }
}
