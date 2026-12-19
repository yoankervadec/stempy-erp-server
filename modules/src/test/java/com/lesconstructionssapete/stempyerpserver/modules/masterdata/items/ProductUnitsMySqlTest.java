package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductUnits;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.UnitInfo;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.shared.UnitConversion;

/**
 * Units with conversions, step 6a (docs/ARCHITECTURE.md §33.17) over HTTP,
 * against the real schema: a unit's decimals; a product saved with its units
 * in one request and priced in one of them; the sales and price units and
 * the rules on them; barcodes in a unit; the lookup's unit; what ItemsApi
 * gives the modules that count a product in its units.
 *
 * ACME (CAD), category LUMBER. Lumber is stocked by the piece (UN, whole),
 * sold and priced by the board foot (FBM, 2 decimals) or the linear foot
 * (LF), and by the bundle (BDL, whole). U1 administrates.
 */
class ProductUnitsMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PRODUCTS = "/masterdata/products";
  private static final String UNITS = "/masterdata/units-of-measure";

  private static MySqlTestStack stack;
  private static String admin;
  private static long category;
  private static long cad;
  private static long un;
  private static long kg;
  private static long fbm;
  private static long lf;
  private static long bdl;
  private static int products;

  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2;
  private static final long U1 = 2;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(ProductUnitsMySqlTest.class, AuthSettings.defaults(), ProductUnitsMySqlTest::seed);
    stack.users().setPassword("U1", PASSWORD.toCharArray());
    admin = stack.login("U1", PASSWORD);
    category = ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\":\"LUMBER\",\"description\":\"Lumber\"}")).get("id").asLong();
    cad = stack.idOf("currencies", ACME, "CAD");
    un = stack.idOf("units_of_measure", ACME, "UN");
    kg = stack.idOf("units_of_measure", ACME, "KG");
    fbm = unit("FBM", "Board foot", 2);
    lf = unit("LF", "Linear foot", 2);
    bdl = unit("BDL", "Bundle", 0);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME");
    seed.user(U1, "U1", "Admin", ACME).member(U1, ACME).administrator(U1, ACME);
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, String body) throws Exception {
    return stack.send(method, path, body, admin);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static Map<String, String> fieldErrors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    Map<String, String> out = new TreeMap<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.put(e.get("field").asText(), e.get("code").asText()));
    return out;
  }

  private static long unit(String code, String description, int decimals) throws Exception {
    return ok(201, send("POST", UNITS, """
        {"code": "%s", "description": "%s", "decimals": %d}""".formatted(code, description, decimals)))
        .get("id").asLong();
  }

  /** A product stocked in UN, with {@code extra} fields (and its "units") added to the body. */
  private static HttpResponse<String> create(String extra) throws Exception {
    products++;
    return send("POST", PRODUCTS, """
        {"productNo": "L-%d", "name": "Lumber %d", "unitAmount": "0.85", "currencyId": %d, "unitOfMeasureId": %d,
         "productCategoryId": %d%s}""".formatted(products, products, cad, un, category,
        extra == null ? "" : ", " + extra));
  }

  /** A 2x4x8: 16 FBM = 3 UN and 8 LF = 1 UN, sellable; a bundle of 294 pieces, not sellable; priced per FBM. */
  private static JsonNode twoByFour() throws Exception {
    return ok(201, create("""
        "priceUnitId": %d, "units": [
          {"unitOfMeasureId": %d, "unitQuantity": "16", "stockQuantity": "3"},
          {"unitOfMeasureId": %d, "unitQuantity": "8", "stockQuantity": "1"},
          {"unitOfMeasureId": %d, "unitQuantity": "1", "stockQuantity": "294", "isSellable": false}]"""
        .formatted(fbm, fbm, lf, bdl)));
  }

  private static JsonNode get(long id) throws Exception {
    return ok(200, send("GET", PRODUCTS + "/" + id, null));
  }

  /** The product's unit rows: unitOfMeasureId -> "unitQuantity=stockQuantity sellable/purchasable". */
  private static Map<Long, String> rows(JsonNode product) {
    Map<Long, String> out = new TreeMap<>();
    product.get("units").forEach(u -> out.put(u.get("unitOfMeasureId").asLong(),
        new BigDecimal(u.get("unitQuantity").asText()).stripTrailingZeros().toPlainString() + "="
            + new BigDecimal(u.get("stockQuantity").asText()).stripTrailingZeros().toPlainString() + " "
            + u.get("isSellable").asBoolean() + "/" + u.get("isPurchasable").asBoolean()));
    return out;
  }

  private static long rowId(JsonNode product, long unitId) {
    for (JsonNode u : product.get("units")) {
      if (u.get("unitOfMeasureId").asLong() == unitId) {
        return u.get("id").asLong();
      }
    }
    throw new AssertionError("no row of unit " + unitId);
  }

  private static HttpResponse<String> patch(JsonNode product, String fields) throws Exception {
    return send("PATCH", PRODUCTS + "/" + product.get("id").asLong(), "{\"version\": %d, %s}".formatted(
        product.get("version").asLong(), fields));
  }

  private static ProductUnits units(long productId) {
    return stack.uowFactory().executeReadOnly(uow -> stack.services().get(ItemsApi.class)
        .units(uow, ACME, List.of(productId)).get(productId));
  }

  // ---- units of measure ----

  @Test
  void aUnitsDecimalsAreZeroToFourAndZeroWhenLeftOut() throws Exception {
    JsonNode m = ok(201, send("POST", UNITS, "{\"code\": \"PAIL\", \"description\": \"Pail\"}"));
    assertEquals(0, m.get("decimals").asInt());
    assertEquals(Map.of("decimals", "TOO_LARGE"), fieldErrors(send("POST", UNITS,
        "{\"code\": \"DRUM\", \"description\": \"Drum\", \"decimals\": 5}")));
    // the base profile's: whole units, kilograms to the gram
    assertEquals(0, ok(200, send("GET", UNITS + "/" + un, null)).get("decimals").asInt());
    assertEquals(3, ok(200, send("GET", UNITS + "/" + kg, null)).get("decimals").asInt());
  }

  // ---- a product and its units ----

  @Test
  void aProductIsSavedWithItsUnitsAndPricedInOneOfThem() throws Exception {
    JsonNode p = twoByFour();
    assertEquals(un, p.get("unitOfMeasureId").asLong());
    assertEquals(un, p.get("salesUnitId").asLong()); // left out: the stock unit
    assertEquals(fbm, p.get("priceUnitId").asLong());
    assertEquals(Map.of(fbm, "16=3 true/true", lf, "8=1 true/true", bdl, "1=294 false/true"), rows(p));
    assertEquals(List.of("priceUnitId"), List.of(p.get("_meta").get("locked").get(0).asText()));

    // what any module's lines read: a piece at 0.85 / FBM is 0.85 x 16 / 3 = 4.53; a linear foot, an eighth of a
    // piece, 0.85 x 16 / (3 x 8) = 0.5667
    ProductUnits u = units(p.get("id").asLong());
    assertEquals(List.of(un, fbm, lf, bdl), u.units().stream().map(UnitInfo::unitOfMeasureId).toList());
    assertEquals(UnitConversion.ONE, u.stock().conversion());
    assertEquals(fbm, u.price().unitOfMeasureId());
    assertEquals(un, u.sales().unitOfMeasureId());
    assertEquals(new BigDecimal("4.53"), u.priceIn(u.stock(), new BigDecimal("0.85")));
    assertEquals(new BigDecimal("0.85"), u.priceIn(u.price(), new BigDecimal("0.85")));
    assertEquals(new BigDecimal("0.57"), u.priceIn(u.unit(lf).orElseThrow(), new BigDecimal("0.85")));
    assertEquals(new BigDecimal("294.0000"), u.unit(bdl).orElseThrow().conversion().toStock(BigDecimal.ONE));
    assertFalse(u.unit(bdl).orElseThrow().isSellable());
    assertTrue(u.stock().fits(new BigDecimal("3")));
    assertFalse(u.stock().fits(new BigDecimal("8.33")));
    assertTrue(u.unit(fbm).orElseThrow().fits(new BigDecimal("8.33")));

    // ItemsApi.products gives the two defaults too
    ItemsApi.ProductInfo info = stack.uowFactory().executeReadOnly(uow -> stack.services().get(ItemsApi.class)
        .products(uow, ACME, List.of(p.get("id").asLong())).get(p.get("id").asLong()));
    assertEquals(un, info.salesUnitId());
    assertEquals(fbm, info.priceUnitId());
  }

  @Test
  void aProductWithoutUnitsIsSoldAndPricedInItsStockUnit() throws Exception {
    JsonNode p = ok(201, create(null));
    assertEquals(un, p.get("salesUnitId").asLong());
    assertEquals(un, p.get("priceUnitId").asLong());
    assertEquals(0, p.get("units").size());
    ProductUnits u = units(p.get("id").asLong());
    assertEquals(1, u.units().size());
    assertEquals(new BigDecimal("0.85"), u.priceIn(u.sales(), new BigDecimal("0.85")));
  }

  @Test
  void theUnitsAreCheckedTogether() throws Exception {
    // the stock unit has no row; a unit once; both quantities above zero
    assertEquals(Map.of("units[0].unitOfMeasureId", "STOCK_UNIT", "units[2].unitOfMeasureId", "DUPLICATE_UNIT",
        "units[3].stockQuantity", "TOO_SMALL"), fieldErrors(create("""
            "units": [{"unitOfMeasureId": %d, "unitQuantity": "1", "stockQuantity": "1"},
                      {"unitOfMeasureId": %d, "unitQuantity": "16", "stockQuantity": "3"},
                      {"unitOfMeasureId": %d, "unitQuantity": "12", "stockQuantity": "1"},
                      {"unitOfMeasureId": %d, "unitQuantity": "1", "stockQuantity": "0"}]"""
            .formatted(un, fbm, fbm, lf))));
    // the defaults are units of the product, the sales unit a sellable one
    assertEquals(Map.of("salesUnitId", "NOT_A_PRODUCT_UNIT", "priceUnitId", "NOT_A_PRODUCT_UNIT"),
        fieldErrors(create("\"salesUnitId\": %d, \"priceUnitId\": %d".formatted(kg, kg))));
    assertEquals(Map.of("salesUnitId", "NOT_SELLABLE"), fieldErrors(create("""
        "salesUnitId": %d, "priceUnitId": %d,
        "units": [{"unitOfMeasureId": %d, "unitQuantity": "1", "stockQuantity": "208", "isSellable": false}]"""
        .formatted(bdl, bdl, bdl))));
  }

  @Test
  void thePriceUnitIsFixedAndFollowsAStockUnitChange() throws Exception {
    JsonNode p = twoByFour();
    HttpResponse<String> r = patch(p, "\"priceUnitId\": %d".formatted(un));
    assertEquals(Map.of("priceUnitId", "LOCKED"), fieldErrors(r));

    // before any stock, the stock unit may change; a default that was the stock unit follows it
    JsonNode plain = ok(201, create(null));
    JsonNode changed = ok(200, patch(plain, "\"unitOfMeasureId\": %d".formatted(kg)));
    assertEquals(kg, changed.get("unitOfMeasureId").asLong());
    assertEquals(kg, changed.get("salesUnitId").asLong());
    assertEquals(kg, changed.get("priceUnitId").asLong());

    // one priced in another unit keeps it; a row can't name the new stock unit
    assertEquals(Map.of("units[0].unitOfMeasureId", "STOCK_UNIT"), fieldErrors(patch(p,
        "\"unitOfMeasureId\": %d".formatted(fbm))));
    JsonNode inKg = ok(200, patch(p, "\"unitOfMeasureId\": %d".formatted(kg)));
    assertEquals(kg, inKg.get("salesUnitId").asLong());
    assertEquals(fbm, inKg.get("priceUnitId").asLong());
  }

  @Test
  void rowsChangeAndGoButNotTheDefaultsOrABarcodesUnit() throws Exception {
    JsonNode p = ok(200, patch(twoByFour(), "\"salesUnitId\": %d".formatted(lf)));
    assertEquals(lf, p.get("salesUnitId").asLong());
    long id = p.get("id").asLong();
    String fbmRow = "{\"id\": %d}".formatted(rowId(p, fbm));
    String lfRow = "{\"id\": %d}".formatted(rowId(p, lf));
    String bdlRow = "{\"id\": %d}".formatted(rowId(p, bdl));

    // the sales unit's and the price unit's rows stay
    assertEquals(Map.of("salesUnitId", "NOT_A_PRODUCT_UNIT", "priceUnitId", "NOT_A_PRODUCT_UNIT"),
        fieldErrors(patch(p, "\"units\": [%s]".formatted(bdlRow))));
    assertEquals(Map.of("salesUnitId", "NOT_SELLABLE"), fieldErrors(patch(p,
        "\"units\": [%s, {\"id\": %d, \"isSellable\": false}, %s]".formatted(fbmRow, rowId(p, lf), bdlRow))));

    // a barcode scans in a sellable unit of its product
    long barcode = ok(201, send("POST", "/masterdata/product-barcodes", """
        {"productId": %d, "barcode": "LF-%d", "unitOfMeasureId": %d, "quantity": "12"}""".formatted(id, id, lf)))
        .get("id").asLong();
    assertEquals(Map.of("unitOfMeasureId", "NOT_SELLABLE"), fieldErrors(send("POST", "/masterdata/product-barcodes",
        "{\"productId\": %d, \"barcode\": \"BDL-%d\", \"unitOfMeasureId\": %d}".formatted(id, id, bdl))));
    assertEquals(Map.of("unitOfMeasureId", "NOT_A_PRODUCT_UNIT"), fieldErrors(send("POST",
        "/masterdata/product-barcodes", "{\"productId\": %d, \"barcode\": \"KG-%d\", \"unitOfMeasureId\": %d}"
            .formatted(id, id, kg))));

    // and its unit stays one: the sales unit moves back to the piece, LF's row can't go
    p = ok(200, patch(p, "\"salesUnitId\": %d".formatted(un)));
    assertEquals(Map.of("units", "UNIT_IN_USE"), fieldErrors(patch(p, "\"units\": [%s, %s]".formatted(fbmRow,
        bdlRow))));
    // until the barcode goes
    long barcodeVersion = ok(200, send("GET", "/masterdata/product-barcodes/" + barcode, null)).get("version")
        .asLong(); // 1: made primary after its create
    ok(204, send("DELETE", "/masterdata/product-barcodes/%d?version=%d".formatted(barcode, barcodeVersion), null));
    p = ok(200, patch(p, "\"units\": [%s, {\"id\": %d, \"unitQuantity\": \"20\", \"stockQuantity\": \"4\"}]"
        .formatted(fbmRow, rowId(p, bdl))));
    assertEquals(Map.of(fbm, "16=3 true/true", bdl, "20=4 false/true"), rows(p));
    assertEquals(new BigDecimal("0.2000"), units(id).unit(bdl).orElseThrow().conversion().toStock(BigDecimal.ONE));
  }

  @Test
  void theLookupSaysWhichUnitAScanIsIn() throws Exception {
    JsonNode p = ok(200, patch(twoByFour(), "\"salesUnitId\": %d".formatted(fbm)));
    long id = p.get("id").asLong();
    ok(201, send("POST", "/masterdata/product-barcodes", """
        {"productId": %d, "barcode": "LOOK-LF-%d", "unitOfMeasureId": %d, "quantity": "8"}"""
        .formatted(id, id, lf)));
    ok(201, send("POST", "/masterdata/product-barcodes", "{\"productId\": %d, \"barcode\": \"LOOK-%d\"}"
        .formatted(id, id)));

    JsonNode byUnit = ok(200, send("GET", PRODUCTS + "/lookup?code=LOOK-LF-" + id, null));
    assertEquals(lf, byUnit.get("unitOfMeasureId").asLong());
    assertEquals(0, new BigDecimal("8").compareTo(new BigDecimal(byUnit.get("quantity").asText())));
    // without a unit, and a product number: the sales unit
    assertEquals(fbm, ok(200, send("GET", PRODUCTS + "/lookup?code=LOOK-" + id, null))
        .get("unitOfMeasureId").asLong());
    assertEquals(fbm, ok(200, send("GET", PRODUCTS + "/lookup?code=" + p.get("productNo").asText(), null))
        .get("unitOfMeasureId").asLong());
  }
}
