package com.lesconstructionssapete.stempyerpserver.modules.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * Price adjustments and past prices (docs/ARCHITECTURE.md §33.10, §33.15
 * step 5c) against MySQL: the drop in price of the units still held credited
 * as a PRICE credit without stock, refunded to the receipt's tenders, again
 * after a second drop, later returns giving back the adjusted price; its
 * refusals and its window; a post-void after it; a sale line at the price of
 * a past date, with its reason, its approval, kept through a resume, never
 * merged into by a scan, checked against the cost, posted with its date.
 */
class PosPricesMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PIN = "1234";
  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2;
  /** U1 admin; U2 the store's account. */
  private static final long U1 = 2, U2 = 3;
  private static final long SITE = 10, YARD = 1;
  private static final String CARTS = PosCartController.CARTS_PATH;
  private static final String RECEIPTS = PosReturnController.RECEIPTS_PATH;
  private static final String DRAWER = PosDrawerController.DRAWER_PATH;

  private static MySqlTestStack stack;
  private static String admin;
  private static long store, walkIn, supervisor, cashier, historian;
  private static long till, receivables;
  private static long cash, visa;
  private static long adjusted, voided, refused, dated;
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosPricesMySqlTest.class, AuthSettings.defaults(), PosPricesMySqlTest::seed);
    for (String u : List.of("U1", "STORE")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\": \"%s\"}"
        .formatted(LocalDate.now().withDayOfYear(1)), admin));
    till = account("1015");
    receivables = account("1200");
    cash = stack.idOf("tender_types", ACME, "CASH");
    visa = stack.idOf("tender_types", ACME, "VISA");
    supervisor = stack.idOf("pos_roles", ACME, "SUPERVISOR");
    cashier = stack.idOf("pos_roles", ACME, "CASHIER");
    historian = id(ok(201, send("POST", StaffModule.POS_ROLES_PATH, """
        {"code": "HISTORY", "name": "Past prices", "permissions": ["pos.sale.make", "pos.price.historical"]}""",
        admin)));
    for (String[] r : new String[][] {{"PROMO", "DISCOUNT"}, {"OLDAD", "PAST_PRICE"}, {"MISTAKE", "VOID"}}) {
      ok(201, send("POST", "/pricing/reason-codes", "{\"code\": \"%s\", \"name\": \"%s\", \"kind\": \"%s\"}"
          .formatted(r[0], r[0], r[1]), admin));
    }
    long cad = stack.idOf("currencies", ACME, "CAD");
    walkIn = id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "Walk-in", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4"}"""
        .formatted(cad), admin)));
    store = id(ok(201, send("POST", PosModule.STORES_PATH, """
        {"code": "MILL", "name": "Sawmill counter", "siteId": %d, "walkInCustomerId": %d}"""
        .formatted(SITE, walkIn), admin)));
    assertEquals(14, ok(200, send("GET", PosModule.STORES_PATH + "/" + store, null, admin))
        .get("priceAdjustmentDays").asInt(), "the default window");
    ok(201, send("POST", DevicesModule.STORE_ACCOUNTS_PATH, "{\"userId\": %d, \"siteId\": %d}".formatted(U2, SITE),
        admin));
    long unit = stack.idOf("units_of_measure", ACME, "UN");
    long category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\": \"LUMBER\", \"description\": \"Lumber\"}", admin)));
    adjusted = product("A-1", "Plank", "10.00", cad, unit, category);
    voided = product("A-2", "Board", "10.00", cad, unit, category);
    refused = product("A-3", "Stud", "10.00", cad, unit, category);
    dated = product("H-1", "Deck", "15.00", cad, unit, category);
    ok(200, send("PATCH", "/masterdata/products/" + dated, "{\"version\": %d, \"unitCost\": \"13.00\"}"
        .formatted(ok(200, send("GET", "/masterdata/products/" + dated, null, admin)).get("version").asLong()), admin));
    long journal = id(ok(201, send("POST", "/inventory/journals", """
        {"postingDate": "%s", "description": "Opening", "lines": [
         {"lineType": "OPENING", "productId": %d, "locationId": %d, "quantity": "100", "unitCost": "4.00"},
         {"lineType": "OPENING", "productId": %d, "locationId": %d, "quantity": "100", "unitCost": "4.00"},
         {"lineType": "OPENING", "productId": %d, "locationId": %d, "quantity": "100", "unitCost": "4.00"},
         {"lineType": "OPENING", "productId": %d, "locationId": %d, "quantity": "100", "unitCost": "13.00"}]}"""
        .formatted(LocalDate.now(), adjusted, YARD, voided, YARD, refused, YARD, dated, YARD), admin)));
    ok(200, send("POST", "/inventory/journals/" + journal + "/post", null, admin));
    // the deck: 12.00 until six days ago, 15.00 since
    LocalDate today = LocalDate.now();
    sql("UPDATE product_prices SET unit_price = 12.00, starts_on = ?, ends_on = ? WHERE product_id = ?",
        today.minusDays(30), today.minusDays(6), dated);
    sql("""
        INSERT INTO product_prices (company_id, product_id, price_type, unit_price, price_unit_id, starts_on,
          ends_on, source_type, source_id, created_at, created_by) VALUES
          (?, ?, 'REGULAR', 15.00, (SELECT price_unit_id FROM products p WHERE p.id = ?), ?, NULL,
            'PRICE_CHANGE', NULL, UTC_TIMESTAMP(), ?)""",
        ACME, dated, dated, today.minusDays(5), U1);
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
          (1, 2, 10, 'MILL-YARD', 'Yard', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (2, 2, 10, 'MILL-BACK', 'Back room', 'DEFECTIVE', FALSE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(),
           UTC_TIMESTAMP())""");
  }


  // ---- price adjustments ----

  @Test
  void aPriceAdjustmentCreditsTheDropOnWhatIsStillHeld() throws Exception {
    Till sup = openTill(supervisor);
    Till desk = signIn(sup, cashier);
    // 3 planks at 10.00: 34.49 in cash (34.50)
    Sold sold = sell(sup, "A-1", "3", pay(cash, "34.50"));
    assertEquals("34.49", sold.total());
    // one back at 11.50: two held
    long back = id(ok(201, pos("POST", CARTS, sup, "{}")).get("cart"));
    ok(200, pos("POST", CARTS + "/" + back + "/returns", sup, """
        {"lines": [{"lineId": %d}]}""".formatted(sold.lineId())));
    ok(200, pos("POST", CARTS + "/" + back + "/payments", sup, pay(cash, "11.50")));
    ok(200, pos("POST", CARTS + "/" + back + "/complete", sup, "{}"));

    // the price drops to 8.00
    price(adjusted, "8.00");
    long adj = id(ok(201, pos("POST", CARTS, desk, "{}")).get("cart"));
    String route = CARTS + "/" + adj + "/price-adjustments";
    String line = "{\"lines\": [{\"lineId\": %d}]}".formatted(sold.lineId());
    assertCode(403, "PERMISSION_DENIED", pos("POST", route, desk, line));
    JsonNode cart = ok(200, pos("POST", route, desk, withApproval(line, sup.employeeNo()))).get("cart");
    JsonNode a = cart.get("lines").get(0);
    assertEquals("PRICE_ADJUSTMENT", a.get("lineKind").asText());
    assertEquals(sold.lineId(), a.get("returnOfLineId").asLong());
    assertEquals(0, new BigDecimal("2").compareTo(new BigDecimal(a.get("quantity").asText())), "the units held");
    assertEquals("2.00", money(a.get("unitPrice")), "the drop per unit");
    assertEquals("-4.00", money(a.get("lineAmount")), "20.00 remaining, less 2 x 8.00");
    // its taxes pro rata of those still charged: GST 0.20, QST 0.40
    assertEquals("-0.60", money(a.get("taxAmount")));
    assertEquals("-4.60", money(cart.get("total")));
    assertTrue(a.get("locationId").isNull(), "no goods move");
    assertEquals(sup.employeeId(), a.get("approvedByEmployeeId").asLong());

    // once per line in a cart: the route keeps it, a second line is refused
    cart = ok(200, pos("POST", route, desk, line)).get("cart");
    assertEquals(1, cart.get("lines").size());
    assertEquals(List.of("lines[1].returnOfLineId:ALREADY_ADJUSTED"), errors(pos("PATCH", CARTS + "/" + adj, desk,
        withApproval("""
            {"version": %d, "lines": [{"id": %d}, {"lineKind": "PRICE_ADJUSTMENT", "returnOfLineId": %d}]}"""
            .formatted(cart.get("version").asLong(), id(a), sold.lineId()), sup.employeeNo()))));

    // refunded to the receipt's tenders
    String payments = CARTS + "/" + adj + "/payments";
    assertCode(403, "PERMISSION_DENIED", pos("POST", payments, desk, card(visa, "4.60", "4242")));
    JsonNode checkout = ok(200, pos("POST", payments, desk, pay(cash, "4.60"))).get("checkout");
    assertTrue(checkout.get("settled").asBoolean(), checkout.toString());
    BigDecimal planks = onHand(adjusted);
    JsonNode done = ok(200, pos("POST", CARTS + "/" + adj + "/complete", desk, "{}")).get("cart");
    assertEquals(0, planks.compareTo(onHand(adjusted)), "no stock moves");

    // a credit note of the invoice, its line a PRICE credit without stock
    long creditId = ((Number) row("SELECT id FROM posted_sales_invoices WHERE customer_reference = ? AND kind = "
        + "'CREDIT_NOTE'", done.get("receiptNo").asText())).longValue();
    JsonNode credit = ok(200, send("GET", SalesModule.POSTED_INVOICES_PATH + "/" + creditId, null, admin));
    assertEquals("4.60", money(credit.get("total")));
    assertEquals(sold.invoiceId(), credit.get("creditedInvoiceId").asLong());
    assertEquals("PRICE", row("SELECT credit_kind FROM posted_sales_invoice_lines WHERE invoice_id = ?",
        creditId));
    long postedLine = ((Number) row("""
        SELECT l.id FROM pos_transactions t
        JOIN sales_register_links k ON k.entry_id = t.register_entry_id AND k.kind = 'CREDIT_NOTE'
        JOIN posted_sales_invoice_lines l ON l.invoice_id = k.target_id
        WHERE l.line_no = 1 AND t.id = ?""",
        adj)).longValue();
    assertEquals(0, ((Number) row("SELECT COUNT(*) FROM inventory_entries WHERE source_line_id = ?", postedLine))
        .intValue());
    assertEntry(done.get("journalEntryId").asLong(), Map.of(receivables, "4.60"), Map.of(till, "4.60"));

    JsonNode printed = ok(200, pos("POST", CARTS + "/" + adj + "/receipts", desk, "{\"language\": \"en\"}"));
    assertTrue(printed.get("layout").toString().contains("Price adjustment - receipt " + sold.receiptNo()),
        printed.get("layout").toString());
    JsonNode x = ok(200, pos("GET", DRAWER + "/x-report", sup, null)).get("sales");
    assertEquals(1, x.get("priceAdjustments").get("transactions").asInt());
    assertEquals("-4.60", money(x.get("priceAdjustments").get("total")));

    // a second drop, to 7.00: 16.00 remaining, less 2 x 7.00
    price(adjusted, "7.00");
    long again = id(ok(201, pos("POST", CARTS, sup, "{}")).get("cart"));
    cart = ok(200, pos("POST", CARTS + "/" + again + "/price-adjustments", sup, line)).get("cart");
    assertEquals("-2.00", money(cart.get("lines").get(0).get("lineAmount")));
    assertEquals("1.00", money(cart.get("lines").get(0).get("unitPrice")));
    assertEquals("-2.30", money(cart.get("total")));
    ok(200, pos("POST", CARTS + "/" + again + "/payments", sup, pay(cash, "2.30")));
    ok(200, pos("POST", CARTS + "/" + again + "/complete", sup, "{}"));

    // no drop since: refused; a later return gives back the adjusted price
    long last = id(ok(201, pos("POST", CARTS, sup, "{}")).get("cart"));
    HttpResponse<String> none = pos("POST", CARTS + "/" + last + "/price-adjustments", sup, line);
    assertEquals(List.of("lines[0].returnOfLineId:NO_PRICE_DROP"), errors(none));
    JsonNode params = MySqlTestStack.json(none).get("errors").get(0).get("params");
    assertEquals("7.00", money(params.get("paid")));
    assertEquals("7.00", money(params.get("price")));
    cart = ok(200, pos("POST", CARTS + "/" + last + "/returns", sup, """
        {"lines": [{"lineId": %d}]}""".formatted(sold.lineId()))).get("cart");
    assertEquals("-7.00", money(cart.get("lines").get(0).get("lineAmount")));
  }

  @Test
  void anAdjustmentIsRefusedWhenNothingIsHeldOrItsWindowHasPassed() throws Exception {
    Till sup = openTill(supervisor);
    Sold gone = sell(sup, "A-3", "1", pay(cash, "11.50"));
    long back = id(ok(201, pos("POST", CARTS, sup, "{}")).get("cart"));
    ok(200, pos("POST", CARTS + "/" + back + "/returns", sup, """
        {"lines": [{"lineId": %d}]}""".formatted(gone.lineId())));
    ok(200, pos("POST", CARTS + "/" + back + "/payments", sup, pay(cash, "11.50")));
    ok(200, pos("POST", CARTS + "/" + back + "/complete", sup, "{}"));
    Sold old = sell(sup, "A-3", "1", pay(cash, "11.50"));
    sql("UPDATE pos_transactions SET business_date = ? WHERE id = ?", LocalDate.now().minusDays(15), old.id());
    price(refused, "8.00");

    long adj = id(ok(201, pos("POST", CARTS, sup, "{}")).get("cart"));
    String route = CARTS + "/" + adj + "/price-adjustments";
    assertEquals(List.of("lines[0].returnOfLineId:NOTHING_HELD"), errors(pos("POST", route, sup,
        "{\"lines\": [{\"lineId\": %d}]}".formatted(gone.lineId()))));
    HttpResponse<String> late = pos("POST", route, sup, "{\"lines\": [{\"lineId\": %d}]}".formatted(old.lineId()));
    assertEquals(List.of("lines[0].returnOfLineId:PRICE_ADJUSTMENT_EXPIRED"), errors(late));
    JsonNode params = MySqlTestStack.json(late).get("errors").get(0).get("params");
    assertEquals(old.receiptNo(), params.get("receiptNo").asText());
    assertEquals(14, params.get("days").asInt());
    // a day short of it, still in time
    sql("UPDATE pos_transactions SET business_date = ? WHERE id = ?", LocalDate.now().minusDays(14), old.id());
    JsonNode cart = ok(200, pos("POST", route, sup, "{\"lines\": [{\"lineId\": %d}]}".formatted(old.lineId())))
        .get("cart");
    assertEquals("-2.00", money(cart.get("lines").get(0).get("lineAmount")));
  }

  @Test
  void aPostVoidAfterAnAdjustmentRefundsWhatRemains() throws Exception {
    Till sup = openTill(supervisor);
    Sold sold = sell(sup, "A-2", "3", pay(cash, "34.50"));
    price(voided, "8.00");
    long adj = id(ok(201, pos("POST", CARTS, sup, "{}")).get("cart"));
    JsonNode cart = ok(200, pos("POST", CARTS + "/" + adj + "/price-adjustments", sup,
        "{\"lines\": [{\"lineId\": %d}]}".formatted(sold.lineId()))).get("cart");
    // 6.00 and its taxes (GST 0.30, QST 0.60)
    assertEquals("-6.90", money(cart.get("total")));
    ok(200, pos("POST", CARTS + "/" + adj + "/payments", sup, pay(cash, "6.90")));
    ok(200, pos("POST", CARTS + "/" + adj + "/complete", sup, "{}"));

    JsonNode pv = ok(201, pos("POST", RECEIPTS + "/" + sold.id() + "/post-void", sup,
        "{\"reasonCode\": \"MISTAKE\"}")).get("cart");
    assertEquals("-27.59", money(pv.get("total")), "34.49 less the 6.90 already given back");
    String payments = CARTS + "/" + id(pv) + "/payments";
    JsonNode checkout = ok(200, pos("POST", payments, sup, pay(cash, "27.60"))).get("checkout");
    assertTrue(checkout.get("settled").asBoolean(), checkout.toString());
    ok(200, pos("POST", CARTS + "/" + id(pv) + "/complete", sup, "{}"));
    assertEquals("CANCELLED", ok(200, send("GET", SalesModule.POSTED_INVOICES_PATH + "/" + sold.invoiceId(), null,
        admin)).get("status").asText());
  }

  // ---- past prices ----

  @Test
  void aLineSoldAtAPastPriceKeepsItsDateToTheInvoice() throws Exception {
    LocalDate today = LocalDate.now(), then = today.minusDays(10);
    Till sup = openTill(supervisor);
    Till desk = signIn(sup, cashier);
    long id = id(ok(201, pos("POST", CARTS, desk, "{}")).get("cart"));
    JsonNode cart = ok(200, pos("POST", CARTS + "/" + id + "/scans", desk, "{\"scans\": [{\"code\": \"H-1\"}]}"))
        .get("cart");
    long lineId = id(cart.get("lines").get(0));
    assertEquals("15.00", money(cart.get("lines").get(0).get("unitPrice")));
    long v = cart.get("version").asLong();
    String body = "{\"version\": %d, \"lines\": [{\"id\": %d, \"priceDate\": \"%s\"%s}]}";

    assertEquals(List.of("lines[0].priceDateReasonCode:REQUIRED"), errors(pos("PATCH", CARTS + "/" + id, desk,
        body.formatted(v, lineId, then, ""))));
    assertEquals(List.of("lines[0].priceDateReasonCode:UNKNOWN_REASON_CODE"), errors(pos("PATCH", CARTS + "/" + id,
        desk, body.formatted(v, lineId, then, ", \"priceDateReasonCode\": \"PROMO\""))));
    assertEquals(List.of("lines[0].priceDate:DATE_IN_FUTURE"), errors(pos("PATCH", CARTS + "/" + id, desk,
        body.formatted(v, lineId, today.plusDays(1), ", \"priceDateReasonCode\": \"OLDAD\""))));
    String past = body.formatted(v, lineId, then, ", \"priceDateReasonCode\": \"OLDAD\"");
    assertCode(403, "PERMISSION_DENIED", pos("PATCH", CARTS + "/" + id, desk, past));
    // one approval: the past price, and 12.00 below the 13.00 it costs
    cart = ok(200, pos("PATCH", CARTS + "/" + id, desk, withApproval(past, sup.employeeNo()))).get("cart");
    JsonNode l = cart.get("lines").get(0);
    assertEquals("12.00", money(l.get("unitPrice")));
    assertEquals(then.toString(), l.get("priceDate").asText());
    assertEquals("OLDAD", l.get("priceDateReasonCode").asText());
    assertEquals(sup.employeeId(), l.get("priceDateApprovedByEmployeeId").asLong());

    // kept through a suspend and a resume
    ok(200, pos("POST", CARTS + "/" + id + "/suspend", desk, null));
    cart = ok(200, pos("POST", CARTS + "/" + id + "/resume", desk, null)).get("cart");
    assertEquals("12.00", money(cart.get("lines").get(0).get("unitPrice")));
    assertEquals(then.toString(), cart.get("lines").get(0).get("priceDate").asText());
    // a scan adds a line at today's price
    cart = ok(200, pos("POST", CARTS + "/" + id + "/scans", desk, "{\"scans\": [{\"code\": \"H-1\"}]}"))
        .get("cart");
    assertEquals(2, cart.get("lines").size());
    assertEquals(0, BigDecimal.ONE.compareTo(new BigDecimal(cart.get("lines").get(0).get("quantity").asText())));
    assertEquals("15.00", money(cart.get("lines").get(1).get("unitPrice")));
    // 27.00 + GST 1.35 + QST 2.69
    assertEquals("31.04", money(cart.get("total")));
    ok(200, pos("POST", CARTS + "/" + id + "/payments", desk, pay(cash, "31.05")));
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", desk, "{}")).get("cart");

    JsonNode invoice = ok(200, send("GET", SalesModule.POSTED_INVOICES_PATH + "/" + done.get("invoiceId").asLong(),
        null, admin));
    JsonNode posted = invoice.get("lines").get(0);
    assertEquals(then.toString(), posted.get("priceDate").asText());
    assertEquals("OLDAD", posted.get("priceDateReasonCode").asText());
    assertTrue(invoice.get("lines").get(1).get("priceDate").isNull());
    JsonNode printed = ok(200, pos("POST", CARTS + "/" + id + "/receipts", desk, "{\"language\": \"en\"}"));
    assertTrue(printed.get("layout").toString().contains("Price of " + then), printed.get("layout").toString());
  }

  @Test
  void aPastPriceBelowCostTakesAnApprovalAndTodayClearsIt() throws Exception {
    LocalDate today = LocalDate.now(), then = today.minusDays(10);
    Till sup = openTill(supervisor);
    Till t = signIn(sup, historian);
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    JsonNode cart = ok(200, pos("POST", CARTS + "/" + id + "/scans", t, "{\"scans\": [{\"code\": \"H-1\"}]}"))
        .get("cart");
    long lineId = id(cart.get("lines").get(0));
    String body = "{\"version\": %d, \"lines\": [{\"id\": %d, \"priceDate\": \"%s\", \"priceDateReasonCode\": "
        + "\"OLDAD\"}]}";
    String past = body.formatted(cart.get("version").asLong(), lineId, then);
    HttpResponse<String> below = pos("PATCH", CARTS + "/" + id, t, past);
    assertEquals(List.of("lines[0].unitPrice:APPROVAL_REQUIRED"), errors(below));
    assertEquals("BELOW_COST", MySqlTestStack.json(below).get("errors").get(0).get("params").get("what").asText());
    cart = ok(200, pos("PATCH", CARTS + "/" + id, t, withApproval(past, sup.employeeNo()))).get("cart");
    JsonNode l = cart.get("lines").get(0);
    assertEquals("12.00", money(l.get("unitPrice")));
    assertTrue(l.get("priceDateApprovedByEmployeeId").isNull(), "the cashier may date it");
    assertEquals(sup.employeeId(), l.get("approvedByEmployeeId").asLong(), "the limits' approver");

    // today's date is today's price
    cart = ok(200, pos("PATCH", CARTS + "/" + id, t, body.formatted(cart.get("version").asLong(), lineId, today)))
        .get("cart");
    l = cart.get("lines").get(0);
    assertEquals("15.00", money(l.get("unitPrice")));
    assertTrue(l.get("priceDate").isNull());
    assertTrue(l.get("priceDateReasonCode").isNull());
    assertTrue(row("SELECT COALESCE(price_date, price_date_reason_code) FROM pos_cart_lines WHERE id = ?",
        lineId) == null, "nothing dated is stored");
    assertEquals(List.of("lines[0].priceDateReasonCode:NOT_APPLICABLE"), errors(pos("PATCH", CARTS + "/" + id, t,
        "{\"version\": %d, \"lines\": [{\"id\": %d, \"priceDateReasonCode\": \"OLDAD\"}]}"
            .formatted(cart.get("version").asLong(), lineId))));
  }

  // ---- helpers ----

  private record Till(long workstationId, String key, long registerId, String token, long employeeId,
      String employeeNo) {
  }

  /** lineId: its invoice's line, what a return names. */
  private record Sold(long id, long lineId, String receiptNo, long invoiceId, String total) {
  }

  private static long product(String no, String name, String amount, long cad, long unit, long category)
      throws Exception {
    return id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "%s", "name": "%s", "type": "INVENTORY", "unitAmount": "%s", "currencyId": %d,
         "unitOfMeasureId": %d, "productCategoryId": %d, "isEnabled": true}""".formatted(no, name, amount, cad, unit,
        category), admin)));
  }

  /** A completed sale of a product, paid as given. */
  private static Sold sell(Till t, String code, String quantity, String... payments) throws Exception {
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    ok(200, pos("POST", CARTS + "/" + id + "/scans", t, """
        {"scans": [{"code": "%s", "quantity": "%s"}]}""".formatted(code, quantity)));
    for (String p : payments) {
      ok(200, pos("POST", CARTS + "/" + id + "/payments", t, p));
    }
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart");
    long line = ((Number) row("SELECT id FROM posted_sales_invoice_lines WHERE line_no = 1 AND invoice_id = ?",
        done.get("invoiceId").asLong())).longValue();
    return new Sold(id, line, done.get("receiptNo").asText(),
        done.get("invoiceId").asLong(), money(done.get("total")));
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
    sql("UPDATE workstations SET cash_drawer = 'RECEIPT_PRINTER' WHERE id = ?", workstation);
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

  /** The product's regular price from now on: the sales already made keep theirs. */
  private static void price(long product, String unitPrice) throws SQLException {
    sql("UPDATE product_prices SET unit_price = ? WHERE product_id = ?", new BigDecimal(unitPrice), product);
  }

  private static String withApproval(String body, String employeeNo) {
    return body.substring(0, body.lastIndexOf('}')) + ", \"approval\": {\"employeeNo\": \"" + employeeNo
        + "\", \"pin\": \"" + PIN + "\"}}";
  }

  private static long account(String accountNo) {
    return stack.idOf("gl_accounts", "account_no", ACME, accountNo);
  }

  private static String pay(long tender, String amount) {
    return "{\"tenderTypeId\": %d, \"amount\": \"%s\"}".formatted(tender, amount);
  }

  private static String card(long tender, String amount, String last4) {
    return "{\"tenderTypeId\": %d, \"amount\": \"%s\", \"reference\": \"A1\", \"cardLast4\": \"%s\"}"
        .formatted(tender, amount, last4);
  }

  private static BigDecimal onHand(long product) {
    Object v = row("SELECT COALESCE(SUM(on_hand), 0) FROM inventory_balances WHERE product_id = ?", product);
    return new BigDecimal(v.toString());
  }

  /** The entry's debits and credits by account. */
  private static void assertEntry(long entryId, Map<Long, String> debits, Map<Long, String> credits)
      throws Exception {
    JsonNode entry = ok(200, send("GET", "/gl/journal-entries/" + entryId, null, admin));
    Map<Long, BigDecimal> d = new HashMap<>(), c = new HashMap<>();
    entry.get("lines").forEach(l -> {
      long account = l.get("accountId").asLong();
      BigDecimal debitAmount = new BigDecimal(l.get("debit").asText());
      BigDecimal credit = new BigDecimal(l.get("credit").asText());
      if (debitAmount.signum() != 0) {
        d.merge(account, debitAmount, BigDecimal::add);
      }
      if (credit.signum() != 0) {
        c.merge(account, credit, BigDecimal::add);
      }
    });
    Map<Long, String> ds = new HashMap<>(), cs = new HashMap<>();
    d.forEach((k, v) -> ds.put(k, v.setScale(2).toPlainString()));
    c.forEach((k, v) -> cs.put(k, v.setScale(2).toPlainString()));
    assertEquals(debits, ds, entry.toString());
    assertEquals(credits, cs, entry.toString());
  }

  private static String money(JsonNode n) {
    return new BigDecimal(n.asText()).setScale(2).toPlainString();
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
