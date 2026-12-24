package com.lesconstructionssapete.stempyerpserver.modules.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesModule;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationController;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesModule;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffModule;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;

/**
 * Approvals at the till (docs/ARCHITECTURE.md §33.15 step 4f) against MySQL:
 * the POS role's limits, discounts and price overrides within them or
 * approved by a supervisor's employee number and PIN, what was approved kept
 * while it doesn't grow, the cart's discount spread and posted, and voids,
 * copies, paid-outs and no-sales approved for a cashier without the
 * permission.
 */
class PosApprovalsMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PIN = "1234";
  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2;
  /** U1 admin; U2 the store's account. */
  private static final long U1 = 2, U2 = 3;
  private static final long SITE = 10, YARD = 1;
  private static final String CARTS = PosCartController.CARTS_PATH;
  private static final String DRAWER = PosDrawerController.DRAWER_PATH;
  private static final String JOURNAL = PosReceiptController.JOURNAL_PATH;

  private static MySqlTestStack stack;
  private static String admin;
  private static long store, supervisor, cashier, clerk, till, expense, cash;
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosApprovalsMySqlTest.class, AuthSettings.defaults(), PosApprovalsMySqlTest::seed);
    for (String u : List.of("U1", "STORE")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\": \"%s\"}"
        .formatted(LocalDate.now().withDayOfYear(1)), admin));
    till = stack.idOf("gl_accounts", "account_no", ACME, "1015");
    expense = stack.idOf("gl_accounts", "account_no", ACME, "5100");
    cash = stack.idOf("tender_types", ACME, "CASH");
    supervisor = stack.idOf("pos_roles", ACME, "SUPERVISOR");
    cashier = stack.idOf("pos_roles", ACME, "CASHIER");
    // a clerk: 10 % off a line, 5 % off the sale, prices up to 10 % below the list, never below cost
    clerk = id(ok(201, send("POST", StaffModule.POS_ROLES_PATH, """
        {"code": "CLERK", "name": "Clerk", "permissions": ["pos.sale.make"], "maxLineDiscountPercent": 10,
         "maxDocumentDiscountPercent": "5", "mayOverridePrice": true, "maxPriceOverridePercent": 10,
         "maySellBelowCost": false}""", admin)));
    long cad = stack.idOf("currencies", ACME, "CAD");
    long walkIn = id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "Walk-in", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4"}"""
        .formatted(cad), admin)));
    store = id(ok(201, send("POST", PosModule.STORES_PATH, """
        {"code": "MILL", "name": "Sawmill counter", "siteId": %d, "walkInCustomerId": %d}"""
        .formatted(SITE, walkIn), admin)));
    ok(201, send("POST", DevicesModule.STORE_ACCOUNTS_PATH, "{\"userId\": %d, \"siteId\": %d}".formatted(U2, SITE),
        admin));
    for (String[] r : List.of(new String[] {"MISTAKE", "VOID"}, new String[] {"DISC", "DISCOUNT"},
        new String[] {"MATCH", "PRICE_OVERRIDE"}, new String[] {"PAYOUT", "PAID_OUT"},
        new String[] {"NOSALE", "NO_SALE"})) {
      ok(201, send("POST", "/pricing/reason-codes", "{\"code\": \"%s\", \"name\": \"%s\", \"kind\": \"%s\"}"
          .formatted(r[0], r[0], r[1]), admin));
    }
    sql("UPDATE reason_codes SET gl_account_id = ? WHERE company_id = ? AND code = 'PAYOUT'", expense, ACME);
    long unit = stack.idOf("units_of_measure", ACME, "UN");
    long category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\": \"LUMBER\", \"description\": \"Lumber\"}", admin)));
    long plank = id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "P-1", "name": "2x6x12", "type": "INVENTORY", "unitAmount": "10.00", "unitCost": "6.00",
         "currencyId": %d, "unitOfMeasureId": %d, "productCategoryId": %d, "isEnabled": true}"""
        .formatted(cad, unit, category), admin)));
    ok(201, send("POST", "/masterdata/products", """
        {"productNo": "P-2", "name": "Cutting", "type": "SERVICE", "unitAmount": "2.50", "currencyId": %d,
         "unitOfMeasureId": %d, "productCategoryId": %d, "isEnabled": true}""".formatted(cad, unit, category),
        admin));
    long journal = id(ok(201, send("POST", "/inventory/journals", """
        {"postingDate": "%s", "description": "Opening", "lines": [{"lineType": "OPENING", "productId": %d,
         "locationId": %d, "quantity": "100", "unitCost": "6.00"}]}""".formatted(LocalDate.now(), plank, YARD),
        admin)));
    ok(200, send("POST", "/inventory/journals/" + journal + "/post", null, admin));
    for (String[] p : List.of(new String[] {"R-1", "468.74"}, new String[] {"R-2", "12.99"},
        new String[] {"R-3", "20.00"})) {
      ok(201, send("POST", "/masterdata/products", """
          {"productNo": "%s", "name": "%s", "type": "SERVICE", "unitAmount": "%s", "currencyId": %d,
           "unitOfMeasureId": %d, "productCategoryId": %d, "isEnabled": true}"""
          .formatted(p[0], p[0], p[1], cad, unit, category), admin));
    }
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
                           address_line1, city, province_code, postal_code, country_code, is_enabled, created_at,
                           updated_at) VALUES
          (10, 2, 'STORE', 'Sawmill counter', 'STORE', 1, 2, 2, 0, '12 rang du Moulin', 'Lac-Etchemin', 'QC',
           'G0R 1S0', 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.st().execute("""
        INSERT INTO locations (id, company_id, site_id, code, name, purpose, is_sellable, negative_policy,
                               created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 2, 10, 'MILL-YARD', 'Yard', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
  }

  // ---- limits ----

  @Test
  void aPosRolesLimitsAreCheckedAndShownAtSignIn() throws Exception {
    assertEquals(List.of("maxDocumentDiscountPercent:TOO_SMALL", "maxLineDiscountPercent:TOO_LARGE",
        "maxPriceOverridePercent:TOO_MANY_DECIMALS"), errors(send("POST", StaffModule.POS_ROLES_PATH, """
            {"code": "BAD", "name": "Bad", "maxLineDiscountPercent": 101, "maxDocumentDiscountPercent": -1,
             "maxPriceOverridePercent": "1.234"}""", admin)));
    JsonNode role = ok(200, send("GET", StaffModule.POS_ROLES_PATH + "/" + clerk, null, admin));
    assertAmount("10.00", role.get("maxLineDiscountPercent"));
    assertTrue(role.get("mayOverridePrice").asBoolean());
    assertFalse(role.get("maySellBelowCost").asBoolean());

    Till boss = openTill();
    JsonNode limits = signInAnswer(boss, clerk).get("employee").get("limits");
    assertFalse(limits.get("unlimited").asBoolean());
    assertAmount("10.00", limits.get("maxLineDiscountPercent"));
    assertAmount("5.00", limits.get("maxDocumentDiscountPercent"));
    assertTrue(limits.get("mayOverridePrice").asBoolean());
    assertAmount("10.00", limits.get("maxPriceOverridePercent"));
    assertFalse(limits.get("maySellBelowCost").asBoolean());
    assertTrue(signInAnswer(boss, supervisor).get("employee").get("limits").get("unlimited").asBoolean());
    JsonNode none = signInAnswer(boss, cashier).get("employee").get("limits");
    assertAmount("0.00", none.get("maxLineDiscountPercent"));
    assertFalse(none.get("mayOverridePrice").asBoolean());
  }

  @Test
  void aLineDiscountAboveTheLimitTakesAnApprovalThatStaysWhileItDoesntGrow() throws Exception {
    Till boss = openTill();
    Till t = signIn(boss, clerk);
    Till other = signIn(boss, cashier);
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    JsonNode cart = scan(t, id, "P-1");
    long line = id(cart.get("lines").get(0));

    // within the clerk's 10 %: a reason, no approval
    assertEquals(List.of("lines[0].discountReasonCode:REQUIRED"), errors(patch(t, cart,
        "\"lines\": [{\"id\": %d, \"discountPercent\": 5}]".formatted(line))));
    cart = ok(200, patch(t, cart, "\"lines\": [{\"id\": %d, \"discountPercent\": 5, \"discountReasonCode\": \"DISC\"}]"
        .formatted(line))).get("cart");
    assertAmount("9.50", cart.get("lines").get(0).get("lineAmount"));
    assertTrue(cart.get("lines").get(0).get("approvedByEmployeeId").isNull());

    // 20 %: above it, the refusal names the figures
    String twenty = "\"lines\": [{\"id\": %d, \"discountPercent\": 20, \"discountReasonCode\": \"DISC\"}]"
        .formatted(line);
    HttpResponse<String> refused = patch(t, cart, twenty);
    assertEquals(List.of("lines[0].discountPercent:APPROVAL_REQUIRED"), errors(refused));
    JsonNode params = MySqlTestStack.json(refused).get("errors").get(0).get("params");
    assertEquals("LINE_DISCOUNT", params.get("what").asText());
    assertAmount("20.00", params.get("value"));
    assertAmount("10.00", params.get("limit"));

    // a wrong PIN, then a cashier whose limits don't cover it either
    assertEquals(List.of("approval:INVALID_APPROVAL"), errors(patch(t, cart, twenty + ", " + approval(boss, "9999"))));
    assertEquals(List.of("approval:APPROVER_LIMIT_EXCEEDED", "lines[0].discountPercent:APPROVAL_REQUIRED"),
        errors(patch(t, cart, twenty + ", " + approval(other, PIN))));
    // the supervisor approves (at the same version: the refusals saved nothing), on the line and in the history
    cart = ok(200, patch(t, cart, twenty + ", " + approval(boss, PIN))).get("cart");
    assertEquals(boss.employeeId(), cart.get("lines").get(0).get("approvedByEmployeeId").asLong());
    assertAmount("8.00", cart.get("lines").get(0).get("lineAmount"));
    assertTrue(history(id).contains("APPROVED"), history(id).toString());

    // another unit at the same 20 % keeps it; 25 % asks again
    cart = scan(t, id, "P-1");
    assertAmount("2", cart.get("lines").get(0).get("quantity"));
    assertEquals(boss.employeeId(), cart.get("lines").get(0).get("approvedByEmployeeId").asLong());
    assertEquals(List.of("lines[0].discountPercent:APPROVAL_REQUIRED"), errors(patch(t, cart,
        "\"lines\": [{\"id\": %d, \"discountPercent\": 25, \"discountReasonCode\": \"DISC\"}]".formatted(line))));

    // the supervisor's own limits cover anything, without an approval
    Till bossOnCart = signIn(boss, supervisor);
    ok(200, patch(bossOnCart, cart,
        "\"lines\": [{\"id\": %d, \"discountPercent\": 25, \"discountReasonCode\": \"DISC\"}]".formatted(line)));
  }

  @Test
  void belowCostTakesAnApprovalWithoutTellingTheCost() throws Exception {
    Till boss = openTill();
    long role = id(ok(201, send("POST", StaffModule.POS_ROLES_PATH, """
        {"code": "LEAD", "name": "Lead", "permissions": ["pos.sale.make"], "maxLineDiscountPercent": 50}""",
        admin)));
    Till t = signIn(boss, role);
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    JsonNode cart = scan(t, id, "P-1");
    // 45 % off 10.00 is 5.50, below the 6.00 it costs
    HttpResponse<String> refused = patch(t, cart,
        "\"lines\": [{\"id\": %d, \"discountPercent\": 45, \"discountReasonCode\": \"DISC\"}]"
            .formatted(id(cart.get("lines").get(0))));
    assertEquals(List.of("lines[0].unitPrice:APPROVAL_REQUIRED"), errors(refused));
    JsonNode params = MySqlTestStack.json(refused).get("errors").get(0).get("params");
    assertEquals("BELOW_COST", params.get("what").asText());
    assertFalse(params.has("value") || params.has("limit"), params.toString());
    // 35 % is 6.50: above the cost, within the limit
    ok(200, patch(t, cart, "\"lines\": [{\"id\": %d, \"discountPercent\": 35, \"discountReasonCode\": \"DISC\"}]"
        .formatted(id(cart.get("lines").get(0)))));
  }

  @Test
  void aPriceOverrideTakesAReasonAndStaysThroughRepricing() throws Exception {
    Till boss = openTill();
    Till t = signIn(boss, clerk);
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    JsonNode cart = scan(t, id, "P-1");
    long line = id(cart.get("lines").get(0));
    assertEquals(List.of("lines[0].priceOverrideReasonCode:REQUIRED"), errors(patch(t, cart,
        "\"lines\": [{\"id\": %d, \"unitPrice\": \"9.50\"}]".formatted(line))));
    assertEquals(List.of("lines[0].unitPrice:APPROVAL_REQUIRED"), errors(patch(t, cart,
        "\"lines\": [{\"id\": %d, \"unitPrice\": \"8.00\", \"priceOverrideReasonCode\": \"MATCH\"}]"
            .formatted(line))));
    cart = ok(200, patch(t, cart, ("\"lines\": [{\"id\": %d, \"unitPrice\": \"9.50\", \"priceOverrideReasonCode\": "
        + "\"MATCH\"}]").formatted(line))).get("cart");
    assertAmount("9.50", cart.get("lines").get(0).get("unitPrice"));

    // suspended and resumed, the cart is repriced: the override stays
    ok(200, pos("POST", CARTS + "/" + id + "/suspend", t, null));
    cart = ok(200, pos("POST", CARTS + "/" + id + "/resume", t, null)).get("cart");
    assertAmount("9.50", cart.get("lines").get(0).get("unitPrice"));
    assertEquals("MATCH", cart.get("lines").get(0).get("priceOverrideReasonCode").asText());

    // without its reason, the line follows the list price again
    cart = ok(200, patch(t, cart, "\"lines\": [{\"id\": %d, \"priceOverrideReasonCode\": null}]".formatted(line)))
        .get("cart");
    assertAmount("10.00", cart.get("lines").get(0).get("unitPrice"));
  }

  @Test
  void theCartsDiscountIsSpreadOverTheLinesAndPosted() throws Exception {
    Till boss = openTill();
    sql("UPDATE workstations SET receipt_printer_width = 'MM_80' WHERE id = ?", boss.workstationId());
    Till t = signIn(boss, clerk);
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    scan(t, id, "P-1");
    JsonNode cart = scan(t, id, "P-2");
    assertEquals(List.of("discountPercent:APPROVAL_REQUIRED"), errors(patch(t, cart,
        "\"discountPercent\": 6, \"discountReasonCode\": \"DISC\"")));
    // 4 % of 12.50: 0.40 on the plank, 0.10 on the cut
    cart = ok(200, patch(t, cart, "\"discountPercent\": 4, \"discountReasonCode\": \"DISC\"")).get("cart");
    assertAmount("0.50", cart.get("orderDiscountTotal"));
    assertAmount("0.40", cart.get("lines").get(0).get("orderDiscountAmount"));
    assertAmount("0.10", cart.get("lines").get(1).get("orderDiscountAmount"));
    assertAmount("12.00", cart.get("subtotal"));
    assertTrue(cart.get("discountApprovedByEmployeeId").isNull());

    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, "{\"tenderTypeId\": %d, \"amount\": \"20.00\"}"
        .formatted(cash)));
    cart = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart");
    JsonNode invoice = ok(200, send("GET", SalesModule.POSTED_INVOICES_PATH + "/" + cart.get("invoiceId").asLong(),
        null, admin));
    assertAmount("0.50", invoice.get("orderDiscountTotal"));
    assertAmount("12.00", invoice.get("subtotal"));

    JsonNode receipt = ok(200, pos("POST", CARTS + "/" + id + "/receipts", t, null));
    assertAmount("4", receipt.get("receipt").get("discountPercent"));
    assertAmount("0.50", receipt.get("receipt").get("discount"));
    String plain = receipt.get("layout").get("plain").asText();
    assertTrue(plain.contains("Remise sur la vente 4 %"), plain);

    JsonNode row = null;
    for (JsonNode r : ok(200, pos("GET", JOURNAL, boss, null)).get("data")) {
      row = id(r) == id ? r : row;
    }
    assertTrue(row != null, "the cart is in the journal");
    assertAmount("0.50", row.get("discountTotal"));
    assertFalse(row.get("discountsApproved").asBoolean());
  }

  @Test
  void anApprovedPercentageStaysWhateverTheCentsRoundTo() throws Exception {
    Till boss = openTill();
    Till t = signIn(boss, clerk);
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    JsonNode cart = scan(t, id, "R-1");
    cart = ok(200, patch(t, cart, "\"discountPercent\": 20, \"discountReasonCode\": \"DISC\", "
        + approval(boss, PIN))).get("cart");
    assertAmount("93.75", cart.get("orderDiscountTotal"));
    // 96.35 of 481.73 is a hair more than 93.75 of 468.74: still 20 %
    cart = scan(t, id, "R-2");
    assertAmount("96.35", cart.get("orderDiscountTotal"));
    assertEquals(boss.employeeId(), cart.get("discountApprovedByEmployeeId").asLong());
    // the clerk's own 5 % is 24.09 of 481.73, 5.0007 %: within the limit, as a percentage or an amount
    ok(200, pos("POST", CARTS + "/" + id + "/suspend", t, null));
    id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    scan(t, id, "R-1");
    cart = scan(t, id, "R-2");
    cart = ok(200, patch(t, cart, "\"discountPercent\": 5, \"discountReasonCode\": \"DISC\"")).get("cart");
    assertTrue(cart.get("discountApprovedByEmployeeId").isNull());
    cart = ok(200, patch(t, cart, "\"discountPercent\": null, \"discountAmount\": \"24.09\"")).get("cart");
    assertEquals(List.of("discountAmount:APPROVAL_REQUIRED"), errors(patch(t, cart,
        "\"discountAmount\": \"24.10\"")));
  }

  @Test
  void whatIsBroughtBackDoesntCountInTheCartsDiscount() throws Exception {
    Till boss = openTill();
    long id = id(ok(201, pos("POST", CARTS, boss, "{}")).get("cart"));
    JsonNode cart = scan(boss, id, "R-3");
    // more brought back than sold: the cart's subtotal is below zero
    cart = ok(200, pos("POST", CARTS + "/" + id + "/returns", boss,
        "{\"lines\": [{\"code\": \"R-1\", \"quantity\": 1}]}")).get("cart");
    Till t = signIn(boss, clerk);
    cart = ok(200, patch(t, cart, "\"discountAmount\": \"1.00\", \"discountReasonCode\": \"DISC\"")).get("cart");
    assertAmount("1.00", cart.get("orderDiscountTotal"));
    HttpResponse<String> refused = patch(t, cart, "\"discountAmount\": \"10.00\"");
    assertEquals(List.of("discountAmount:APPROVAL_REQUIRED"), errors(refused));
    assertAmount("50.00", MySqlTestStack.json(refused).get("errors").get(0).get("params").get("value"));
  }

  @Test
  void aPriceThatDroppedIsApprovedOnAScanAndOnAResume() throws Exception {
    Till boss = openTill();
    long unit = stack.idOf("units_of_measure", ACME, "UN");
    long product = id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "DROP", "name": "Drop", "type": "SERVICE", "unitAmount": "100.00", "currencyId": %d,
         "unitOfMeasureId": %d, "productCategoryId": %d, "isEnabled": true}"""
        .formatted(stack.idOf("currencies", ACME, "CAD"), unit,
            stack.idOf("product_categories", "code", ACME, "LUMBER")), admin)));
    Till t = signIn(boss, clerk);
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    JsonNode cart = scan(t, id, "DROP");
    ok(200, patch(t, cart, "\"lines\": [{\"id\": %d, \"discountPercent\": 20, \"discountReasonCode\": \"DISC\"}], "
        .formatted(id(cart.get("lines").get(0))) + approval(boss, PIN)));

    price(product, "90.00");
    String scans = "{\"scans\": [{\"code\": \"DROP\"}]";
    String path = CARTS + "/" + id;
    assertEquals(List.of("lines[0].discountPercent:APPROVAL_REQUIRED"), errors(pos("POST", path + "/scans", t,
        scans + "}")));
    assertEquals(List.of("approval:INVALID_APPROVAL"), errors(pos("POST", path + "/scans", t,
        scans + ", " + approval(boss, "0000") + "}")));
    // the PIN is no part of the key: a retry without it is the same request
    Map<String, String> key = Map.of(DeviceKeys.HEADER, t.key(), "Idempotency-Key", UUID.randomUUID().toString());
    ok(200, stack.send("POST", path + "/scans", scans + ", " + approval(boss, PIN) + "}", t.token(), ACME, key));
    cart = ok(200, stack.send("POST", path + "/scans", scans + "}", t.token(), ACME, key)).get("cart");
    assertAmount("2", cart.get("lines").get(0).get("quantity"));
    assertAmount("90.00", cart.get("lines").get(0).get("unitPrice"));
    assertEquals(boss.employeeId(), cart.get("lines").get(0).get("approvedByEmployeeId").asLong());

    ok(200, pos("POST", path + "/suspend", t, null));
    price(product, "80.00");
    assertEquals(List.of("lines[0].discountPercent:APPROVAL_REQUIRED"), errors(pos("POST", path + "/resume", t,
        null)));
    assertEquals("SUSPENDED", ok(200, pos("GET", path, t, null)).get("cart").get("status").asText());
    cart = ok(200, pos("POST", path + "/resume", t, "{" + approval(boss, PIN) + "}")).get("cart");
    assertEquals("OPEN", cart.get("status").asText());
    assertAmount("80.00", cart.get("lines").get(0).get("unitPrice"));
    assertEquals(boss.employeeId(), cart.get("lines").get(0).get("approvedByEmployeeId").asLong());
  }

  // ---- what a cashier hasn't the permission for ----

  @Test
  void aCashierVoidsWithASupervisorsApproval() throws Exception {
    Till boss = openTill();
    Till t = signIn(boss, cashier);
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    scan(t, id, "P-1");
    String body = "{\"reasonCode\": \"MISTAKE\"";
    assertCode(403, "PERMISSION_DENIED", pos("POST", CARTS + "/" + id + "/void", t, body + "}"));
    assertEquals(List.of("approval:INVALID_APPROVAL"), errors(pos("POST", CARTS + "/" + id + "/void", t,
        body + ", " + approval(boss, "0000") + "}")));
    JsonNode voided = ok(200, pos("POST", CARTS + "/" + id + "/void", t, body + ", " + approval(boss, PIN) + "}"))
        .get("cart");
    assertEquals("VOIDED", voided.get("status").asText());
    assertEquals(t.employeeId(), voided.get("voidedByEmployeeId").asLong());
    assertEquals(boss.employeeId(), voided.get("voidApprovedByEmployeeId").asLong());
  }

  @Test
  void aCashierReprintsPaysOutAndOpensTheDrawerWithAnApproval() throws Exception {
    Till boss = openTill();
    Till t = signIn(boss, cashier);
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    scan(t, id, "P-2");
    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, "{\"tenderTypeId\": %d, \"amount\": \"5.00\"}"
        .formatted(cash)));
    ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}"));
    String receipts = CARTS + "/" + id + "/receipts";
    ok(200, pos("POST", receipts, t, null));
    assertCode(403, "PERMISSION_DENIED", pos("POST", receipts, t, null));
    JsonNode copy = ok(200, pos("POST", receipts, t, "{" + approval(boss, PIN) + "}")).get("print");
    assertTrue(copy.get("copy").asBoolean());
    assertEquals(t.employeeId(), copy.get("employeeId").asLong());
    assertEquals(boss.employeeId(), copy.get("approvedByEmployeeId").asLong());

    String paidOut = "{\"amount\": 5, \"reasonCode\": \"PAYOUT\"";
    assertCode(403, "PERMISSION_DENIED", pos("POST", DRAWER + "/paid-outs", t, paidOut + "}"));
    JsonNode out = ok(201, pos("POST", DRAWER + "/paid-outs", t, paidOut + ", " + approval(boss, PIN) + "}"));
    assertEquals(t.employeeId(), out.get("employee").get("id").asLong());
    assertEquals(boss.employeeId(), out.get("approvedBy").get("id").asLong());
    assertCode(403, "PERMISSION_DENIED", pos("POST", DRAWER + "/no-sales", t, "{\"reasonCode\": \"NOSALE\"}"));
    JsonNode noSale = ok(201, pos("POST", DRAWER + "/no-sales", t, "{\"reasonCode\": \"NOSALE\", "
        + approval(boss, PIN) + "}"));
    assertEquals(boss.employeeId(), noSale.get("approvedBy").get("id").asLong());
    // the supervisor needs no approval, and one sent is ignored
    assertTrue(ok(201, pos("POST", DRAWER + "/no-sales", boss, "{\"reasonCode\": \"NOSALE\", "
        + approval(t, "0000") + "}")).get("approvedBy").isNull());
  }

  // ---- helpers ----

  private record Till(long workstationId, String key, long registerId, String token, String employeeNo,
      long employeeId) {
  }

  private static String approval(Till approver, String pin) {
    return "\"approval\": {\"employeeNo\": \"%s\", \"pin\": \"%s\"}".formatted(approver.employeeNo(), pin);
  }

  /** PATCH the cart at its version with these fields. */
  private static HttpResponse<String> patch(Till t, JsonNode cart, String fields) throws Exception {
    return pos("PATCH", CARTS + "/" + id(cart), t, "{\"version\": %d, %s}".formatted(cart.get("version").asLong(),
        fields));
  }

  private static JsonNode scan(Till t, long cart, String code) throws Exception {
    return ok(200, pos("POST", CARTS + "/" + cart + "/scans", t, "{\"scans\": [{\"code\": \"%s\"}]}"
        .formatted(code))).get("cart");
  }

  /** The product's price, as if it had always been so. */
  private static void price(long product, String unitPrice) throws SQLException {
    sql("UPDATE product_prices SET unit_price = ? WHERE product_id = ?", new BigDecimal(unitPrice), product);
    sql("UPDATE products SET unit_amount = ? WHERE id = ?", new BigDecimal(unitPrice), product);
  }

  private static List<String> history(long cart) throws Exception {
    List<String> actions = new ArrayList<>();
    ok(200, send("GET", PosModule.TRANSACTIONS_PATH + "/" + cart + "/history", null, admin)).get("data")
        .forEach(h -> actions.add(h.get("action").asText()));
    return actions;
  }

  /** A paired workstation of the store with a register on the till account, a supervisor signed in, its drawer open. */
  private static Till openTill() throws Exception {
    String code = "C" + (++codes);
    JsonNode w = ok(201, send("POST", WorkstationController.PATH, "{\"code\": \"%s\", \"siteId\": %d}"
        .formatted(code, SITE), admin));
    long workstation = id(w);
    String key = ok(200, send("POST", WorkstationController.PATH + "/" + workstation + "/pair", """
        {"version": %d, "installId": "%s", "host": "%s", "platform": "win", "clientVersion": "1.0"}"""
        .formatted(w.get("version").asLong(), UUID.randomUUID(), code), admin)).get("deviceKey").asText();
    sql("UPDATE workstations SET cash_drawer = 'RECEIPT_PRINTER' WHERE id = ?", workstation);
    long register = id(ok(201, send("POST", PosModule.REGISTERS_PATH, """
        {"code": "%s", "name": "Till", "storeId": %d, "workstationId": %d, "cashAccountId": %d}"""
        .formatted(code, store, workstation, till), admin)));
    Till t = signIn(new Till(workstation, key, register, null, null, 0), supervisor);
    ok(200, pos("POST", DRAWER + "/open", t, null));
    return t;
  }

  /** Another employee with this POS role signed in on the same workstation. */
  private static Till signIn(Till t, long posRole) throws Exception {
    JsonNode answer = signInAnswer(t, posRole);
    JsonNode employee = answer.get("employee");
    return new Till(t.workstationId(), t.key(), t.registerId(), answer.get("token").asText(),
        employee.get("employeeNo").asText(), id(employee));
  }

  private static JsonNode signInAnswer(Till t, long posRole) throws Exception {
    String employeeNo = "E" + (++codes);
    long employee = id(ok(201, send("POST", StaffModule.EMPLOYEES_PATH, """
        {"employeeNo": "%s", "name": "%s", "homeSiteId": %d, "posRoleId": %d}"""
        .formatted(employeeNo, employeeNo, SITE, posRole), admin)));
    ok(200, send("POST", StaffModule.EMPLOYEES_PATH + "/" + employee + "/pin", "{\"pin\": \"" + PIN + "\"}", admin));
    String account = stack.login("STORE", PASSWORD);
    return ok(200, stack.send("POST", "/pos/sign-in", """
        {"employeeNo": "%s", "pin": "%s"}""".formatted(employeeNo, PIN), account, ACME,
        Map.of(DeviceKeys.HEADER, t.key())));
  }

  private static HttpResponse<String> pos(String method, String path, Till t, String body) throws Exception {
    Map<String, String> headers = new HashMap<>();
    headers.put(DeviceKeys.HEADER, t.key());
    return stack.send(method, path, body, t.token(), ACME, headers);
  }

  private static void sql(String sql, Object... params) throws SQLException {
    try (var c = stack.dataSource().getConnection(); var ps = c.prepareStatement(sql)) {
      for (int i = 0; i < params.length; i++) {
        ps.setObject(i + 1, params[i]);
      }
      assertTrue(ps.executeUpdate() > 0, sql);
      if (!c.getAutoCommit()) {
        c.commit();
      }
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

  private static void assertAmount(String expected, JsonNode actual) {
    assertTrue(actual != null && !actual.isNull(), "missing " + expected);
    assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(actual.asText())),
        "expected " + expected + " but was " + actual);
  }

  private static void assertCode(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), code + ": " + r.body());
    assertEquals(code, MySqlTestStack.json(r).get("code").asText(), r.body());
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
