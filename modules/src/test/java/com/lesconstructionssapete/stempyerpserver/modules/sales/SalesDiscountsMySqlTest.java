package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.security.PasswordHasher;

/**
 * Discounts on sales invoices, reason codes, limits per role and approvals
 * by PIN (docs/ARCHITECTURE.md §32.5, §32.7) against MySQL: line and invoice
 * discounts before tax, the invoice's spread over the lines, the refusals,
 * a clerk's limits and a manager's approval (kept, asked again, refused), price
 * overrides, sales below cost, credit notes, PINs and their throttling.
 */
class SalesDiscountsMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String INVOICES = SalesModule.INVOICES_PATH;
  private static final String DATE = "2026-11-15"; // within the seeded tax rates
  private static long cad, unit;
  private static final long MANAGER_ID = 4; // U3

  private static MySqlTestStack stack;
  private static String admin; // U1: ADMINISTRATOR (every limit)
  private static String clerk; // U2: CLERK, line 10%, invoice 5%, prices down to 5% below list
  private static String manager; // U3: MANAGER, line 30%, invoice 20%, prices 30%, below cost; PIN 4321
  private static String reader; // U4: READER, no limits row; PIN 1111
  private static String other; // U5: MANAGER too; PIN 5555 (the throttling test)

  private static long quebec, bolts, thin;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(SalesDiscountsMySqlTest.class, AuthSettings.defaults(),
        SalesDiscountsMySqlTest::seed);
    for (String u : List.of("U1", "U2", "U3", "U4", "U5")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    clerk = stack.login("U2", PASSWORD);
    manager = stack.login("U3", PASSWORD);
    reader = stack.login("U4", PASSWORD);
    other = stack.login("U5", PASSWORD);

    cad = stack.idOf("currencies", ACME, "CAD");
    unit = stack.idOf("units_of_measure", ACME, "UN");
    quebec = id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "Quebec client", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC",
         "postalCode": "H2X 1Y4"}""".formatted(cad), admin)));
    long category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\":\"HW\",\"description\":\"Hardware\"}", admin)));
    bolts = product("BOLT", "Bolts", "100.0000", "40", category);
    thin = product("THIN", "Thin margin", "100.0000", "95", category);

    for (String[] r : List.of(new String[] { "LOYAL", "DISCOUNT", "true" },
        new String[] { "MATCH", "PRICE_OVERRIDE", "true" }, new String[] { "DAMAGED", "RETURN", "true" },
        new String[] { "OLD", "DISCOUNT", "false" })) {
      ok(201, send("POST", "/pricing/reason-codes", """
          {"code": "%s", "name": "%s", "kind": "%s", "isEnabled": %s}""".formatted(r[0], r[0], r[1], r[2]),
          admin));
    }
    ok(201, send("POST", "/pricing/discount-limits", """
        {"roleId": 11, "maxLineDiscountPercent": "10", "maxDocumentDiscountPercent": "5",
         "mayOverridePrice": true, "maxPriceOverridePercent": "5"}""", admin));
    ok(201, send("POST", "/pricing/discount-limits", """
        {"roleId": 12, "maxLineDiscountPercent": "30", "maxDocumentDiscountPercent": "20",
         "mayOverridePrice": true, "maxPriceOverridePercent": "30", "maySellBelowCost": true}""", admin));

    setPin(manager, "4321");
    setPin(reader, "1111");
    setPin(other, "5555");
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2;
  private static final long U1 = 2, U2 = 3, U3 = 4, U4 = 5, U5 = 6;

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME");
    seed.user(U1, "U1", "Admin", ACME).user(U2, "U2", "Clerk", ACME).user(U3, "U3", "Manager", ACME)
        .user(U4, "U4", "Reader", ACME).user(U5, "U5", "Other manager", ACME);
    seed.member(U1, ACME).member(U2, ACME).member(U3, ACME).member(U4, ACME).member(U5, ACME);
    seed.role(ACME, 11, "CLERK", List.of("sales.invoice.read", "sales.invoice.create", "sales.invoice.update"));
    seed.role(ACME, 12, "MANAGER", List.of("sales.invoice.read", "sales.invoice.create", "sales.invoice.update"));
    seed.role(ACME, 13, "READER", List.of("sales.invoice.read"));
    seed.administrator(U1, ACME).assign(U2, ACME, 11).assign(U3, ACME, 12).assign(U4, ACME, 13)
        .assign(U5, ACME, 12);
  }

  // ---- tests ----

  @Test
  void theReasonFieldsPickAmongTheEnabledReasonsOfTheirKind() throws Exception {
    JsonNode invoice = null;
    for (JsonNode r : ok(200, send("GET", "/meta", null, admin)).get("resources")) {
      if (r.get("key").asText().equals("salesInvoice")) {
        invoice = r;
      }
    }
    String discount = "{\"resource\":\"reasonCode\",\"field\":\"code\",\"where\":["
        + "{\"field\":\"kind\",\"value\":\"DISCOUNT\"},{\"field\":\"isEnabled\",\"value\":true}]}";
    assertEquals(discount, named(invoice.get("fields"), "discountReasonCode").get("lookup").toString());
    JsonNode lines = named(invoice.get("layout").get("collections"), "lines").get("columns");
    assertEquals(discount, named(lines, "discountReasonCode").get("lookup").toString());
    assertEquals(discount.replace("DISCOUNT", "PRICE_OVERRIDE"),
        named(lines, "priceOverrideReasonCode").get("lookup").toString());
  }

  private static JsonNode named(JsonNode list, String name) {
    for (JsonNode n : list) {
      if (n.get("name").asText().equals(name)) {
        return n;
      }
    }
    throw new AssertionError(name + " not in " + list);
  }

  @Test
  void lineAndInvoiceDiscountsComeOffBeforeTax() throws Exception {
    JsonNode inv = ok(201, send("POST", INVOICES, """
        {"customerId": %d, "invoiceDate": "%s", "discountAmount": "10", "discountReasonCode": "LOYAL",
         "lines": [{"productId": %d, "quantity": "3", "discountPercent": "10", "discountReasonCode": "LOYAL"},
                   {"description": "Labour", "quantity": "1", "unitPrice": "50", "discountAmount": "5",
                    "discountReasonCode": "LOYAL"}]}""".formatted(quebec, DATE, bolts), admin));

    JsonNode bolt = inv.get("lines").get(0);
    JsonNode labour = inv.get("lines").get(1);
    assertAmount("100", bolt.get("listPrice"));
    assertAmount("100", bolt.get("unitPrice"));
    // 300 - 30 = 270 and 50 - 5 = 45; the invoice's 10 spread 8.57 / 1.43
    assertAmount("8.57", bolt.get("orderDiscountAmount"));
    assertAmount("261.43", bolt.get("lineAmount"));
    assertAmount("1.43", labour.get("orderDiscountAmount"));
    assertAmount("43.57", labour.get("lineAmount"));
    assertTrue(labour.get("listPrice").isNull()); // no product: no list price, no override
    assertAmount("35", inv.get("lineDiscountTotal"));
    assertAmount("10", inv.get("orderDiscountTotal"));
    assertAmount("305", inv.get("subtotal"));
    assertAmount("15.25", inv.get("gstAmount")); // taxed on what is left
    assertAmount("30.42", inv.get("qstAmount"));
    assertAmount("350.67", inv.get("total"));
    assertTrue(bolt.get("approvedByUserId").isNull()); // the administrator's own limit covers it

    // a percentage of the invoice instead: 10% of 315
    JsonNode pct = ok(200, send("PATCH", INVOICES + "/" + id(inv), """
        {"version": %d, "discountAmount": null, "discountPercent": "10"}""".formatted(version(inv)), admin));
    assertAmount("31.50", pct.get("orderDiscountTotal"));
    assertAmount("283.50", pct.get("subtotal"));
  }

  @Test
  void discountsNeedAReasonAndSomethingToComeOff() throws Exception {
    assertEquals(List.of("lines[0].discountAmount:DISCOUNT_PERCENT_AND_AMOUNT"), errors(send("POST", INVOICES,
        invoice(line(bolts, "1", "\"discountPercent\": \"5\", \"discountAmount\": \"5\", "
            + "\"discountReasonCode\": \"LOYAL\"")),
        admin)));
    assertEquals(List.of("lines[0].discountReasonCode:REQUIRED"), errors(send("POST", INVOICES,
        invoice(line(bolts, "1", "\"discountPercent\": \"5\"")), admin)));
    assertEquals(List.of("lines[0].discountReasonCode:UNKNOWN_REASON_CODE"), errors(send("POST", INVOICES,
        invoice(line(bolts, "1", "\"discountPercent\": \"5\", \"discountReasonCode\": \"MATCH\"")), admin)));
    assertEquals(List.of("lines[0].discountReasonCode:UNKNOWN_REASON_CODE"), errors(send("POST", INVOICES,
        invoice(line(bolts, "1", "\"discountPercent\": \"5\", \"discountReasonCode\": \"OLD\"")), admin)));
    assertEquals(List.of("lines[0].discountAmount:DISCOUNT_EXCEEDS_AMOUNT"), errors(send("POST", INVOICES,
        invoice(line(bolts, "1", "\"discountAmount\": \"100.01\", \"discountReasonCode\": \"LOYAL\"")), admin)));
    assertEquals(List.of("lines[0].discountPercent:NOTHING_TO_DISCOUNT"), errors(send("POST", INVOICES, invoice("""
        {"description": "Refund", "quantity": "1", "unitPrice": "-10", "discountPercent": "5",
         "discountReasonCode": "LOYAL"}"""), admin)));
    assertEquals(List.of("lines[0].priceOverrideReasonCode:REQUIRED"), errors(send("POST", INVOICES,
        invoice(line(bolts, "1", "\"unitPrice\": \"97\"")), admin)));
    assertEquals(List.of("discountAmount:DISCOUNT_EXCEEDS_AMOUNT"), errors(send("POST", INVOICES, """
        {"customerId": %d, "invoiceDate": "%s", "discountAmount": "101", "discountReasonCode": "LOYAL",
         "lines": [%s]}""".formatted(quebec, DATE, line(bolts, "1", "")), admin)));
    assertEquals(List.of("discountReasonCode:REQUIRED"), errors(send("POST", INVOICES, """
        {"customerId": %d, "invoiceDate": "%s", "discountPercent": "1", "lines": [%s]}"""
        .formatted(quebec, DATE, line(bolts, "1", "")), admin)));
    // a server-set field is not the client's to send
    assertEquals(List.of("lines[0].approvedByUserId:READ_ONLY"), errors(send("POST", INVOICES,
        invoice(line(bolts, "1", "\"approvedByUserId\": " + U1)), admin)));
  }

  @Test
  void aClerkAboveTheLimitNeedsAManagersPin() throws Exception {
    // within the clerk's 10%
    JsonNode within = ok(201, send("POST", INVOICES, invoice(line(bolts, "2",
        "\"discountPercent\": \"10\", \"discountReasonCode\": \"LOYAL\"")), clerk));
    assertTrue(within.get("lines").get(0).get("approvedByUserId").isNull());

    String body = invoice(line(bolts, "2", "\"discountPercent\": \"15\", \"discountReasonCode\": \"LOYAL\""));
    HttpResponse<String> refused = send("POST", INVOICES, body, clerk);
    assertEquals(List.of("lines[0].discountPercent:APPROVAL_REQUIRED"), errors(refused));
    JsonNode params = MySqlTestStack.json(refused).get("errors").get(0).get("params");
    assertEquals("LINE_DISCOUNT", params.get("what").asText());
    assertAmount("15", params.get("value"));
    assertAmount("10", params.get("limit"));

    // a wrong PIN, then someone who may not approve this either
    assertEquals(List.of("approval:INVALID_APPROVAL", "lines[0].discountPercent:APPROVAL_REQUIRED"),
        errors(send("POST", INVOICES, withApproval(body, "U3", "9999"), clerk)));
    assertEquals(List.of("approval:APPROVER_LIMIT_EXCEEDED", "lines[0].discountPercent:APPROVAL_REQUIRED"),
        errors(send("POST", INVOICES, withApproval(body, "U4", "1111"), clerk)));
    assertEquals(List.of("approval:INVALID_VALUE", "lines[0].discountPercent:APPROVAL_REQUIRED"),
        errors(send("POST", INVOICES,
            body.replaceFirst("\\{", "{\"approval\": \"U3:4321\", "), clerk)));

    // the manager's PIN: saved, and the line says who approved it
    JsonNode approved = ok(201, send("POST", INVOICES, withApproval(body, "U3", "4321"), clerk));
    JsonNode line = approved.get("lines").get(0);
    assertEquals(MANAGER_ID, line.get("approvedByUserId").asLong());
    long id = id(approved);
    long lineId = id(line);

    // the approval stays while the discount doesn't grow: another field, more of
    // the product, a smaller discount
    JsonNode later = ok(200, send("PATCH", INVOICES + "/" + id, """
        {"version": %d, "customerReference": "PO-1"}""".formatted(version(approved)), clerk));
    later = ok(200, send("PATCH", INVOICES + "/" + id, """
        {"version": %d, "lines": [{"id": %d, "quantity": "5", "discountPercent": "12"}]}"""
        .formatted(version(later), lineId), clerk));
    assertEquals(MANAGER_ID, later.get("lines").get(0).get("approvedByUserId").asLong());
    assertAmount("440", later.get("lines").get(0).get("lineAmount"));

    // a larger one asks again
    assertEquals(List.of("lines[0].discountPercent:APPROVAL_REQUIRED"), errors(send("PATCH", INVOICES + "/" + id,
        """
            {"version": %d, "lines": [{"id": %d, "discountPercent": "16"}]}""".formatted(version(later), lineId),
        clerk)));
    // the manager saving it themselves needs no PIN, and is not recorded as an
    // approver
    JsonNode own = ok(200, send("PATCH", INVOICES + "/" + id, """
        {"version": %d, "lines": [{"id": %d, "discountPercent": "16"}]}""".formatted(version(later), lineId),
        manager));
    assertTrue(own.get("lines").get(0).get("approvedByUserId").isNull());

    // the history shows who saved and who approved
    JsonNode history = ok(200, send("GET", INVOICES + "/" + id + "/history", null, admin));
    assertTrue(history.toString().contains("\"approvedByUserId\""), history.toString());
  }

  @Test
  void invoiceDiscountsPricesAndCostAreLimitedToo() throws Exception {
    // the invoice's discount: 8% against the clerk's 5%
    String discounted = """
        {"customerId": %d, "invoiceDate": "%s", "discountPercent": "8", "discountReasonCode": "LOYAL",
         "lines": [%s]}""".formatted(quebec, DATE, line(bolts, "1", ""));
    assertEquals(List.of("discountPercent:APPROVAL_REQUIRED"), errors(send("POST", INVOICES, discounted, clerk)));
    JsonNode approved = ok(201, send("POST", INVOICES, withApproval(discounted, "U3", "4321"), clerk));
    assertEquals(MANAGER_ID, approved.get("discountApprovedByUserId").asLong());

    // a price 3% below the list: within; 10% below: not; above the list: any holder
    // of mayOverridePrice
    ok(201, send("POST", INVOICES, invoice(line(bolts, "1",
        "\"unitPrice\": \"97\", \"priceOverrideReasonCode\": \"MATCH\"")), clerk));
    assertEquals(List.of("lines[0].unitPrice:APPROVAL_REQUIRED"), errors(send("POST", INVOICES, invoice(line(bolts,
        "1", "\"unitPrice\": \"90\", \"priceOverrideReasonCode\": \"MATCH\"")), clerk)));
    ok(201, send("POST", INVOICES, invoice(line(bolts, "1",
        "\"unitPrice\": \"110\", \"priceOverrideReasonCode\": \"MATCH\"")), clerk));

    // 10% off a product that costs 95: within the clerk's discount, but below cost
    String belowCost = invoice(line(thin, "1", "\"discountPercent\": \"10\", \"discountReasonCode\": \"LOYAL\""));
    HttpResponse<String> refused = send("POST", INVOICES, belowCost, clerk);
    assertEquals(List.of("lines[0].unitPrice:APPROVAL_REQUIRED"), errors(refused));
    assertEquals("BELOW_COST", MySqlTestStack.json(refused).get("errors").get(0).get("params").get("what").asText());
    JsonNode ok = ok(201, send("POST", INVOICES, withApproval(belowCost, "U3", "4321"), clerk));
    assertEquals(MANAGER_ID, ok.get("lines").get(0).get("approvedByUserId").asLong());
    // at the list price, below cost or not, nothing is asked
    ok(201, send("POST", INVOICES, invoice(line(thin, "1", "")), clerk));
  }

  @Test
  void aCreditNoteGivesBackWhatWasChargedWithoutLimits() throws Exception {
    JsonNode note = ok(201, send("POST", INVOICES, """
        {"kind": "CREDIT_NOTE", "customerId": %d, "invoiceDate": "%s",
         "lines": [{"productId": %d, "quantity": "1", "unitPrice": "60", "discountPercent": "50",
                    "discountReasonCode": "LOYAL"}]}""".formatted(quebec, DATE, bolts), clerk));
    JsonNode line = note.get("lines").get(0);
    assertTrue(line.get("listPrice").isNull());
    assertAmount("30", line.get("lineAmount"));
  }

  @Test
  void aPinIsTheUsersOwnAndGuessingItIsThrottled() throws Exception {
    assertEquals(List.of("currentPassword:WRONG_PASSWORD"), errors(send("PUT", "/auth/me/pin",
        "{\"currentPassword\": \"nope\", \"pin\": \"1234\"}", reader)));
    assertEquals(List.of("pin:INVALID_FORMAT"), errors(send("PUT", "/auth/me/pin",
        "{\"currentPassword\": \"%s\", \"pin\": \"12a4\"}".formatted(PASSWORD), reader)));
    assertEquals(List.of("pin:INVALID_FORMAT"), errors(send("PUT", "/auth/me/pin",
        "{\"currentPassword\": \"%s\", \"pin\": \"123\"}".formatted(PASSWORD), reader)));

    String body = invoice(line(bolts, "1", "\"discountPercent\": \"20\", \"discountReasonCode\": \"LOYAL\""));
    // five wrong PINs for U5, then even the right one is refused for a while
    for (int i = 0; i < 5; i++) {
      assertEquals(List.of("approval:INVALID_APPROVAL", "lines[0].discountPercent:APPROVAL_REQUIRED"),
          errors(send("POST", INVOICES, withApproval(body, "U5", "000" + i), clerk)));
    }
    HttpResponse<String> locked = send("POST", INVOICES, withApproval(body, "U5", "5555"), clerk);
    assertEquals(429, locked.statusCode(), locked.body());
    // another approver is not affected
    ok(201, send("POST", INVOICES, withApproval(body, "U3", "4321"), clerk));

    // a PIN removed no longer approves
    assertEquals(204, send("PUT", "/auth/me/pin", "{\"currentPassword\": \"%s\", \"pin\": null}"
        .formatted(PASSWORD), reader).statusCode());
    assertEquals(List.of("approval:INVALID_APPROVAL", "lines[0].discountPercent:APPROVAL_REQUIRED"),
        errors(send("POST", INVOICES, withApproval(body, "U4", "1111"), clerk)));
    setPin(reader, "1111");
  }

  @Test
  void aPinHashedWithAWeakerSettingIsUpgradedWhenItApproves() throws Exception {
    String weak = new PasswordHasher(500).hash("4321".toCharArray());
    pinHash(MANAGER_ID, weak);
    String body = invoice(line(bolts, "1", "\"discountPercent\": \"20\", \"discountReasonCode\": \"LOYAL\""));

    ok(201, send("POST", INVOICES, withApproval(body, "U3", "4321"), clerk));

    String upgraded = pinHash(MANAGER_ID, null);
    assertTrue(upgraded.startsWith("pbkdf2-sha256$1000$"), upgraded); // the test stack's setting
    assertTrue(MySqlTestStack.FAST_HASHER.verify("4321".toCharArray(), upgraded));
    ok(201, send("POST", INVOICES, withApproval(body, "U3", "4321"), clerk));
  }

  @Test
  void reasonCodesAndLimitsAreKeptOncePerCodeAndRole() throws Exception {
    assertEquals(List.of("code:ALREADY_EXISTS"), errors(send("POST", "/pricing/reason-codes",
        "{\"code\": \"LOYAL\", \"name\": \"Again\", \"kind\": \"DISCOUNT\"}", admin)));
    assertEquals(List.of("roleId:ALREADY_EXISTS"), errors(send("POST", "/pricing/discount-limits",
        "{\"roleId\": 11}", admin)));
    assertEquals(List.of("maxLineDiscountPercent:TOO_LARGE"), errors(send("POST", "/pricing/discount-limits",
        "{\"roleId\": 13, \"maxLineDiscountPercent\": \"120\"}", admin)));
    // two decimals, though the column (a PERCENT, §35.6) holds six
    assertEquals(List.of("maxLineDiscountPercent:TOO_MANY_DECIMALS"), errors(send("POST",
        "/pricing/discount-limits", "{\"roleId\": 13, \"maxLineDiscountPercent\": \"10.125\"}", admin)));
    // a clerk may read neither
    assertEquals(403, send("GET", "/pricing/reason-codes/1", null, clerk).statusCode());
  }

  // ---- helpers ----

  /** Sets a user's PIN hash when given one; answers the stored hash. */
  private static String pinHash(long userId, String hash) throws SQLException {
    try (Connection c = stack.dataSource().getConnection()) {
      if (hash != null) {
        try (PreparedStatement ps = c.prepareStatement("UPDATE users SET pin_hash = ? WHERE id = ?")) {
          ps.setString(1, hash);
          ps.setLong(2, userId);
          assertEquals(1, ps.executeUpdate());
        }
        c.commit();
      }
      try (PreparedStatement ps = c.prepareStatement("SELECT pin_hash FROM users WHERE id = ?")) {
        ps.setLong(1, userId);
        try (ResultSet rs = ps.executeQuery()) {
          rs.next();
          return rs.getString(1);
        }
      }
    }
  }

  private static void setPin(String token, String pin) throws Exception {
    HttpResponse<String> r = send("PUT", "/auth/me/pin",
        "{\"currentPassword\": \"%s\", \"pin\": \"%s\"}".formatted(PASSWORD, pin), token);
    assertEquals(204, r.statusCode(), r.body());
  }

  private static String invoice(String line) {
    return """
        {"customerId": %d, "invoiceDate": "%s", "lines": [%s]}""".formatted(quebec, DATE, line);
  }

  private static String line(long product, String quantity, String more) {
    return "{\"productId\": %d, \"quantity\": \"%s\"%s}".formatted(product, quantity,
        more.isEmpty() ? "" : ", " + more);
  }

  private static String withApproval(String body, String userNo, String pin) {
    return body.replaceFirst("\\{", "{\"approval\": {\"userNo\": \"%s\", \"pin\": \"%s\"}, ".formatted(userNo,
        pin));
  }

  private static long product(String no, String name, String price, String cost, long category) throws Exception {
    return id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "%s", "name": "%s", "unitAmount": "%s", "unitCost": "%s", "currencyId": %d,
         "unitOfMeasureId": %d, "productCategoryId": %d, "taxCategoryCode": "STANDARD"}"""
        .formatted(no, name, price, cost, cad, unit, category), admin)));
  }

  private static HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
    return stack.send(method, path, body, token);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static long id(JsonNode row) {
    return row.get("id").asLong();
  }

  private static long version(JsonNode row) {
    return row.get("version").asLong();
  }

  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":"
        + e.get("code").asText()));
    return out.stream().sorted().toList();
  }

  private static void assertAmount(String expected, JsonNode value) {
    assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(value.asText())),
        "expected " + expected + ", was " + value);
  }
}
