package com.lesconstructionssapete.stempyerpserver.modules.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesModule;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationController;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffModule;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;

/**
 * Sales lines in a product's units (docs/ARCHITECTURE.md §33.15 step 6b)
 * against MySQL. A 2x4x8 stocked by the piece (UN, whole), priced 0.85 per
 * board foot (16 FBM = 3 UN), also sold by the bundle (1 BDL = 208 UN), a
 * bundle's barcode: scans in the barcode's unit or the sales unit, priced
 * through the price unit to the cent, adding only to a line of their unit,
 * their decimals the unit's; a line changing unit priced again; the below
 * cost check in the line's unit; stock out and back in pieces; a return in
 * the unit sold; the register catalog's units; back-office invoice lines.
 */
class PosUnitsMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PIN = "1234";
  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2;
  /** U1 admin; U2 the store's account. */
  private static final long U1 = 2, U2 = 3;
  private static final long SITE = 10, YARD = 1;
  private static final String CARTS = PosCartController.CARTS_PATH;
  private static final String DRAWER = PosDrawerController.DRAWER_PATH;
  private static final String STUD = "S-1", BUNDLE_CODE = "BDL-S-1";

  private static MySqlTestStack stack;
  private static String admin;
  private static long store, walkIn, supervisor, lead;
  private static long till;
  private static long visa;
  private static long un, fbm, bdl, kg;
  private static long stud;
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosUnitsMySqlTest.class, AuthSettings.defaults(), PosUnitsMySqlTest::seed);
    for (String u : List.of("U1", "STORE")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\": \"%s\"}"
        .formatted(LocalDate.now().withDayOfYear(1)), admin));
    till = stack.idOf("gl_accounts", "account_no", ACME, "1015");
    visa = stack.idOf("tender_types", ACME, "VISA");
    supervisor = stack.idOf("pos_roles", ACME, "SUPERVISOR");
    lead = id(ok(201, send("POST", StaffModule.POS_ROLES_PATH, """
        {"code": "LEAD", "name": "Lead", "permissions": ["pos.sale.make"], "maxLineDiscountPercent": 50}""",
        admin)));
    ok(201, send("POST", "/pricing/reason-codes", "{\"code\": \"DISC\", \"name\": \"DISC\", \"kind\": \"DISCOUNT\"}",
        admin));
    long cad = stack.idOf("currencies", ACME, "CAD");
    walkIn = id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "Walk-in", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4"}"""
        .formatted(cad), admin)));
    store = id(ok(201, send("POST", PosModule.STORES_PATH, """
        {"code": "MILL", "name": "Sawmill counter", "siteId": %d, "walkInCustomerId": %d}"""
        .formatted(SITE, walkIn), admin)));
    ok(201, send("POST", DevicesModule.STORE_ACCOUNTS_PATH, "{\"userId\": %d, \"siteId\": %d}".formatted(U2, SITE),
        admin));
    un = stack.idOf("units_of_measure", ACME, "UN");
    kg = stack.idOf("units_of_measure", ACME, "KG");
    fbm = unit("FBM", "Board foot", 2);
    bdl = unit("BDL", "Bundle", 0);
    long category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\": \"LUMBER\", \"description\": \"Lumber\"}", admin)));
    stud = id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "%s", "name": "2x4x8", "type": "INVENTORY", "unitAmount": "0.85", "unitCost": "4.00",
         "currencyId": %d, "unitOfMeasureId": %d, "priceUnitId": %d, "productCategoryId": %d, "isEnabled": true,
         "units": [{"unitOfMeasureId": %d, "unitQuantity": "16", "stockQuantity": "3"},
                   {"unitOfMeasureId": %d, "unitQuantity": "1", "stockQuantity": "208"}]}"""
        .formatted(STUD, cad, un, fbm, category, fbm, bdl), admin)));
    ok(201, send("POST", "/masterdata/product-barcodes", """
        {"productId": %d, "barcode": "%s", "unitOfMeasureId": %d}""".formatted(stud, BUNDLE_CODE, bdl), admin));
    long journal = id(ok(201, send("POST", "/inventory/journals", """
        {"postingDate": "%s", "description": "Opening", "lines": [
         {"lineType": "OPENING", "productId": %d, "locationId": %d, "quantity": "1000", "unitCost": "4.00"}]}"""
        .formatted(LocalDate.now(), stud, YARD), admin)));
    ok(200, send("POST", "/inventory/journals/" + journal + "/post", null, admin));
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(TestSeed seed) throws SQLException {
    seed.companyWith(ACME, "ACME", List.of("ca-tax", "ca-accounts", "pos"));
    seed.user(U1, "U1", "Admin", ACME).user(U2, "STORE", "Store", ACME);
    seed.member(U1, ACME).member(U2, ACME);
    seed.role(ACME, 11, "STORE", List.of("devices.storeAccount.read"));
    seed.administrator(U1, ACME).assign(U2, ACME, 11);
    seed.st().execute("""
        INSERT INTO sites (id, company_id, code, name, kind, default_location_id, created_by, updated_by, version,
                           province_code, country_code, is_enabled, created_at, updated_at) VALUES
          (10, 2, 'STORE', 'Sawmill counter', 'STORE', 1, 2, 2, 0, 'QC', 'CA', TRUE, UTC_TIMESTAMP(),
           UTC_TIMESTAMP())""");
    seed.st().execute("""
        INSERT INTO locations (id, company_id, site_id, code, name, purpose, is_sellable, negative_policy,
                               created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 2, 10, 'MILL-YARD', 'Yard', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
  }

  // ---- the cart ----

  @Test
  void aScanIsInItsBarcodesUnitPricedThroughThePriceUnit() throws Exception {
    Till t = openTill(supervisor);
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    JsonNode answer = scans(t, id, scan(STUD, "2"), scan(BUNDLE_CODE, "1"), scan(BUNDLE_CODE, "1"),
        scan(STUD, "1.5"));
    // the half piece: UN is whole
    assertEquals("scans[3].quantity:TOO_MANY_DECIMALS", rejected(answer));
    assertEquals(0, answer.get("rejected").get(0).get("params").get("scale").asInt());
    JsonNode lines = answer.get("cart").get("lines");
    assertEquals(2, lines.size(), "a bundle scanned twice is one line, apart from the pieces");
    // 0.85 / FBM x 16 / 3 = 4.5333: 4.53 a piece
    assertLine(lines.get(0), un, "1", "1", "2", "4.53");
    assertEquals("0.85", money(lines.get(0).get("priceUnitPrice")));
    // 0.85 x 208 x 16 / 3 = 942.9333: 942.93 a bundle
    assertLine(lines.get(1), bdl, "1", "208", "2", "942.93");
    assertEquals(BUNDLE_CODE, lines.get(1).get("barcode").asText());
    // a piece more adds to the pieces
    lines = scans(t, id, scan(STUD, "1")).get("cart").get("lines");
    assertEquals("3", quantity(lines.get(0)));
  }

  @Test
  void aLineChangingUnitIsPricedAgainAndKeepsItsDecimals() throws Exception {
    Till t = openTill(supervisor);
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    JsonNode cart = scans(t, id, scan(STUD, "3")).get("cart");
    long line = id(cart.get("lines").get(0));
    // by the board foot, at the price unit's own price
    cart = ok(200, patch(t, cart, "{\"id\": %d, \"unitOfMeasureId\": %d, \"quantity\": \"12.5\"}"
        .formatted(line, fbm))).get("cart");
    assertLine(cart.get("lines").get(0), fbm, "16", "3", "12.5", "0.85");
    assertEquals("10.63", money(cart.get("lines").get(0).get("lineAmount")));
    assertEquals(List.of("lines[0].quantity:TOO_MANY_DECIMALS"), errors(patch(t, cart,
        "{\"id\": %d, \"quantity\": \"12.555\"}".formatted(line))));
    // a unit it isn't counted in, a quantity UN can't take
    assertEquals(List.of("lines[0].unitOfMeasureId:NOT_A_PRODUCT_UNIT"), errors(patch(t, cart,
        "{\"id\": %d, \"unitOfMeasureId\": %d}".formatted(line, kg))));
    assertEquals(List.of("lines[0].quantity:TOO_MANY_DECIMALS"), errors(patch(t, cart,
        "{\"id\": %d, \"unitOfMeasureId\": %d}".formatted(line, un))));
    // back to pieces with a whole quantity
    cart = ok(200, patch(t, cart, "{\"id\": %d, \"unitOfMeasureId\": %d, \"quantity\": \"2\"}"
        .formatted(line, un))).get("cart");
    assertLine(cart.get("lines").get(0), un, "1", "1", "2", "4.53");
    // a line named in a unit from the start
    cart = ok(200, pos("PATCH", CARTS + "/" + id, t, """
        {"version": %d, "lines": [{"id": %d}, {"productId": %d, "unitOfMeasureId": %d, "quantity": "1"}]}"""
        .formatted(cart.get("version").asLong(), line, stud, bdl))).get("cart");
    assertLine(cart.get("lines").get(1), bdl, "1", "208", "1", "942.93");
  }

  @Test
  void belowCostIsInTheLinesUnit() throws Exception {
    Till boss = openTill(supervisor);
    Till t = signIn(boss, lead);
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    JsonNode cart = scans(t, id, scan(BUNDLE_CODE, "1")).get("cart");
    long line = id(cart.get("lines").get(0));
    // a bundle costs 208 x 4.00 = 832.00: 15 % off 942.93 is 801.49, below it
    HttpResponse<String> refused = patch(t, cart,
        "{\"id\": %d, \"discountPercent\": 15, \"discountReasonCode\": \"DISC\"}".formatted(line));
    assertEquals(List.of("lines[0].unitPrice:APPROVAL_REQUIRED"), errors(refused));
    assertEquals("BELOW_COST", MySqlTestStack.json(refused).get("errors").get(0).get("params").get("what")
        .asText());
    // 10 % is 848.64: above it
    ok(200, patch(t, cart, "{\"id\": %d, \"discountPercent\": 10, \"discountReasonCode\": \"DISC\"}"
        .formatted(line)));
  }

  @Test
  void stockLeavesAndComesBackInPiecesAndAReturnStaysInTheUnitSold() throws Exception {
    Till t = openTill(supervisor);
    BigDecimal before = onHand();
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    JsonNode cart = scans(t, id, scan(BUNDLE_CODE, "1"), scan(STUD, "2")).get("cart");
    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, card(visa, money(cart.get("total")))));
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart");
    assertEquals(0, before.subtract(new BigDecimal("210")).compareTo(onHand()), "208 + 2 pieces out");
    long bundleLine = id(cart.get("lines").get(0));
    long postedLine = ((Number) row("SELECT posted_line_id FROM pos_transaction_lines WHERE id = ?", bundleLine))
        .longValue();
    assertEquals("1 = 208", row("SELECT CONCAT(TRIM(TRAILING '.' FROM TRIM(TRAILING '0' FROM unit_quantity)), "
        + "' = ', TRIM(TRAILING '.' FROM TRIM(TRAILING '0' FROM stock_quantity))) FROM posted_sales_invoice_lines "
        + "WHERE id = ?", postedLine));

    // the bundle comes back as a bundle
    long back = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    JsonNode returned = ok(200, pos("POST", CARTS + "/" + back + "/returns", t, """
        {"lines": [{"lineId": %d}]}""".formatted(bundleLine))).get("cart");
    JsonNode r = returned.get("lines").get(0);
    assertLine(r, bdl, "1", "208", "1", "942.93");
    assertEquals(List.of("lines[0].unitOfMeasureId:UNIT_AS_SOLD"), errors(patch(t, returned,
        "{\"id\": %d, \"unitOfMeasureId\": %d}".formatted(id(r), un))));
    // the refund, to the card it was paid with
    ok(200, pos("POST", CARTS + "/" + back + "/payments", t, card(visa, new BigDecimal(money(returned.get("total")))
        .negate().toPlainString())));
    ok(200, pos("POST", CARTS + "/" + back + "/complete", t, "{}"));
    assertEquals(0, before.subtract(new BigDecimal("2")).compareTo(onHand()), "208 pieces back");

    // a credit note of the invoice stays in the unit sold too
    assertEquals(List.of("lines[0].unitOfMeasureId:UNIT_AS_SOLD"), errors(send("POST", "/sales/invoices", """
        {"kind": "CREDIT_NOTE", "creditedInvoiceId": %d, "invoiceDate": "%s",
         "lines": [{"creditedLineId": %d, "quantity": "1", "unitOfMeasureId": %d}]}"""
        .formatted(done.get("invoiceId").asLong(), LocalDate.now(), postedLine, un), admin)));
  }

  @Test
  void theCatalogSendsTheUnitsAProductSellsIn() throws Exception {
    Till t = openTill(supervisor);
    JsonNode page = ok(200, pos("GET", PosCartController.CATALOG_PATH, t, null));
    JsonNode p = null;
    for (JsonNode n : page.get("products")) {
      if (n.get("id").asLong() == stud) {
        p = n;
      }
    }
    assertTrue(p != null, page.toString());
    assertEquals(un, p.get("salesUnitId").asLong());
    assertEquals("4.53", p.get("unitPrice").asText(), "0.85 / FBM, a piece, to the cent as on a line");
    List<String> units = new ArrayList<>();
    p.get("units").forEach(u -> units.add(u.get("code").asText() + " " + u.get("decimals").asInt() + " "
        + plain(u.get("unitQuantity")) + "=" + plain(u.get("stockQuantity"))));
    assertEquals(List.of("UN 0 1=1", "FBM 2 16=3", "BDL 0 1=208"), units);
    JsonNode barcode = null;
    for (JsonNode n : page.get("barcodes")) {
      if (BUNDLE_CODE.equals(n.get("barcode").asText())) {
        barcode = n;
      }
    }
    assertTrue(barcode != null, page.toString());
    assertEquals(bdl, barcode.get("unitOfMeasureId").asLong());
  }

  // ---- the back office ----

  @Test
  void anInvoiceLineIsInTheSalesUnitOrTheOneItNames() throws Exception {
    JsonNode invoice = ok(201, send("POST", "/sales/invoices", """
        {"customerId": %d, "invoiceDate": "%s", "lines": [
          {"productId": %d, "quantity": "2"},
          {"productId": %d, "quantity": "1", "unitOfMeasureId": %d}]}"""
        .formatted(walkIn, LocalDate.now(), stud, stud, bdl), admin));
    JsonNode lines = invoice.get("lines");
    assertInvoiceLine(lines.get(0), un, "1", "1", "4.53");
    assertInvoiceLine(lines.get(1), bdl, "1", "208", "942.93");
    // another unit: priced again
    invoice = ok(200, send("PATCH", "/sales/invoices/" + id(invoice), """
        {"version": %d, "lines": [{"id": %d, "unitOfMeasureId": %d}, {"id": %d}]}"""
        .formatted(invoice.get("version").asLong(), id(lines.get(0)), fbm, id(lines.get(1))), admin));
    assertInvoiceLine(invoice.get("lines").get(0), fbm, "16", "3", "0.85");
    assertEquals(List.of("lines[0].quantity:TOO_MANY_DECIMALS", "lines[1].unitOfMeasureId:NOT_A_PRODUCT_UNIT"),
        errors(send("POST", "/sales/invoices", """
            {"customerId": %d, "invoiceDate": "%s", "lines": [
              {"productId": %d, "quantity": "1.5"},
              {"productId": %d, "quantity": "1", "unitOfMeasureId": %d}]}"""
            .formatted(walkIn, LocalDate.now(), stud, stud, kg), admin)));
  }

  // ---- helpers ----

  private record Till(long workstationId, String key, long registerId, String token, long employeeId,
      String employeeNo) {
  }

  private static void assertLine(JsonNode l, long unit, String unitQuantity, String stockQuantity,
      String quantity, String unitPrice) {
    assertEquals(unit, l.get("unitOfMeasureId").asLong(), l.toString());
    assertEquals(unitQuantity + "=" + stockQuantity, plain(l.get("unitQuantity")) + "="
        + plain(l.get("stockQuantity")), l.toString());
    assertEquals(quantity, quantity(l), l.toString());
    assertEquals(unitPrice, money(l.get("unitPrice")), l.toString());
  }

  private static void assertInvoiceLine(JsonNode l, long unit, String unitQuantity, String stockQuantity,
      String price) {
    assertEquals(unit, l.get("unitOfMeasureId").asLong(), l.toString());
    assertEquals(unitQuantity + "=" + stockQuantity, plain(l.get("unitQuantity")) + "="
        + plain(l.get("stockQuantity")), l.toString());
    assertEquals(price, money(l.get("listPrice")), l.toString());
    assertEquals(price, money(l.get("unitPrice")), l.toString());
  }

  private static String quantity(JsonNode l) {
    return plain(l.get("quantity"));
  }

  private static String plain(JsonNode n) {
    return new BigDecimal(n.asText()).stripTrailingZeros().toPlainString();
  }

  private static long unit(String code, String description, int decimals) throws Exception {
    return id(ok(201, send("POST", "/masterdata/units-of-measure", """
        {"code": "%s", "description": "%s", "decimals": %d}""".formatted(code, description, decimals), admin)));
  }

  private static String scan(String code, String quantity) {
    return "{\"code\": \"%s\", \"quantity\": \"%s\"}".formatted(code, quantity);
  }

  private static JsonNode scans(Till t, long cart, String... scans) throws Exception {
    return ok(200, pos("POST", CARTS + "/" + cart + "/scans", t, "{\"scans\": [" + String.join(", ", scans)
        + "]}"));
  }

  /** The refused scans as "field:CODE". */
  private static String rejected(JsonNode answer) {
    List<String> out = new ArrayList<>();
    answer.get("rejected").forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return String.join(", ", out);
  }

  /** A PATCH of the cart's lines: {@code line} first, every other line kept as it is. */
  private static HttpResponse<String> patch(Till t, JsonNode cart, String line) throws Exception {
    long changed = new com.fasterxml.jackson.databind.ObjectMapper().readTree(line).get("id").asLong();
    List<String> lines = new ArrayList<>();
    for (JsonNode l : cart.get("lines")) {
      lines.add(id(l) == changed ? line : "{\"id\": %d}".formatted(id(l)));
    }
    return pos("PATCH", CARTS + "/" + id(cart), t, "{\"version\": %d, \"lines\": [%s]}"
        .formatted(cart.get("version").asLong(), String.join(", ", lines)));
  }

  /** A paired workstation of the store with a register, its drawer opened by an employee of this POS role. */
  private static Till openTill(long posRole) throws Exception {
    String code = "C" + (++codes);
    JsonNode w = ok(201, send("POST", WorkstationController.PATH, "{\"code\": \"%s\", \"siteId\": %d}"
        .formatted(code, SITE), admin));
    long workstation = id(w);
    String key = ok(200, send("POST", WorkstationController.PATH + "/" + workstation + "/pair", """
        {"version": %d, "installId": "%s", "host": "%s", "platform": "win", "clientVersion": "1.0"}"""
        .formatted(w.get("version").asLong(), UUID.randomUUID(), code), admin)).get("deviceKey").asText();
    long register = id(ok(201, send("POST", PosModule.REGISTERS_PATH, """
        {"code": "%s", "name": "Till", "storeId": %d, "workstationId": %d, "cashAccountId": %d}"""
        .formatted(code, store, workstation, till), admin)));
    Till t = signIn(new Till(workstation, key, register, null, 0, null), supervisor);
    ok(200, pos("POST", DRAWER + "/open", t, null));
    return posRole == supervisor ? t : signIn(t, posRole);
  }

  /** Another employee of this POS role signed in on the same workstation. */
  private static Till signIn(Till t, long posRole) throws Exception {
    String employeeNo = "E" + (++codes);
    long employee = id(ok(201, send("POST", StaffModule.EMPLOYEES_PATH, """
        {"employeeNo": "%s", "name": "%s", "homeSiteId": %d, "posRoleId": %d}"""
        .formatted(employeeNo, employeeNo, SITE, posRole), admin)));
    ok(200, send("POST", StaffModule.EMPLOYEES_PATH + "/" + employee + "/pin", "{\"pin\": \"" + PIN + "\"}", admin));
    String account = stack.login("STORE", PASSWORD);
    String token = ok(200, stack.send("POST", "/pos/sign-in", """
        {"employeeNo": "%s", "pin": "%s"}""".formatted(employeeNo, PIN), account, ACME,
        Map.of(DeviceKeys.HEADER, t.key()))).get("token").asText();
    return new Till(t.workstationId(), t.key(), t.registerId(), token, employee, employeeNo);
  }

  private static String card(long tender, String amount) {
    return "{\"tenderTypeId\": %d, \"amount\": \"%s\", \"reference\": \"A1\", \"cardLast4\": \"4242\"}"
        .formatted(tender, amount);
  }

  private static BigDecimal onHand() {
    Object v = row("SELECT COALESCE(SUM(on_hand), 0) FROM inventory_balances WHERE product_id = ?", stud);
    return new BigDecimal(v.toString());
  }

  private static String money(JsonNode n) {
    return new BigDecimal(n.asText()).setScale(2, java.math.RoundingMode.HALF_UP).toPlainString();
  }

  private static HttpResponse<String> pos(String method, String path, Till t, String body) throws Exception {
    return stack.send(method, path, body, t.token(), ACME, Map.of(DeviceKeys.HEADER, t.key()));
  }

  private static Object row(String sql, Object... params) {
    try (var c = stack.dataSource().getConnection(); var ps = c.prepareStatement(sql)) {
      for (int i = 0; i < params.length; i++) {
        ps.setObject(i + 1, params[i]);
      }
      try (var rs = ps.executeQuery()) {
        assertTrue(rs.next(), sql);
        return rs.getObject(1);
      }
    } catch (SQLException e) {
      throw new IllegalStateException(e);
    }
  }

  private static HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
    return stack.send(method, path, body, token, ACME);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static long id(JsonNode row) {
    return row.get("id").asLong();
  }

  /** A 422's errors as "field:CODE", sorted. */
  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":"
        + e.get("code").asText()));
    return out.stream().sorted().toList();
  }
}
