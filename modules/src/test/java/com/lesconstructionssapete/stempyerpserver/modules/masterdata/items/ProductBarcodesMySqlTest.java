package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;

/**
 * Product barcodes (docs/ARCHITECTURE.md §32.8) over HTTP, against the real
 * schema: GTIN check digits, one live product per barcode (12- and 13-digit
 * forms alike), one primary per product, the lookup a register scans with,
 * a deleted product's barcodes, permissions.
 *
 * ACME (CAD), category HW. U1 administrates; U2 may only read products.
 */
class ProductBarcodesMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String BARCODES = "/masterdata/product-barcodes";

  private static MySqlTestStack stack;
  private static String admin;
  private static String reader;
  private static long category;
  private static int products;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(ProductBarcodesMySqlTest.class, AuthSettings.defaults(),
        ProductBarcodesMySqlTest::seed);
    for (String u : List.of("U1", "U2")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    reader = stack.login("U2", PASSWORD);
    category = ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\":\"HW\",\"description\":\"Hardware\"}", admin)).get("id").asLong();
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(Statement st) throws SQLException {
    st.execute("INSERT INTO currencies (id, code, name, is_enabled, version, created_at, updated_at) VALUES (1, 'CAD', 'Canadian dollar', TRUE, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("INSERT INTO companies (id, code, is_enabled, base_currency_code, version, default_language, time_zone, created_at, updated_at, country_code) VALUES (1, 'ACME', TRUE, 'CAD', 0, 'fr', 'America/Toronto', UTC_TIMESTAMP(), UTC_TIMESTAMP(), 'CA')");
    st.execute("INSERT INTO units_of_measure (id, code, description, version, created_at, updated_at, is_enabled) VALUES (1, 'UN', 'Unit', 0, UTC_TIMESTAMP(), UTC_TIMESTAMP(), TRUE)");
    st.execute("""
        INSERT INTO users (id, default_company_id, user_no, name, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 1, 'U1', 'Admin', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()), (2, 1, 'U2', 'Reader', 1, 1, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    st.execute("INSERT INTO user_companies (user_id, company_id, is_enabled, created_at) VALUES (1, 1, TRUE, UTC_TIMESTAMP()), (2, 1, TRUE, UTC_TIMESTAMP())");
    st.execute("INSERT INTO roles (id, code, name, version, all_permissions, is_enabled, created_at, updated_at) VALUES (11, 'READER', 'Reader', 0, FALSE, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    st.execute("INSERT INTO role_permissions (role_id, permission) VALUES (11, 'masterdata.product.read')");
    st.execute("""
        INSERT INTO user_company_roles (user_id, company_id, role_id, created_at)
        SELECT 1, 1, r.id, UTC_TIMESTAMP() FROM roles r WHERE r.code = 'ADMINISTRATOR'""");
    st.execute("INSERT INTO user_company_roles (user_id, company_id, role_id, created_at) VALUES (2, 1, 11, UTC_TIMESTAMP())");
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
    return stack.send(method, path, body, token);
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

  private static long product() throws Exception {
    products++;
    return ok(201, send("POST", "/masterdata/products", """
        {"productNo": "P-%d", "name": "Product %d", "unitAmount": "10", "currencyId": 1, "unitOfMeasureId": 1,
         "productCategoryId": %d}""".formatted(products, products, category), admin)).get("id").asLong();
  }

  private static HttpResponse<String> addBarcode(long productId, String barcode, String extra) throws Exception {
    return send("POST", BARCODES, "{\"productId\": %d, \"barcode\": \"%s\"%s}".formatted(productId, barcode,
        extra == null ? "" : ", " + extra), admin);
  }

  /** The product's live barcodes: barcode -> isPrimary. */
  private static Map<String, Boolean> barcodes(long productId) throws Exception {
    JsonNode rows = ok(200, send("QUERY", BARCODES, """
        {"where": {"field": "productId", "op": "equals", "value": %d}}""".formatted(productId), admin)).get("data");
    Map<String, Boolean> out = new TreeMap<>();
    rows.forEach(r -> out.put(r.get("barcode").asText(), r.get("isPrimary").asBoolean()));
    return out;
  }

  private static int gtins;

  /** A GTIN no other test uses: 12 digits (UPC-A) from a running number, its check digit computed. */
  private static String gtin() {
    gtins++;
    String body = "0" + String.format("%010d", 4_200_000_000L + gtins);
    for (int d = 0; d <= 9; d++) {
      if (Gtin.checkDigitValid(body + d)) {
        return body + d;
      }
    }
    throw new IllegalStateException();
  }

  private static HttpResponse<String> lookup(String code, String token) throws Exception {
    return send("GET", "/masterdata/products/lookup?code=" + URLEncoder.encode(code, StandardCharsets.UTF_8), null,
        token);
  }

  // ---- tests ----

  @Test
  void aProductKeepsOnePrimaryBarcode() throws Exception {
    long p = product();
    String a = gtin();
    String c = gtin();
    // the first is primary even when the form sends false
    long first = ok(201, addBarcode(p, a, "\"isPrimary\": false")).get("id").asLong();
    assertEquals(Map.of(a, true), barcodes(p));
    long second = ok(201, addBarcode(p, "INT-77", null)).get("id").asLong();
    assertEquals(Map.of(a, true, "INT-77", false), barcodes(p));
    long third = ok(201, addBarcode(p, c, "\"isPrimary\": true")).get("id").asLong();
    assertEquals(Map.of(a, false, "INT-77", false, c, true), barcodes(p));

    // the primary stays until another one takes it
    JsonNode t = ok(200, send("GET", BARCODES + "/" + third, null, admin));
    assertEquals(Map.of("isPrimary", "PRIMARY_REQUIRED"), fieldErrors(send("PATCH", BARCODES + "/" + third,
        "{\"version\": %d, \"isPrimary\": false}".formatted(t.get("version").asLong()), admin)));
    JsonNode s = ok(200, send("GET", BARCODES + "/" + second, null, admin));
    ok(200, send("PATCH", BARCODES + "/" + second, "{\"version\": %d, \"isPrimary\": true}"
        .formatted(s.get("version").asLong()), admin));
    assertEquals(Map.of(a, false, "INT-77", true, c, false), barcodes(p));

    // deleting the primary passes it to the oldest one left
    JsonNode s2 = ok(200, send("GET", BARCODES + "/" + second, null, admin));
    assertEquals(204, send("DELETE", BARCODES + "/" + second + "?version=" + s2.get("version").asLong(), null,
        admin).statusCode());
    assertEquals(Map.of(a, true, c, false), barcodes(p));
    assertEquals(first, ok(200, send("GET", BARCODES + "/" + first, null, admin)).get("id").asLong());

    // the history shows the flag the server moved
    JsonNode history = ok(200, send("GET", BARCODES + "/" + first + "/history", null, admin));
    assertTrue(history.toString().contains("isPrimary"), history.toString());
  }

  @Test
  void aBarcodeIsAValidGtinOrACodeOfOurOwnAndBelongsToOneProduct() throws Exception {
    long p = product();
    long other = product();
    assertEquals(Map.of("barcode", "INVALID_CHECK_DIGIT"), fieldErrors(addBarcode(p, "036000291453", null)));
    assertEquals(Map.of("barcode", "INVALID_FORMAT"), fieldErrors(addBarcode(p, " ABC", null)));
    assertEquals(Map.of("barcode", "INVALID_FORMAT"), fieldErrors(addBarcode(p, "CAFÉ", null)));
    assertEquals(Map.of("quantity", "TOO_SMALL"), fieldErrors(addBarcode(p, "ABC-1", "\"quantity\": 0")));
    ok(201, addBarcode(p, "96385074", null));
    ok(201, addBarcode(p, "1234567890", null)); // 10 digits: not a GTIN, any check
    // the same barcode in another form, on another product
    String upc = gtin();
    ok(201, addBarcode(p, upc, null));
    HttpResponse<String> taken = addBarcode(other, "0" + upc, null);
    assertEquals(Map.of("barcode", "BARCODE_IN_USE"), fieldErrors(taken));
    assertTrue(MySqlTestStack.json(taken).toString().contains("P-" + (products - 1)), taken.body());
    // the barcode can't be edited: delete it and add another
    long id = ok(201, addBarcode(other, "ZZ-9", null)).get("id").asLong();
    assertEquals(Map.of("barcode", "READ_ONLY"), fieldErrors(send("PATCH", BARCODES + "/" + id,
        "{\"version\": 0, \"barcode\": \"ZZ-10\"}", admin)));
  }

  @Test
  void aDisabledBarcodeNoLongerScansButStaysTakenADeletedOneIsFree() throws Exception {
    long p = product();
    long other = product();
    String code = gtin();
    long id = ok(201, addBarcode(p, code, null)).get("id").asLong();
    assertEquals(p, ok(200, lookup(code, reader)).get("productId").asLong());

    long version = ok(200, send("GET", BARCODES + "/" + id, null, admin)).get("version").asLong();
    ok(200, send("PATCH", BARCODES + "/" + id, "{\"version\": %d, \"isEnabled\": false}".formatted(version), admin));
    assertEquals(404, lookup(code, reader).statusCode());
    assertEquals(Map.of("barcode", "BARCODE_IN_USE"), fieldErrors(addBarcode(other, code, null)));

    version = ok(200, send("GET", BARCODES + "/" + id, null, admin)).get("version").asLong();
    assertEquals(204, send("DELETE", BARCODES + "/" + id + "?version=" + version, null, admin).statusCode());
    ok(201, addBarcode(other, code, null));
    assertEquals(other, ok(200, lookup(code, reader)).get("productId").asLong());
  }

  @Test
  void aScanFindsTheProductByBarcodeThenByProductNumber() throws Exception {
    long p = product();
    ok(201, addBarcode(p, "036000291452", null));
    ok(201, addBarcode(p, "10036000291459", "\"quantity\": 6"));

    JsonNode each = ok(200, lookup("0036000291452", reader)); // the EAN-13 form of the stored UPC-A
    assertEquals(p, each.get("productId").asLong());
    assertEquals("P-" + products, each.get("productNo").asText());
    assertEquals("036000291452", each.get("barcode").asText());
    assertEquals(0, BigDecimal.ONE.compareTo(new BigDecimal(each.get("quantity").asText())));
    JsonNode cases = ok(200, lookup("10036000291459", reader));
    assertEquals(0, new BigDecimal("6").compareTo(new BigDecimal(cases.get("quantity").asText())));
    JsonNode byNumber = ok(200, lookup(" P-" + products + " ", reader));
    assertEquals(p, byNumber.get("productId").asLong());
    assertTrue(byNumber.get("barcode").isNull());

    assertEquals(404, lookup("NOPE", reader).statusCode());
    assertEquals(Map.of("code", "REQUIRED"), fieldErrors(send("GET", "/masterdata/products/lookup", null, reader)));
    // the products' own routes still work beside it
    assertEquals(200, send("GET", "/masterdata/products/" + p, null, reader).statusCode());
    // reading barcodes is its own permission; the lookup only needs products
    assertEquals(403, send("QUERY", BARCODES, "{}", reader).statusCode());
  }

  @Test
  void aDeletedProductsBarcodesGoWithItAndCanBeReused() throws Exception {
    long p = product();
    ok(201, addBarcode(p, "4006381333931", null)); // only this test uses it
    assertEquals(204, send("DELETE", "/masterdata/products/" + p + "?version=0", null, admin).statusCode());
    assertEquals(Map.of(), barcodes(p));
    assertEquals(404, lookup("4006381333931", admin).statusCode());
    long next = product();
    ok(201, addBarcode(next, "4006381333931", null));
    assertEquals(next, ok(200, lookup("4006381333931", admin)).get("productId").asLong());
  }
}
