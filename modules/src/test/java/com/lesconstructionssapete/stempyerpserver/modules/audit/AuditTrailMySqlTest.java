package com.lesconstructionssapete.stempyerpserver.modules.audit;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditRecord;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;

/**
 * The audit trail of generic writes, end to end: products created, changed
 * and deleted over HTTP, and what audit_log holds afterwards. Also that an
 * entry exists if and only if its write committed.
 */
class AuditTrailMySqlTest {

  private static final String PASSWORD = "correct horse battery";
  private static final String PRODUCTS = "/masterdata/products";

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static AuditLog audit;
  private static String editor; // U1, every product permission in ACME
  private static String reader; // U2, product read only (no audit.history.read)
  private static String otherAuditor; // U3, every product permission and audit.history.read, in OTHER

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(AuditTrailMySqlTest.class, AuthSettings.defaults(), AuditTrailMySqlTest::seed);
    uow = new UnitOfWorkFactory(stack.dataSource());
    audit = stack.services().get(AuditLog.class);
    for (String u : List.of("U1", "U2", "U3")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    editor = stack.login("U1", PASSWORD);
    reader = stack.login("U2", PASSWORD);
    otherAuditor = stack.login("U3", PASSWORD);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2, OTHER = 3;
  private static final long U1 = 2, U2 = 3, U3 = 4;

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME").company(OTHER, "OTHER");
    seed.user(U1, "U1", "Jane Editor", ACME).user(U2, "U2", "Reader", ACME).user(U3, "U3", "Other auditor", OTHER);
    seed.member(U1, ACME).member(U2, ACME).member(U3, OTHER);
    seed.role(ACME, 10, "EDITOR", List.of("masterdata.product.read", "masterdata.product.create",
        "masterdata.product.update", "masterdata.product.delete", "audit.history.read",
        "masterdata.product.field.cost.read"));
    seed.role(OTHER, 110, "EDITOR", List.of("masterdata.product.read", "masterdata.product.create",
        "masterdata.product.update", "masterdata.product.delete", "audit.history.read",
        "masterdata.product.field.cost.read"));
    seed.role(ACME, 11, "READER", List.of("masterdata.product.read"));
    seed.assign(U1, ACME, 10).assign(U2, ACME, 11).assign(U3, OTHER, 110);
    seed.insert("product_categories", "id", 1, "company_id", ACME, "code", "HW", "description", "Hardware");
    seed.insert("products", "id", 1, "company_id", ACME, "product_no", "P-001", "name", "Hex Bolt M8",
        "unit_of_measure_id", 1, "sales_unit_id", 1, "price_unit_id", 1,
        "unit_amount", "0.2500", "currency_id", 1, "product_category_id", 1, "type",
        "INVENTORY", "tax_category_code", "STANDARD", "costing_method", "AVERAGE");
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, Map<String, Object> body, String token)
      throws Exception {
    return stack.send(method, path,
        body == null ? null : JsonMapperFactory.newObjectMapper().writeValueAsString(body), token);
  }

  private static long create(String productNo) throws Exception {
    Map<String, Object> body = new HashMap<>(Map.of("productNo", productNo, "name", "Washer", "unitOfMeasureId",
        stack.idOf("units_of_measure", ACME, "UN"), "unitAmount", "0.0500", "currencyId",
        stack.idOf("currencies", ACME, "CAD"), "productCategoryId", 1, "unitCost", "0.030000"));
    HttpResponse<String> r = send("POST", PRODUCTS, body, editor);
    assertEquals(201, r.statusCode(), r.body());
    return MySqlTestStack.json(r).get("id").asLong();
  }

  /** Newest first. */
  private static List<AuditRecord> history(long productId) {
    return uow.executeReadOnly(u -> audit.history(u, "product", productId, ACME, 100, 0));
  }

  private static List<String> actions(long productId) {
    return history(productId).stream().map(AuditRecord::action).toList();
  }

  // ---- what is recorded ----

  @Test
  void createUpdateAndDeleteAreRecordedWithWhoWhenAndValues() throws Exception {
    long id = create("P-AUD");

    AuditRecord created = history(id).getFirst();
    assertEquals("CREATED", created.action());
    assertEquals(ACME, created.companyId());
    assertEquals(U1, created.userId());
    assertFalse(created.requestId() == null || created.requestId().isBlank());
    JsonNode productNo = created.changes().get("productNo");
    assertTrue(productNo.get("old").isNull());
    assertEquals("P-AUD", productNo.get("new").asText());
    assertEquals("0.0500", created.changes().get("unitAmount").get("new").asText()); // decimals as strings

    // Only what really changed: unitCost is resent with another scale (the price is
    // no longer patched, §32.1).
    assertEquals(200, send("PATCH", PRODUCTS + "/" + id,
        Map.of("version", 0, "name", "Steel washer", "unitCost", "0.03"), editor).statusCode());
    AuditRecord updated = history(id).getFirst();
    assertEquals("UPDATED", updated.action());
    assertEquals(List.of("name"), iterable(updated.changes().fieldNames()));
    assertEquals("Washer", updated.changes().get("name").get("old").asText());
    assertEquals("Steel washer", updated.changes().get("name").get("new").asText());
    assertTrue(!updated.occurredAt().isBefore(created.occurredAt()));

    // A PATCH that changes nothing leaves no entry.
    assertEquals(200, send("PATCH", PRODUCTS + "/" + id, Map.of("version", 1, "name", "Steel washer"), editor)
        .statusCode());
    assertEquals(List.of("UPDATED", "CREATED"), actions(id));

    assertEquals(204, send("DELETE", PRODUCTS + "/" + id + "?version=2", null, editor).statusCode());
    AuditRecord deleted = history(id).getFirst();
    assertEquals("DELETED", deleted.action());
    assertEquals(0, deleted.changes().size());
    assertEquals(List.of("DELETED", "UPDATED", "CREATED"), actions(id));
  }

  // ---- an entry if and only if the write committed ----

  @Test
  void rejectedWritesLeaveNoEntry() throws Exception {
    assertEquals(409, send("PATCH", PRODUCTS + "/1", Map.of("version", 7, "name", "Stale"), editor).statusCode());
    assertEquals(422, send("PATCH", PRODUCTS + "/1", Map.of("version", 0, "unitAmount", "abc"), editor).statusCode());
    assertEquals(403, send("PATCH", PRODUCTS + "/1", Map.of("version", 0, "name", "Nope"), reader).statusCode());
    assertEquals(List.of(), history(1));
  }

  @Test
  void aWriteFailsIfItsEntryCannotBeWritten() throws Exception {
    long id = create("P-NOAUDIT");
    uow.run(u -> Jdbc.update(u, "RENAME TABLE audit_log TO audit_log_off"));
    try {
      HttpResponse<String> r = send("PATCH", PRODUCTS + "/" + id, Map.of("version", 0, "name", "Unaudited"), editor);
      assertEquals(500, r.statusCode(), r.body());
    } finally {
      uow.run(u -> Jdbc.update(u, "RENAME TABLE audit_log_off TO audit_log"));
    }
    JsonNode row = MySqlTestStack.json(send("GET", PRODUCTS + "/" + id, null, editor));
    assertEquals("Washer", row.get("name").asText()); // the change rolled back with its entry
    assertEquals(0, row.get("version").asLong());
    assertEquals(List.of("CREATED"), actions(id));
  }

  // ---- the history API ----

  private static JsonNode historyOf(long id, String query, String token) throws Exception {
    HttpResponse<String> r = send("GET", PRODUCTS + "/" + id + "/history" + query, null, token);
    assertEquals(200, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  @Test
  void theHistoryShowsWhoChangedWhatNewestFirst() throws Exception {
    long id = create("P-HIST");
    assertEquals(200, send("PATCH", PRODUCTS + "/" + id, Map.of("version", 0, "name", "Big washer"), editor)
        .statusCode());

    JsonNode body = historyOf(id, "", editor);
    JsonNode items = body.get("data");
    assertEquals(2, items.size());
    JsonNode latest = items.get(0);
    assertEquals("UPDATED", latest.get("action").asText());
    assertEquals("Washer", latest.get("changes").get("name").get("old").asText());
    assertEquals("Big washer", latest.get("changes").get("name").get("new").asText());
    assertEquals(U1, latest.get("user").get("id").asLong());
    assertEquals("U1", latest.get("user").get("userNo").asText());
    assertEquals("Jane Editor", latest.get("user").get("name").asText());
    Instant.parse(latest.get("occurredAt").asText());
    assertEquals("CREATED", items.get(1).get("action").asText());
    assertEquals(50, body.get("page").get("limit").asInt());

    // Paging.
    JsonNode second = historyOf(id, "?limit=1&offset=1", editor).get("data");
    assertEquals(1, second.size());
    assertEquals("CREATED", second.get(0).get("action").asText());
    assertEquals(400, send("GET", PRODUCTS + "/" + id + "/history?limit=0", null, editor).statusCode());
  }

  @Test
  void theHistoryNeedsTheReadPermissionAndAuditRead() throws Exception {
    long id = create("P-PERM");
    assertEquals(403, send("GET", PRODUCTS + "/" + id + "/history", null, reader).statusCode()); // no
                                                                                                 // audit.history.read
    assertEquals(401, send("GET", PRODUCTS + "/" + id + "/history", null, null).statusCode());
  }

  @Test
  void anotherCompanySeesNoneOfIt() throws Exception {
    long id = create("P-MINE");
    assertEquals(0, historyOf(id, "", otherAuditor).get("data").size());
  }

  @Test
  void aDeletedRecordKeepsItsHistory() throws Exception {
    long id = create("P-GONE");
    assertEquals(204, send("DELETE", PRODUCTS + "/" + id + "?version=0", null, editor).statusCode());
    assertEquals(404, send("GET", PRODUCTS + "/" + id, null, editor).statusCode());
    JsonNode items = historyOf(id, "", editor).get("data");
    assertEquals(List.of("DELETED", "CREATED"), List.of(items.get(0).get("action").asText(),
        items.get(1).get("action").asText()));
  }

  private static List<String> iterable(Iterator<String> it) {
    List<String> out = new ArrayList<>();
    it.forEachRemaining(out::add);
    return out;
  }
}
