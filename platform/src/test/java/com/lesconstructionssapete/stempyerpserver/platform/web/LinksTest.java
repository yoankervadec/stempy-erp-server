package com.lesconstructionssapete.stempyerpserver.platform.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Operator;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestEntry;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestPart;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;

/**
 * Drill-downs and Navigate (docs/ARCHITECTURE.md §23.15 C10 to C12): what GET
 * /meta says about a report's rows and cells, a field, a document's entries,
 * for callers who may or may not read the targets; and the startup check.
 */
class LinksTest {

  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();
  private static final Report.Source NO_DATA = (rc, params) -> null;

  private ResourceCatalog catalog;
  private MetaRoutes meta;

  /** Parts are documents of type "inv.part"; entries are posted by them; a report lists parts. */
  @BeforeEach
  void declare() {
    catalog = new ResourceCatalog();
    catalog.enterModule("inventory");
    catalog.add("/parts", TestPart.DEF, "inv.part", Set.of(Action.READ));
    catalog.add("/entries", TestEntry.DEF, "inv.entry", Set.of(Action.READ));
    catalog.source(TestPart.DEF, List.of("inv.part", "inv.part-return"));
    catalog.entries(TestEntry.DEF, TestEntry.SOURCE_TYPE, TestEntry.SOURCE_ID, TestEntry.SOURCE_NO);
    catalog.report(Report.of("partList", "/inv/reports/parts").permission("inv.report.read")
        .param(ActionParam.date("from")).param(ActionParam.date("to"))
        .rows("rows").emphasis("isTotal")
        .rowDrillDown(Link.toRecord("part", Link.row("id")))
        .column("code", FieldType.STRING)
        .column("moves", FieldType.DECIMAL).drillDown(Link.toReport("partMoves")
            .param("partCode", Link.row("code")).param("from", Link.param("from")).unless("isTotal"))
        .data(NO_DATA));
    catalog.report(Report.of("partMoves", "/inv/reports/moves").permission("inv.moves.read")
        .param(ActionParam.string("partCode")).param(ActionParam.date("from"))
        .rows("rows").column("date", FieldType.DATE).data(NO_DATA));
    catalog.freeze();
    PermissionRegistry registry = new PermissionRegistry().declare(AuditLog.READ_PERMISSION, "See histories")
        .declareEntity("inv.part", "parts")
        .declareEntity("inv.entry", "entries").declare("inv.report.read", "the report")
        .declare("inv.moves.read", "the moves");
    meta = new MetaRoutes(catalog, new PermissionChecker(registry), Messages.empty());
  }

  private JsonNode describe(String... permissions) {
    return JSON.valueToTree(meta.describe(new RequestContext("r", 7, 42, Set.of(permissions))));
  }

  private static JsonNode find(JsonNode list, String key) {
    for (JsonNode n : list) {
      if (n.get("key").asText().equals(key)) {
        return n;
      }
    }
    throw new AssertionError("no " + key + " in " + list);
  }

  private static JsonNode field(JsonNode resource, String name) {
    for (JsonNode f : resource.get("fields")) {
      if (f.get("name").asText().equals(name)) {
        return f;
      }
    }
    throw new AssertionError("no field " + name);
  }

  @Test
  void aReportsRowsAndCellsSayWhereTheyLead() {
    JsonNode report = find(describe("inv.report.read", "inv.moves.read", "inv.part.read").get("reports"), "partList");

    assertEquals("{\"record\":\"part\",\"id\":{\"row\":\"id\"}}", report.get("drillDown").toString());
    JsonNode columns = report.get("columns");
    assertTrue(columns.get(0).get("drillDown").isNull());
    assertEquals("{\"report\":\"partMoves\",\"params\":{\"partCode\":{\"row\":\"code\"},\"from\":{\"param\":\"from\"}},"
        + "\"unless\":\"isTotal\"}", columns.get(1).get("drillDown").toString());
  }

  @Test
  void aLinkToWhatTheCallerCantReadIsLeftOut() {
    JsonNode report = find(describe("inv.report.read").get("reports"), "partList");

    assertTrue(report.get("drillDown").isNull()); // can't read parts
    assertTrue(report.get("columns").get(1).get("drillDown").isNull()); // can't run the moves report
  }

  @Test
  void aDocumentNavigatesToTheEntriesItPosted() {
    JsonNode part = find(describe("inv.part.read", "inv.entry.read").get("resources"), "part");

    JsonNode navigate = part.get("navigate");
    assertEquals(1, navigate.size());
    assertEquals("Entry", navigate.get(0).get("label").asText()); // humanized: no label bundle here
    assertEquals("{\"list\":\"entry\",\"where\":{\"and\":["
        + "{\"field\":\"sourceType\",\"op\":\"in\",\"value\":{\"value\":[\"inv.part\",\"inv.part-return\"]}},"
        + "{\"field\":\"sourceId\",\"op\":\"equals\",\"value\":{\"row\":\"id\"}}]}}",
        navigate.get(0).get("link").toString());
    // without the entries, nothing to navigate to
    assertEquals("[]", find(describe("inv.part.read").get("resources"), "part").get("navigate").toString());
  }

  @Test
  void anEntrysNumberOpensTheDocumentThatPostedIt() {
    JsonNode entry = find(describe("inv.part.read", "inv.entry.read").get("resources"), "entry");

    assertEquals("{\"record\":{\"by\":{\"row\":\"sourceType\"},"
        + "\"resources\":{\"inv.part\":\"part\",\"inv.part-return\":\"part\"}},\"id\":{\"row\":\"sourceId\"}}",
        field(entry, "sourceNo").get("drillDown").toString());
    assertFalse(field(entry, "sourceType").has("drillDown"));
    // the documents can't be read: the number leads nowhere
    assertFalse(field(find(describe("inv.entry.read").get("resources"), "entry"), "sourceNo").has("drillDown"));
  }

  @Test
  void theDeclaredLinksAllLeadSomewhere() {
    assertEquals(List.of(), catalog.checkLinks());
  }

  @Test
  void aLinkThatLeadsNowhereIsFoundAtStartup() {
    var bad = new ResourceCatalog();
    bad.enterModule("inventory");
    bad.add("/parts", TestPart.DEF, "inv.part", Set.of(Action.READ));
    bad.report(Report.of("broken", "/inv/reports/broken").permission("p").param(ActionParam.date("from"))
        .rows("rows")
        .rowDrillDown(Link.toReport("nowhere"))
        .column("a", FieldType.STRING).drillDown(Link.toReport("broken").param("to", Link.param("to")))
        .column("b", FieldType.STRING).drillDown(Link.toList("part").where("note", Operator.EQUALS, Link.row("b")))
        .column("c", FieldType.STRING).drillDown(Link.toRecord("widget", Link.row("c")))
        .column("d", FieldType.STRING).drillDown(Link.toSource(Link.row("t"), Link.row("d")))
        .data(NO_DATA));
    bad.freeze();

    List<String> problems = bad.checkLinks();

    assertEquals(List.of(
        "report broken rows: no report nowhere",
        "report broken column a: no parameter to to take a value from",
        "report broken column a: report broken has no parameter to",
        "report broken column b: part.note can't be filtered with EQUALS",
        "report broken column c: no resource widget",
        "report broken column d: no resource declared a document type (EntityEndpoints.source)"), problems);
  }

  @Test
  void declarationsAreCheckedWhenMade() {
    var c = new ResourceCatalog();
    c.enterModule("inventory");
    c.add("/parts", TestPart.DEF, "inv.part", Set.of(Action.READ));
    c.add("/entries", TestEntry.DEF, "inv.entry", Set.of(Action.READ));
    c.source(TestPart.DEF, List.of("inv.part"));

    // a document type has one source; entries need their type and id filterable
    assertThrows(IllegalStateException.class, () -> c.source(TestPart.DEF, List.of("inv.part")));
    assertThrows(IllegalArgumentException.class,
        () -> c.entries(TestEntry.DEF, TestEntry.SOURCE_NO, TestEntry.SOURCE_ID, TestEntry.SOURCE_NO));
    // a field drill-down is on the resource's own field, once
    c.drillDown(TestPart.DEF, TestPart.NOTE, Link.toRecord("part", Link.row("id")));
    assertThrows(IllegalStateException.class,
        () -> c.drillDown(TestPart.DEF, TestPart.NOTE, Link.toRecord("part", Link.row("id"))));
    assertThrows(IllegalArgumentException.class,
        () -> c.drillDown(TestPart.DEF, TestEntry.SOURCE_NO, Link.toRecord("part", Link.row("id"))));
    // a link's parts fit its kind
    assertThrows(IllegalStateException.class, () -> Link.toRecord("part", Link.row("id")).param("x", Link.row("y")));
    assertThrows(IllegalStateException.class, () -> Link.toReport("r").where("x", Operator.EQUALS, Link.row("y")));
    assertThrows(IllegalArgumentException.class, () -> Link.row("not a path"));
    assertThrows(IllegalStateException.class,
        () -> Report.of("r", "/r").drillDown(Link.toRecord("part", Link.row("id"))));
  }

  // ---- cues (§23.15 D15) ----

  @Test
  void aCuesLinkIsCheckedLikeTheOthersAndRelativeDatesAreForCuesOnly() {
    var c = new ResourceCatalog();
    c.enterModule("inventory");
    c.add("/parts", TestPart.DEF, "inv.part", Set.of(Action.READ));
    c.cue(Cue.of("namedParts", Link.toList("part").where("name", Operator.IS_NULL, Link.value(false))));
    c.cue(Cue.of("lostParts", Link.toList("widget").where("name", Operator.EQUALS, Link.value("x"))));
    c.cue(Cue.of("badField", Link.toList("part").where("nope", Operator.EQUALS, Link.today())));
    c.drillDown(TestPart.DEF, TestPart.NOTE, Link.toList("part").where("code", Operator.EQUALS, Link.today()));
    c.freeze();

    assertEquals(List.of(
        "resource part field note: a relative date is for cues only (the client can't fill it in)",
        "cue lostParts: no resource widget",
        "cue badField: part.nope can't be filtered with EQUALS"), c.checkLinks());
    assertEquals(List.of("namedParts", "lostParts", "badField"),
        c.cues().stream().map(d -> d.cue().key()).toList());
    assertEquals("inventory", c.cues().iterator().next().module());
  }

  @Test
  void aCueCountsAListOfConstantsAndRelativeDatesOnceByKeyAndHasALabel() {
    // a list, with values the server can fill in: no row, no report parameter, no unless
    assertThrows(IllegalArgumentException.class, () -> Cue.of("a", Link.toRecord("part", Link.value(1))));
    assertThrows(IllegalArgumentException.class,
        () -> Cue.of("a", Link.toList("part").where("code", Operator.EQUALS, Link.row("code"))));
    assertThrows(IllegalArgumentException.class,
        () -> Cue.of("a", Link.toList("part").where("code", Operator.EQUALS, Link.param("code"))));
    assertThrows(IllegalArgumentException.class, () -> Cue.of("a", Link.toList("part").unless("isTotal")));
    assertThrows(IllegalArgumentException.class, () -> Cue.of("Not a key", Link.toList("part")));
    assertThrows(IllegalArgumentException.class, () -> new Link.Relative("yesterday"));

    var c = new ResourceCatalog();
    c.enterModule("inventory");
    c.cue(Cue.of("parts", Link.toList("part")));
    assertThrows(IllegalStateException.class, () -> c.cue(Cue.of("parts", Link.toList("part"))));
    c.freeze();
    assertTrue(c.missingLabels(Messages.empty()).contains("en: cue.parts"), c.missingLabels(Messages.empty())
        .toString());
  }

  @Test
  void relativeDatesComeFromTheCompanysToday() {
    var today = java.time.LocalDate.of(2026, 12, 5);
    assertEquals(today, ((Link.Relative) Link.today()).resolve(today));
    assertEquals(java.time.LocalDate.of(2026, 12, 1), ((Link.Relative) Link.startOfMonth()).resolve(today));
    assertEquals("{\"relative\":\"startOfMonth\"}", JSON.valueToTree(Link.startOfMonth().json()).toString());
  }
}
