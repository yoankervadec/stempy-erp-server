package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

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
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.events.EventBus;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged;

/**
 * The generic write routes (EntityEndpoints) on products and categories,
 * against the real schema: server-filled columns, validation, uniqueness and
 * same-company references, optimistic locking, soft delete, permissions and
 * the EntityChanged events.
 *
 * Tests that change rows create their own, so they don't depend on order.
 */
class ItemWriteRoutesMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PRODUCTS = "/masterdata/products";

  /** Every EntityChanged published, recorded by a test-only module. */
  private static final List<EntityChanged> EVENTS = new CopyOnWriteArrayList<>();

  private static MySqlTestStack stack;
  /** Each company's CAD and UN (the base profile's). */
  private static long cad, unit, otherCad, otherUnit;
  private static String editor; // U1: every masterdata permission in ACME (company 1)
  private static String reader; // U2: product read only, ACME
  private static String other; // U3: every masterdata permission in OTHER (company 2)

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    ERPModule recorder = new ERPModule() {
      @Override
      public String name() {
        return "test.recorder";
      }

      @Override
      public void registerEntities(EntityRegistry entityRegistry) {
      }

      @Override
      public void registerEventHandlers(EventBus eventBus, ServiceRegistry services) {
        eventBus.subscribe(EntityChanged.class, (uow, e) -> EVENTS.add(e));
      }
    };
    stack = MySqlTestStack.start(ItemWriteRoutesMySqlTest.class, AuthSettings.defaults(),
        ItemWriteRoutesMySqlTest::seed, List.of(recorder));
    for (String u : List.of("U1", "U2", "U3")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    editor = stack.login("U1", PASSWORD);
    reader = stack.login("U2", PASSWORD);
    other = stack.login("U3", PASSWORD);
    cad = stack.idOf("currencies", ACME, "CAD");
    unit = stack.idOf("units_of_measure", ACME, "UN");
    otherCad = stack.idOf("currencies", OTHER, "CAD");
    otherUnit = stack.idOf("units_of_measure", OTHER, "UN");
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static final long ACME = 2;
  private static final long OTHER = 3;
  private static final long U1 = 2;
  private static final long U2 = 3;
  private static final long U3 = 4;

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME").company(OTHER, "OTHER");
    seed.user(U1, "U1", "Editor", ACME).user(U2, "U2", "Reader", ACME).user(U3, "U3", "Other editor", OTHER);
    seed.member(U1, ACME).member(U2, ACME).member(U3, OTHER);
    seed.role(ACME, 10, "EDITOR", List.of("masterdata.product.read", "masterdata.product.create",
        "masterdata.product.update", "masterdata.product.delete", "masterdata.productCategory.read",
        "masterdata.productCategory.create", "masterdata.productCategory.update",
        "masterdata.productCategory.delete", "masterdata.product.field.cost.read"));
    seed.role(OTHER, 110, "EDITOR", List.of("masterdata.product.read", "masterdata.product.create",
        "masterdata.product.update", "masterdata.product.delete", "masterdata.productCategory.read",
        "masterdata.productCategory.create", "masterdata.productCategory.update",
        "masterdata.productCategory.delete", "masterdata.product.field.cost.read"));
    seed.role(ACME, 11, "READER", List.of("masterdata.product.read"));
    seed.assign(U1, ACME, 10).assign(U2, ACME, 11).assign(U3, OTHER, 110);
    seed.st().execute(
        """
            INSERT INTO product_categories (id, company_id, code, description, created_by, updated_by, deleted_at, version, is_enabled, created_at, updated_at) VALUES
              (1, 2, 'HW', 'Hardware', 2, 2, NULL, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (2, 3, 'HW-B', 'Other hardware', 4, 4, NULL, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (3, 2, 'OLD', 'Deleted category', 2, 2, CURRENT_TIMESTAMP, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.st().execute(
        """
            INSERT INTO products (id, company_id, product_no, name, unit_of_measure_id, sales_unit_id, price_unit_id, unit_amount, currency_id,
                                  product_category_id, created_by, updated_by, deleted_at, version, type, tax_category_code, costing_method, is_enabled, created_at, updated_at) VALUES
              (1, 2, 'P-001', 'Hex Bolt M8', 1, 1, 1, 0.2500, 1, 1, 2, 2, NULL, 0, 'INVENTORY', 'STANDARD', 'AVERAGE', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (2, 2, 'P-DEL', 'Deleted product', 1, 1, 1, 1.0000, 1, 1, 2, 2, CURRENT_TIMESTAMP, 0, 'INVENTORY', 'STANDARD', 'AVERAGE', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (3, 2, 'P-OLDCAT', 'In a deleted category', 1, 1, 1, 1.0000, 1, 3, 2, 2, NULL, 0, 'INVENTORY', 'STANDARD', 'AVERAGE', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.productsInBaseUnitAndCurrency(); // the 1s above are placeholders
  }

  // ---- helpers ----

  private static String json(Object body) throws Exception {
    return JsonMapperFactory.newObjectMapper().writeValueAsString(body);
  }

  /**
   * A valid new ACME product; {@code overrides} replace or add fields (null
   * removes one).
   */
  private static Map<String, Object> product(String productNo, Object... overrides) {
    Map<String, Object> body = new HashMap<>(Map.of("productNo", productNo, "name", "Washer",
        "unitOfMeasureId", unit, "unitAmount", "0.0500", "currencyId", cad, "productCategoryId", 1));
    for (int i = 0; i < overrides.length; i += 2) {
      if (overrides[i + 1] == null) {
        body.remove((String) overrides[i]);
      } else {
        body.put((String) overrides[i], overrides[i + 1]);
      }
    }
    return body;
  }

  private static HttpResponse<String> send(String method, String path, Object body, String token) throws Exception {
    return stack.send(method, path, body == null ? null : json(body), token);
  }

  private static JsonNode created(Map<String, Object> body) throws Exception {
    HttpResponse<String> r = send("POST", PRODUCTS, body, editor);
    assertEquals(201, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static Map<String, String> fieldErrors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    Map<String, String> out = new HashMap<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.put(e.get("field").asText(), e.get("code").asText()));
    return out;
  }

  private static void assertRejected(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    assertEquals(code, MySqlTestStack.json(r).get("code").asText());
  }

  private static List<EntityChanged> eventsFor(long id) {
    return EVENTS.stream().filter(e -> e.entity().equals("product") && e.id() == id).toList();
  }

  // ---- create ----

  @Test
  void createFillsTheServerColumnsAndReturnsTheRow() throws Exception {
    HttpResponse<String> r = send("POST", PRODUCTS, product("P-NEW"), editor);

    assertEquals(201, r.statusCode(), r.body());
    JsonNode row = MySqlTestStack.json(r);
    long id = row.get("id").asLong();
    assertEquals(PRODUCTS + "/" + id, r.headers().firstValue("Location").orElseThrow());
    assertEquals("P-NEW", row.get("productNo").asText());
    assertEquals("0.0500", row.get("unitAmount").asText());
    assertEquals(0, row.get("version").asLong());
    assertEquals(U1, row.get("createdBy").asLong());
    assertEquals(U1, row.get("updatedBy").asLong());
    assertEquals(row.get("createdAt"), row.get("updatedAt"));
    Instant.parse(row.get("createdAt").asText());
    assertTrue(row.get("isEnabled").asBoolean()); // database default
    assertFalse(row.has("companyId"));

    assertEquals(row, MySqlTestStack.json(send("GET", PRODUCTS + "/" + id, null, editor)));
    EntityChanged event = eventsFor(id).getFirst();
    assertTrue(event instanceof EntityChanged.Created);
    assertEquals(ACME, event.companyId());
    assertEquals(U1, event.userId());
  }

  @Test
  void createReportsEveryFieldProblemAtOnce() throws Exception {
    var errors = fieldErrors(send("POST", PRODUCTS,
        Map.of("productNo", "P-X", "unitAmount", "-1", "createdBy", 99, "companyId", 2), editor));

    assertEquals(Map.of(
        "name", "REQUIRED", "unitOfMeasureId", "REQUIRED", "currencyId", "REQUIRED",
        "productCategoryId", "REQUIRED",
        "unitAmount", "TOO_SMALL",
        "createdBy", "READ_ONLY",
        "companyId", "UNKNOWN_FIELD"), errors);
  }

  @Test
  void codesAreUniqueAmongTheCompanysLiveRows() throws Exception {
    assertEquals(Map.of("productNo", "ALREADY_EXISTS"), fieldErrors(send("POST", PRODUCTS, product("P-001"), editor)));
    // a soft-deleted product's number is free again (docs/ARCHITECTURE.md §35.5)
    HttpResponse<String> again = send("POST", PRODUCTS, product("P-DEL"), editor);
    assertEquals(201, again.statusCode(), again.body());

    // another company may use the same number
    HttpResponse<String> r = send("POST", PRODUCTS, product("P-001", "productCategoryId", 2, "currencyId", otherCad,
        "unitOfMeasureId", otherUnit), other);
    assertEquals(201, r.statusCode(), r.body());
  }

  @Test
  void referencesMustBeLiveRowsOfTheSameCompany() throws Exception {
    assertEquals(Map.of("productCategoryId", "INVALID_REFERENCE"), // OTHER's category
        fieldErrors(send("POST", PRODUCTS, product("P-REF1", "productCategoryId", 2), editor)));
    assertEquals(Map.of("productCategoryId", "INVALID_REFERENCE"), // soft-deleted
        fieldErrors(send("POST", PRODUCTS, product("P-REF2", "productCategoryId", 3), editor)));
    // OTHER's; the sales and price units left out take the stock unit, and are refused with it
    assertEquals(Map.of("currencyId", "INVALID_REFERENCE", "unitOfMeasureId", "INVALID_REFERENCE",
        "salesUnitId", "INVALID_REFERENCE", "priceUnitId", "INVALID_REFERENCE"),
        fieldErrors(send("POST", PRODUCTS, product("P-REF3", "currencyId", otherCad, "unitOfMeasureId", otherUnit), editor)));
    // an unknown one is refused too
    assertEquals(Map.of("currencyId", "INVALID_REFERENCE", "unitOfMeasureId", "INVALID_REFERENCE",
        "salesUnitId", "INVALID_REFERENCE", "priceUnitId", "INVALID_REFERENCE"),
        fieldErrors(send("POST", PRODUCTS, product("P-REF3", "currencyId", 999, "unitOfMeasureId", 999), editor)));
  }

  // ---- update ----

  @Test
  void updateChangesTheFieldsBumpsTheVersionAndStamps() throws Exception {
    long id = created(product("P-UPD")).get("id").asLong();

    HttpResponse<String> r = send("PATCH", PRODUCTS + "/" + id, Map.of("version", 0, "name", "Big washer"), editor);

    assertEquals(200, r.statusCode(), r.body());
    JsonNode row = MySqlTestStack.json(r);
    assertEquals("Big washer", row.get("name").asText());
    assertEquals(1, row.get("version").asLong());
    EntityChanged.Updated event = (EntityChanged.Updated) eventsFor(id).getLast();
    assertEquals(Set.of("name"), event.fields());
  }

  @Test
  void eventsCarryOldAndNewValuesOfWhatReallyChanged() throws Exception {
    JsonNode row = created(product("P-VAL", "unitAmount", "1.2500", "unitCost", "0.750000"));
    long id = row.get("id").asLong();

    EntityChanged.Created c = (EntityChanged.Created) eventsFor(id).getFirst();
    assertEquals(new EntityChanged.FieldChange(null, "P-VAL"), c.changes().get("productNo"));
    assertEquals(0, new BigDecimal("1.25").compareTo((BigDecimal) c.changes().get("unitAmount").newValue()));
    assertFalse(c.changes().containsKey("id")); // only what the client set

    // name really changes; unitCost is sent with another scale but the same value.
    HttpResponse<String> r = send("PATCH", PRODUCTS + "/" + id,
        Map.of("version", 0, "name", "Steel washer", "unitCost", "0.75"), editor);
    assertEquals(200, r.statusCode(), r.body());
    EntityChanged.Updated u = (EntityChanged.Updated) eventsFor(id).getLast();
    // a product is a document (§33.17): its event lists what really changed
    assertEquals(Set.of("name"), u.fields());
    assertEquals(Map.of("name", new EntityChanged.FieldChange("Washer", "Steel washer")), u.changes());

    // A PATCH that changes nothing still writes (version, updated_at) but carries
    // no changes.
    assertEquals(200, send("PATCH", PRODUCTS + "/" + id, Map.of("version", 1, "name", "Steel washer"), editor)
        .statusCode());
    assertEquals(Map.of(), eventsFor(id).getLast().changes());
  }

  @Test
  void aStaleVersionIs409() throws Exception {
    long id = created(product("P-STALE")).get("id").asLong();
    assertEquals(200, send("PATCH", PRODUCTS + "/" + id, Map.of("version", 0, "name", "First"), editor).statusCode());

    assertRejected(409, "VERSION_CONFLICT",
        send("PATCH", PRODUCTS + "/" + id, Map.of("version", 0, "name", "Second"), editor));
    assertEquals(Map.of("version", "REQUIRED"),
        fieldErrors(send("PATCH", PRODUCTS + "/" + id, Map.of("name", "No version"), editor)));
  }

  @Test
  void updateChecksUniquenessAgainstOtherRowsOnly() throws Exception {
    long id = created(product("P-UNQ")).get("id").asLong();

    assertEquals(Map.of("productNo", "ALREADY_EXISTS"),
        fieldErrors(send("PATCH", PRODUCTS + "/" + id, Map.of("version", 0, "productNo", "P-001"), editor)));
    assertEquals(200, // its own value is fine
        send("PATCH", PRODUCTS + "/" + id, Map.of("version", 0, "productNo", "P-UNQ"), editor).statusCode());
  }

  @Test
  void anotherCompanysRowIsNotFound() throws Exception {
    assertRejected(404, "NOT_FOUND", send("PATCH", PRODUCTS + "/1", Map.of("version", 0, "name", "x"), other));
    assertRejected(404, "NOT_FOUND", send("GET", PRODUCTS + "/1", null, other));
    assertRejected(404, "NOT_FOUND", send("DELETE", PRODUCTS + "/1?version=0", null, other));
    assertRejected(404, "NOT_FOUND", send("GET", PRODUCTS + "/abc", null, editor));
  }

  // ---- delete ----

  @Test
  void deleteIsSoftAndVersionGuarded() throws Exception {
    long id = created(product("P-DELME")).get("id").asLong();
    String one = PRODUCTS + "/" + id;

    assertEquals(Map.of("version", "REQUIRED"), fieldErrors(send("DELETE", one, null, editor)));
    assertRejected(409, "VERSION_CONFLICT", send("DELETE", one + "?version=7", null, editor));
    assertEquals(204, send("DELETE", one + "?version=0", null, editor).statusCode());

    assertRejected(404, "NOT_FOUND", send("GET", one, null, editor));
    assertRejected(404, "NOT_FOUND", send("DELETE", one + "?version=1", null, editor));
    assertTrue(eventsFor(id).getLast() instanceof EntityChanged.Deleted);
    // the row still exists, soft-deleted, and its number is free again (docs/ARCHITECTURE.md
    // §35.5)
    assertEquals(201, send("POST", PRODUCTS, product("P-DELME"), editor).statusCode());
  }

  // ---- permissions ----

  @Test
  void eachActionNeedsItsOwnPermission() throws Exception {
    assertEquals(200, send("GET", PRODUCTS + "/1", null, reader).statusCode());
    assertRejected(403, "PERMISSION_DENIED", send("POST", PRODUCTS, product("P-RO"), reader));
    assertRejected(403, "PERMISSION_DENIED",
        send("PATCH", PRODUCTS + "/1", Map.of("version", 0, "name", "x"), reader));
    assertRejected(403, "PERMISSION_DENIED", send("DELETE", PRODUCTS + "/1?version=0", null, reader));
  }

  // ---- the second entity, same routes ----

  @Test
  void categoriesGetTheSameRoutes() throws Exception {
    HttpResponse<String> r = send("POST", "/masterdata/product-categories",
        Map.of("code", "EL", "description", "Electrical"), editor);
    assertEquals(201, r.statusCode(), r.body());
    assertEquals(Map.of("code", "ALREADY_EXISTS"), fieldErrors(send("POST", "/masterdata/product-categories",
        Map.of("code", "HW", "description", "Duplicate"), editor)));
  }

  // ---- GET /meta (docs/ARCHITECTURE.md §23.6) ----

  private static JsonNode metaResource(String token, String key) throws Exception {
    HttpResponse<String> r = send("GET", "/meta", null, token);
    assertEquals(200, r.statusCode(), r.body());
    for (JsonNode resource : MySqlTestStack.json(r).get("resources")) {
      if (resource.get("key").asText().equals(key)) {
        return resource;
      }
    }
    return null;
  }

  private static JsonNode metaField(JsonNode resource, String name) {
    for (JsonNode f : resource.get("fields")) {
      if (f.get("name").asText().equals(name)) {
        return f;
      }
    }
    return null;
  }

  @Test
  void metaDescribesProductsForTheEditor() throws Exception {
    JsonNode products = metaResource(editor, "product");

    assertEquals("masterdata.items", products.get("module").asText());
    assertEquals(PRODUCTS, products.get("path").asText());
    assertEquals("{\"read\":true,\"create\":true,\"update\":true,\"delete\":true,\"history\":false,\"print\":false}",
        products.get("can").toString());
    JsonNode category = metaField(products, "productCategoryId");
    assertEquals("reference", category.get("type").asText());
    assertEquals("productCategory", category.get("ref").asText());
    assertTrue(metaField(products, "productNo").get("unique").asBoolean());
    assertTrue(metaResource(editor, "productCategory") != null);
    // the hints Product declares
    assertEquals("productNo", products.get("title").asText());
    assertEquals("name", products.get("subtitle").asText());
    assertEquals("[\"productNo\",\"name\",\"type\",\"productCategoryId\",\"unitAmount\",\"isEnabled\"]",
        products.get("listColumns").toString());
    JsonNode amount = metaField(products, "unitAmount");
    assertEquals(4, amount.get("scale").asInt());
    assertEquals("money", amount.get("format").asText());
    assertEquals("currencyId", amount.get("currencyField").asText());
    assertTrue(products.get("searchable").asBoolean());
    // GL is installed, but the editor holds no GL permission
    assertEquals(null, metaResource(editor, "glAccount"));
  }

  @Test
  void metaShowsTheReaderAReadOnlyProductWithoutCategories() throws Exception {
    JsonNode products = metaResource(reader, "product");

    assertFalse(products.get("can").get("create").asBoolean());
    assertFalse(metaField(products, "name").get("writable").get("update").asBoolean());
    // the reader can't read categories: a plain id, not a picker
    assertEquals("integer", metaField(products, "productCategoryId").get("type").asText());
    assertEquals(null, metaResource(reader, "productCategory"));
  }

  @Test
  void anAmountWithMoreDecimalsThanTheColumnIsRefused() throws Exception {
    // unit_amount is DECIMAL(19, 4): MySQL would round 0.12345 silently
    assertEquals(Map.of("unitAmount", "TOO_MANY_DECIMALS"),
        fieldErrors(send("POST", PRODUCTS, product("P-DEC", "unitAmount", "0.12345"), editor)));
  }

  // ---- lists: _refs, search, hasMore (docs/ARCHITECTURE.md §23.10) ----

  private static JsonNode query(String body, String token) throws Exception {
    HttpResponse<String> r = stack.send("QUERY", PRODUCTS, body, token);
    assertEquals(200, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static JsonNode only(String productNo, String token) throws Exception {
    JsonNode data = query("{\"where\":{\"field\":\"productNo\",\"op\":\"equals\",\"value\":\"" + productNo
        + "\"}}", token).get("data");
    assertEquals(1, data.size(), data.toString());
    return data.get(0);
  }

  @Test
  void listsNameTheRecordsTheirRowsPointAt() throws Exception {
    JsonNode refs = only("P-001", editor).get("_refs");

    assertEquals("{\"productCategoryId\":{\"id\":1,\"title\":\"HW\",\"subtitle\":\"Hardware\"}}",
        refs.toString());
  }

  @Test
  void aDeletedReferenceIsStillNamedAndMarked() throws Exception {
    JsonNode ref = only("P-OLDCAT", editor).get("_refs").get("productCategoryId");

    assertEquals("OLD", ref.get("title").asText());
    assertTrue(ref.get("deleted").asBoolean());
  }

  @Test
  void referencesTheCallerCannotReadAreNotNamed() throws Exception {
    // the reader may read products, not categories
    assertFalse(only("P-001", reader).has("_refs"));
  }

  @Test
  void oneRecordAndWriteAnswersNameTheirReferencesToo() throws Exception {
    JsonNode one = MySqlTestStack.json(send("GET", PRODUCTS + "/1", null, editor));
    JsonNode created = MySqlTestStack.json(send("POST", PRODUCTS, product("P-REF"), editor));

    assertEquals("HW", one.get("_refs").get("productCategoryId").get("title").asText());
    assertEquals("HW", created.get("_refs").get("productCategoryId").get("title").asText());
  }

  @Test
  void searchLooksAtTheNumberStartAndAnywhereInTheName() throws Exception {
    send("POST", PRODUCTS, product("P-SRCH-1", "name", "Sprocket wheel"), editor);
    send("POST", PRODUCTS, product("P-SRCH-2", "name", "Big sprocket"), editor);

    assertEquals(2, query("{\"search\":\"p-srch\"}", editor).get("data").size());
    assertEquals(2, query("{\"search\":\"SPROCKET\"}", editor).get("data").size());
    assertEquals("P-SRCH-1", query("{\"search\":\"wheel\"}", editor).get("data").get(0).get("productNo").asText());
    // the number must start with it
    assertEquals(0, query("{\"search\":\"SRCH\"}", editor).get("data").size());
  }

  @Test
  void aPageSaysWhetherAnotherFollows() throws Exception {
    send("POST", PRODUCTS, product("P-PAGE-1"), editor);
    send("POST", PRODUCTS, product("P-PAGE-2"), editor);

    JsonNode first = query("{\"search\":\"P-PAGE\",\"page\":{\"limit\":1}}", editor);
    JsonNode last = query("{\"search\":\"P-PAGE\",\"page\":{\"limit\":1,\"offset\":1}}", editor);

    assertEquals(1, first.get("data").size());
    assertTrue(first.get("page").get("hasMore").asBoolean());
    assertEquals(1, last.get("data").size());
    assertFalse(last.get("page").get("hasMore").asBoolean());
  }

  // ---- one record: _meta, GET /new, a version conflict (docs/ARCHITECTURE.md
  // §23.9) ----

  @Test
  void aProductHasAnEnabledTaxCategoryStandardUnlessSaid() throws Exception {
    JsonNode standard = created(product("P-TAX1"));
    JsonNode zeroRated = created(product("P-TAX2", "taxCategoryCode", "ZERO_RATED"));
    JsonNode blank = MySqlTestStack.json(send("GET", PRODUCTS + "/new", null, editor));

    assertEquals("STANDARD", standard.get("taxCategoryCode").asText()); // the database default
    assertEquals("ZERO_RATED", zeroRated.get("taxCategoryCode").asText());
    assertEquals("STANDARD", blank.get("taxCategoryCode").asText());
    assertEquals(Map.of("taxCategoryCode", "UNKNOWN_TAX_CATEGORY"),
        fieldErrors(send("POST", PRODUCTS, product("P-TAX3", "taxCategoryCode", "LUXURY"), editor)));
    assertEquals(Map.of("taxCategoryCode", "UNKNOWN_TAX_CATEGORY"), fieldErrors(send("PATCH",
        PRODUCTS + "/" + standard.get("id").asLong(), Map.of("version", 0, "taxCategoryCode", "LUXURY"), editor)));
    JsonNode exempt = MySqlTestStack.json(send("PATCH", PRODUCTS + "/" + standard.get("id").asLong(),
        Map.of("version", 0, "taxCategoryCode", "EXEMPT"), editor));
    assertEquals("EXEMPT", exempt.get("taxCategoryCode").asText());
  }

  @Test
  void aProductIsAnAverageCostedInventoryItemUnlessSaid() throws Exception {
    JsonNode stocked = created(product("P-INV1"));
    assertEquals("INVENTORY", stocked.get("type").asText()); // the database defaults
    assertEquals("AVERAGE", stocked.get("costingMethod").asText());
    assertTrue(stocked.get("unitCost").isNull());
    JsonNode blank = MySqlTestStack.json(send("GET", PRODUCTS + "/new", null, editor));
    assertEquals("INVENTORY", blank.get("type").asText());

    JsonNode service = created(product("P-INV2", "type", "SERVICE", "unitCost", "0.012345"));
    assertEquals("SERVICE", service.get("type").asText());
    assertEquals(0,
        new java.math.BigDecimal("0.012345").compareTo(new java.math.BigDecimal(service.get("unitCost").asText())));
    assertTrue(service.path("leadTimeDays").isMissingNode()); // per site (inventory.productSite), not per product

    assertEquals(Map.of("type", "INVALID_VALUE", "costingMethod", "INVALID_VALUE", "unitCost", "TOO_SMALL"),
        fieldErrors(send("POST", PRODUCTS, product("P-INV3", "type", "KIT", "costingMethod", "FIFO",
            "unitCost", "-1"), editor)));
    assertEquals(Map.of("unitCost", "TOO_MANY_DECIMALS"),
        fieldErrors(send("POST", PRODUCTS, product("P-INV4", "unitCost", "0.0000001"), editor)));
  }

  @Test
  void aNewProductStartsInTheCompanysCurrency() throws Exception {
    HttpResponse<String> r = send("GET", PRODUCTS + "/new", null, editor);
    assertEquals(200, r.statusCode(), r.body());
    JsonNode blank = MySqlTestStack.json(r);

    // ACME's base currency is CAD
    assertEquals(cad, blank.get("currencyId").asLong());
    assertTrue(blank.get("isEnabled").asBoolean());
    assertTrue(blank.get("productNo").isNull());
    assertTrue(blank.get("_meta").get("new").asBoolean());
    assertRejected(403, "PERMISSION_DENIED", send("GET", PRODUCTS + "/new", null, reader));
  }

  @Test
  void aProductSaysWhatTheCallerMayDoWithIt() throws Exception {
    JsonNode editorMeta = MySqlTestStack.json(send("GET", PRODUCTS + "/1", null, editor)).get("_meta");
    JsonNode readerMeta = MySqlTestStack.json(send("GET", PRODUCTS + "/1", null, reader)).get("_meta");

    assertEquals("{\"update\":true,\"delete\":true,\"print\":false}", editorMeta.get("can").toString());
    assertEquals("{\"update\":false,\"delete\":false,\"print\":false}", readerMeta.get("can").toString());
    assertEquals("[\"priceUnitId\"]", editorMeta.get("locked").toString()); // its prices are in it (§33.17)
    assertEquals("[]", editorMeta.get("actions").toString());
  }

  @Test
  void aStaleChangeShowsTheProductAsItIsNow() throws Exception {
    long id = MySqlTestStack.json(send("POST", PRODUCTS, product("P-CONFLICT"), editor)).get("id").asLong();
    assertEquals(200, send("PATCH", PRODUCTS + "/" + id, Map.of("version", 0, "name", "Renamed"), editor)
        .statusCode());

    HttpResponse<String> stale = send("PATCH", PRODUCTS + "/" + id, Map.of("version", 0, "name", "Mine"), editor);
    HttpResponse<String> staleDelete = send("DELETE", PRODUCTS + "/" + id + "?version=0", null, editor);

    assertRejected(409, "VERSION_CONFLICT", stale);
    JsonNode current = MySqlTestStack.json(stale).get("current");
    assertEquals("Renamed", current.get("name").asText());
    assertEquals(1, current.get("version").asInt());
    assertEquals("HW", current.get("_refs").get("productCategoryId").get("title").asText());
    assertEquals("Renamed", MySqlTestStack.json(staleDelete).get("current").get("name").asText());
  }

  // ---- layouts (docs/ARCHITECTURE.md §23.7) ----

  @Test
  void productsAndCategoriesHaveTheirDeclaredLayouts() throws Exception {
    JsonNode product = metaResource(editor, "product");
    JsonNode category = metaResource(editor, "productCategory");

    JsonNode sections = product.get("layout").get("sections");
    assertEquals("Général", sections.get(0).get("label").asText());
    assertEquals("Prix", sections.get(1).get("label").asText());
    assertEquals("[\"unitAmount\",\"currencyId\",\"priceUnitId\",\"taxCategoryCode\"]",
        sections.get(1).get("fields").toString());
    assertEquals("Unités", sections.get(2).get("label").asText());
    assertEquals("[\"unitOfMeasureId\",\"salesUnitId\"]", sections.get(2).get("fields").toString());
    // a category's page lists its products: QUERY /masterdata/products where
    // productCategoryId = its id
    JsonNode products = category.get("layout").get("collections").get(0);
    assertEquals("Produits", products.get("label").asText());
    assertEquals("{\"resource\":\"product\",\"field\":\"productCategoryId\"}", products.get("source").toString());
  }
}
