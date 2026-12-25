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
 * Exchanges, post-voids and returns without a receipt (docs/ARCHITECTURE.md
 * §33.10, §33.15 step 5b) against MySQL: sales and returns in one cart, paid
 * or refunded, posting an invoice and credit notes settled in full; one
 * approval for a return and a discount; a return without a receipt at the
 * lowest price of the store's window, refunded on any tender; a post-void
 * refunded exactly to its receipt's tenders, and its refusals; the X report's
 * counts; the back office's creditable lines.
 */
class PosExchangesMySqlTest {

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
  private static long store, walkIn, supervisor, cashier, returner, noReceiptDesk;
  private static long till, cards, receivables, rounding;
  private static long cash, visa, mc, debit, cheque;
  private static long plank, beam, cut, post;
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosExchangesMySqlTest.class, AuthSettings.defaults(), PosExchangesMySqlTest::seed);
    for (String u : List.of("U1", "STORE")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\": \"%s\"}"
        .formatted(LocalDate.now().withDayOfYear(1)), admin));
    till = account("1015");
    cards = account("1030");
    receivables = account("1200");
    rounding = account("5910");
    cash = stack.idOf("tender_types", ACME, "CASH");
    visa = stack.idOf("tender_types", ACME, "VISA");
    mc = stack.idOf("tender_types", ACME, "MC");
    debit = stack.idOf("tender_types", ACME, "DEBIT");
    cheque = stack.idOf("tender_types", ACME, "CHEQUE");
    supervisor = stack.idOf("pos_roles", ACME, "SUPERVISOR");
    cashier = stack.idOf("pos_roles", ACME, "CASHIER");
    returner = id(ok(201, send("POST", StaffModule.POS_ROLES_PATH, """
        {"code": "RETURNS", "name": "Returns desk", "permissions": ["pos.sale.make", "pos.return.make"]}""",
        admin)));
    noReceiptDesk = id(ok(201, send("POST", StaffModule.POS_ROLES_PATH, """
        {"code": "NORECEIPT", "name": "No receipt desk",
         "permissions": ["pos.sale.make", "pos.return.noReceipt"]}""", admin)));
    for (String[] r : new String[][] {{"PROMO", "DISCOUNT"}, {"MISTAKE", "VOID"}}) {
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
    assertEquals(90, ok(200, send("GET", PosModule.STORES_PATH + "/" + store, null, admin))
        .get("noReceiptPriceDays").asInt(), "the default window");
    ok(201, send("POST", DevicesModule.STORE_ACCOUNTS_PATH, "{\"userId\": %d, \"siteId\": %d}".formatted(U2, SITE),
        admin));
    long unit = stack.idOf("units_of_measure", ACME, "UN");
    long category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\": \"LUMBER\", \"description\": \"Lumber\"}", admin)));
    plank = product("P-1", "2x6x12", "10.00", cad, unit, category);
    beam = product("P-2", "Beam", "30.00", cad, unit, category);
    cut = product("P-4", "Cut", "5.00", cad, unit, category);
    post = product("P-3", "Post", "20.00", cad, unit, category);
    long journal = id(ok(201, send("POST", "/inventory/journals", """
        {"postingDate": "%s", "description": "Opening", "lines": [
         {"lineType": "OPENING", "productId": %d, "locationId": %d, "quantity": "100", "unitCost": "4.00"},
         {"lineType": "OPENING", "productId": %d, "locationId": %d, "quantity": "100", "unitCost": "12.00"},
         {"lineType": "OPENING", "productId": %d, "locationId": %d, "quantity": "100", "unitCost": "1.00"},
         {"lineType": "OPENING", "productId": %d, "locationId": %d, "quantity": "10", "unitCost": "6.00"}]}"""
        .formatted(LocalDate.now(), plank, YARD, beam, YARD, cut, YARD, post, YARD), admin)));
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
          (1, 2, 10, 'MILL-YARD', 'Yard', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (2, 2, 10, 'MILL-BACK', 'Back room', 'DEFECTIVE', FALSE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(),
           UTC_TIMESTAMP())""");
  }

  // ---- exchanges ----

  @Test
  void anExchangeSellsAndTakesBackInOneCart() throws Exception {
    Till t = openTill(supervisor);
    // 3 planks: 30.00 + GST 1.50 + QST 2.99 = 34.49, in cash (34.50)
    Sold sold = sell(t, "3", pay(cash, "34.50"));
    assertEquals("34.49", sold.total());

    // one plank back (11.50, its taxes as charged) and a beam out, 10 % off the sale: the beam's alone
    long ex = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    JsonNode cart = ok(200, pos("POST", CARTS + "/" + ex + "/scans", t, "{\"scans\": [{\"code\": \"P-2\"}]}"))
        .get("cart");
    cart = ok(200, pos("POST", CARTS + "/" + ex + "/returns", t, """
        {"lines": [{"lineId": %d}]}""".formatted(sold.lineId()))).get("cart");
    assertEquals(2, cart.get("lines").size(), "a sale and a return in one cart");
    cart = ok(200, pos("PATCH", CARTS + "/" + ex, t, """
        {"version": %d, "discountPercent": 10, "discountReasonCode": "PROMO"}"""
        .formatted(cart.get("version").asLong()))).get("cart");
    JsonNode sale = cart.get("lines").get(0), back = cart.get("lines").get(1);
    assertEquals("SALE", sale.get("lineKind").asText());
    assertEquals("27.00", money(sale.get("lineAmount")), "the beam takes the whole discount");
    assertEquals("3.00", money(sale.get("orderDiscountAmount")));
    assertEquals("RETURN", back.get("lineKind").asText());
    assertEquals("-10.00", money(back.get("lineAmount")), "the plank as it was paid");
    assertEquals("0.00", money(back.get("orderDiscountAmount")));
    assertEquals("3.00", money(cart.get("orderDiscountTotal")));
    // 27.00 + 1.35 + 2.69 = 31.04, less 11.50 = 19.54 to pay
    assertEquals("19.54", money(cart.get("total")));
    ok(200, pos("POST", CARTS + "/" + ex + "/payments", t, card(visa, "19.54", "4242")));

    BigDecimal planks = onHand(plank), beams = onHand(beam);
    JsonNode done = ok(200, pos("POST", CARTS + "/" + ex + "/complete", t, "{}")).get("cart");
    String receiptNo = done.get("receiptNo").asText();
    assertEquals(0, planks.add(BigDecimal.ONE).compareTo(onHand(plank)), "a plank back");
    assertEquals(0, beams.subtract(BigDecimal.ONE).compareTo(onHand(beam)), "a beam out");

    // an invoice for the beam, a credit note for the plank, both under the receipt
    long invoiceId = done.get("invoiceId").asLong();
    JsonNode invoice = ok(200, send("GET", SalesModule.POSTED_INVOICES_PATH + "/" + invoiceId, null, admin));
    assertEquals("INVOICE", invoice.get("kind").asText());
    assertEquals("31.04", money(invoice.get("total")));
    assertEquals("3.00", money(invoice.get("orderDiscountTotal")));
    long creditId = ((Number) row("SELECT id FROM posted_sales_invoices WHERE customer_reference = ? AND kind = "
        + "'CREDIT_NOTE'", receiptNo)).longValue();
    JsonNode credit = ok(200, send("GET", SalesModule.POSTED_INVOICES_PATH + "/" + creditId, null, admin));
    assertEquals("11.50", money(credit.get("total")));
    assertEquals(sold.invoiceId(), credit.get("creditedInvoiceId").asLong());

    // the tenders' entry carries the net: Visa 19.54, receivables 31.04 - 11.50
    assertEntry(done.get("journalEntryId").asLong(), Map.of(cards, "19.54"), Map.of(receivables, "19.54"));

    // the customer ledger: each document settled in full
    assertEquals(List.of("CREDIT_NOTE:-11.50:0.00", "INVOICE:31.04:0.00", "PAYMENT:-31.04:0.00",
        "REFUND:11.50:0.00"), ledger(receiptNo, invoiceId, creditId).stream().sorted().toList());
    JsonNode register = ok(200, send("GET", SalesModule.REGISTER_PATH + "/" + done.get("registerEntryId").asLong(),
        null, admin));
    assertEquals("19.54", money(register.get("total")));
    assertEquals("19.54", money(register.get("paidAmount")));
    List<String> links = new ArrayList<>();
    register.get("links").forEach(l -> links.add(l.get("kind").asText()));
    assertEquals(1, links.stream().filter("INVOICE"::equals).count());
    assertEquals(1, links.stream().filter("CREDIT_NOTE"::equals).count());

    // the back office sees what each line of the first invoice may still be credited: 2 planks, 22.99
    JsonNode creditable = ok(200, send("GET", SalesModule.POSTED_INVOICES_PATH + "/" + sold.invoiceId()
        + "/creditable-lines", null, admin));
    JsonNode line = creditable.get("lines").get(0);
    assertEquals(0, new BigDecimal("2").compareTo(new BigDecimal(line.get("remaining").asText())));
    assertEquals("22.99", money(line.get("creditableTotal")));
    assertCode(409, "NOT_AN_INVOICE", send("GET", SalesModule.POSTED_INVOICES_PATH + "/" + creditId
        + "/creditable-lines", null, admin));
    assertCode(404, "NOT_FOUND", send("GET", SalesModule.POSTED_INVOICES_PATH + "/999999/creditable-lines", null,
        admin));

    // an exchange the other way: the 2 planks left back (22.99), a cut out (5.75), 17.24 refunded in cash
    long back2 = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    ok(200, pos("POST", CARTS + "/" + back2 + "/returns", t, """
        {"lines": [{"lineId": %d, "quantity": 2}]}""".formatted(sold.lineId())));
    cart = ok(200, pos("POST", CARTS + "/" + back2 + "/scans", t, "{\"scans\": [{\"code\": \"P-4\"}]}"))
        .get("cart");
    assertEquals("-17.24", money(cart.get("total")));
    JsonNode checkout = ok(200, pos("POST", CARTS + "/" + back2 + "/payments", t, pay(cash, "17.25")))
        .get("checkout");
    assertTrue(checkout.get("settled").asBoolean(), checkout.toString());
    done = ok(200, pos("POST", CARTS + "/" + back2 + "/complete", t, "{}")).get("cart");
    // the till gives back 17.25: receivables 17.24, the rounding 0.01
    assertEntry(done.get("journalEntryId").asLong(), Map.of(receivables, "17.24", rounding, "0.01"),
        Map.of(till, "17.25"));
    assertEquals("CANCELLED", ok(200, send("GET", SalesModule.POSTED_INVOICES_PATH + "/" + sold.invoiceId(), null,
        admin)).get("status").asText(), "the first sale credited in full");

    // the X report: three receipts, two of them bringing goods back (11.50 + 22.99)
    JsonNode x = ok(200, pos("GET", DRAWER + "/x-report", t, null)).get("sales");
    assertEquals(3, x.get("transactions").asInt());
    assertEquals(2, x.get("returns").get("transactions").asInt());
    assertEquals("-34.49", money(x.get("returns").get("total")));
    assertEquals(0, x.get("postVoids").get("transactions").asInt());
  }

  @Test
  void oneApprovalCoversAReturnAndADiscount() throws Exception {
    Till sup = openTill(supervisor);
    Sold sold = sell(sup, "3", pay(cash, "34.50"));
    Till desk = signIn(openTill(cashier), cashier);
    Till clerk = signIn(desk, returner);
    long ex = id(ok(201, pos("POST", CARTS, desk, "{}")).get("cart"));
    JsonNode cart = ok(200, pos("POST", CARTS + "/" + ex + "/scans", desk, "{\"scans\": [{\"code\": \"P-2\"}]}"))
        .get("cart");
    long saleLine = id(cart.get("lines").get(0));
    // one save asking for a return (pos.return.make) and a discount beyond the cashier's limits
    String both = """
        {"version": %d, "discountPercent": 10, "discountReasonCode": "PROMO",
         "lines": [{"id": %d}, {"lineKind": "RETURN", "returnOfLineId": %d, "quantity": 1}]}"""
        .formatted(cart.get("version").asLong(), saleLine, sold.lineId());
    assertCode(403, "PERMISSION_DENIED", pos("PATCH", CARTS + "/" + ex, desk, both));
    // a returns clerk may take back, but has no limits
    assertTrue(errors(pos("PATCH", CARTS + "/" + ex, desk, withApproval(both, clerk.employeeNo())))
        .contains("approval:APPROVER_LIMIT_EXCEEDED"));
    cart = ok(200, pos("PATCH", CARTS + "/" + ex, desk, withApproval(both, sup.employeeNo()))).get("cart");
    assertEquals(sup.employeeId(), cart.get("discountApprovedByEmployeeId").asLong());
    assertEquals(sup.employeeId(), cart.get("lines").get(1).get("approvedByEmployeeId").asLong());
    assertTrue(cart.get("lines").get(0).get("approvedByEmployeeId").isNull(), "the beam has no discount of its own");
    assertEquals(1, ((Number) row("SELECT COUNT(*) FROM audit_log WHERE entity = 'posCart' AND "
        + "entity_id = ? AND action = 'APPROVED'", ex)).intValue(), "one approval, audited once");
    assertEquals("19.54", money(cart.get("total")));
  }

  // ---- without a receipt ----

  @Test
  void aReturnWithoutAReceiptIsCreditedAtTheLowestPriceOnAnyTender() throws Exception {
    // the post's prices: 18.00 sixty days ago, 15.00 for twenty days a month ago, 20.00 for ten days
    LocalDate today = LocalDate.now();
    sql("UPDATE product_prices SET starts_on = ? WHERE product_id = ?", today.minusDays(10), post);
    sql("""
        INSERT INTO product_prices (company_id, product_id, price_type, unit_price, price_unit_id, starts_on,
          ends_on, source_type, source_id, created_at, created_by) VALUES
          (?, ?, 'REGULAR', 18.00, (SELECT price_unit_id FROM products p WHERE p.id = ?), ?, ?,
            'PRICE_CHANGE', NULL, UTC_TIMESTAMP(), ?),
          (?, ?, 'REGULAR', 15.00, (SELECT price_unit_id FROM products p WHERE p.id = ?), ?, ?,
            'PRICE_CHANGE', NULL, UTC_TIMESTAMP(), ?)""",
        ACME, post, post, today.minusDays(60), today.minusDays(31), U1, ACME, post, post, today.minusDays(30),
        today.minusDays(11), U1);

    Till desk = signIn(openTill(cashier), cashier);
    Till sup = signIn(desk, supervisor);
    long ret = id(ok(201, pos("POST", CARTS, desk, "{}")).get("cart"));
    String one = "{\"lines\": [{\"code\": \"P-3\"}]}";
    assertCode(403, "PERMISSION_DENIED", pos("POST", CARTS + "/" + ret + "/returns", desk, one));
    assertEquals(List.of("lines[0]:ONE_OF"), errors(pos("POST", CARTS + "/" + ret + "/returns", desk,
        "{\"lines\": [{\"code\": \"P-3\", \"productId\": %d}]}".formatted(post))));
    assertEquals(List.of("lines[0].code:UNKNOWN_CODE"), errors(pos("POST", CARTS + "/" + ret + "/returns", desk,
        withApproval("{\"lines\": [{\"code\": \"NOPE\"}]}", sup.employeeNo()))));
    JsonNode cart = ok(200, pos("POST", CARTS + "/" + ret + "/returns", desk, withApproval(one,
        sup.employeeNo()))).get("cart");
    JsonNode back = cart.get("lines").get(0);
    assertEquals("RETURN", back.get("lineKind").asText());
    assertTrue(back.get("returnOfLineId").isNull());
    assertEquals(post, back.get("productId").asLong());
    assertEquals("15.00", money(back.get("unitPrice")), "the lowest of the last 90 days");
    assertEquals("-15.00", money(back.get("lineAmount")));
    // today's taxes: GST 0.75, QST 1.50
    assertEquals("-2.25", money(back.get("taxAmount")));
    assertEquals("-17.25", money(cart.get("total")));
    assertEquals(sup.employeeId(), back.get("approvedByEmployeeId").asLong());

    // a narrower window: only today's price is in it
    sql("UPDATE pos_stores SET no_receipt_price_days = 5 WHERE id = ?", store);
    cart = ok(200, pos("PATCH", CARTS + "/" + ret, desk, "{\"version\": %d, \"note\": \"window\"}"
        .formatted(cart.get("version").asLong()))).get("cart");
    assertEquals("20.00", money(cart.get("lines").get(0).get("unitPrice")));
    sql("UPDATE pos_stores SET no_receipt_price_days = 90 WHERE id = ?", store);
    cart = ok(200, pos("PATCH", CARTS + "/" + ret, desk, "{\"version\": %d, \"note\": \"back\"}"
        .formatted(cart.get("version").asLong()))).get("cart");
    assertEquals("-17.25", money(cart.get("total")));

    // refunded on a tender no receipt was paid with, without pos.refund.otherTender: any tender
    Till noReceipt = signIn(desk, noReceiptDesk);
    JsonNode checkout = ok(200, pos("POST", CARTS + "/" + ret + "/payments", noReceipt, card(mc, "17.25", "1111")))
        .get("checkout");
    assertTrue(checkout.get("settled").asBoolean(), checkout.toString());
    assertTrue(row("SELECT approved_by_employee_id FROM pos_cart_lines"
        + " WHERE line_kind = 'PAYMENT' AND transaction_id = ?", ret) == null);

    BigDecimal posts = onHand(post);
    JsonNode done = ok(200, pos("POST", CARTS + "/" + ret + "/complete", noReceipt, "{}")).get("cart");
    assertEquals(0, posts.add(BigDecimal.ONE).compareTo(onHand(post)), "a post back");
    long creditId = ((Number) row("SELECT id FROM posted_sales_invoices WHERE customer_reference = ? AND kind = "
        + "'CREDIT_NOTE'", done.get("receiptNo").asText())).longValue();
    JsonNode credit = ok(200, send("GET", SalesModule.POSTED_INVOICES_PATH + "/" + creditId, null, admin));
    assertTrue(credit.get("creditedInvoiceId").isNull(), "a credit note of no invoice");
    assertEquals(walkIn, credit.get("customerId").asLong());
    assertEquals("17.25", money(credit.get("total")));
    long creditLine = ((Number) row("""
        SELECT l.id FROM pos_transactions t
        JOIN sales_register_links k ON k.entry_id = t.register_entry_id AND k.kind = 'CREDIT_NOTE'
        JOIN posted_sales_invoice_lines l ON l.invoice_id = k.target_id
        WHERE l.line_no = 1 AND t.id = ?""",
        ret)).longValue();
    long stockEntry = ((Number) row("SELECT id FROM inventory_entries WHERE product_id = ? AND source_line_id = ?",
        post, creditLine)).longValue();
    assertEquals(0, new BigDecimal("6.00").compareTo((BigDecimal) row("SELECT SUM(cost_amount) FROM "
        + "inventory_value_entries WHERE entry_id = ?", stockEntry)), "back at the average cost");
    assertEntry(done.get("journalEntryId").asLong(), Map.of(receivables, "17.25"), Map.of(cards, "17.25"));

    JsonNode printed = ok(200, pos("POST", CARTS + "/" + ret + "/receipts", noReceipt, "{\"language\": \"en\"}"));
    assertTrue(printed.get("receipt").get("lines").get(0).get("isReturn").asBoolean());
    assertTrue(printed.get("layout").toString().contains("Return - no receipt"), printed.get("layout").toString());
  }

  // ---- post-voids ----

  @Test
  void aPostVoidUndoesAReceiptToItsTenders() throws Exception {
    Till sup = openTill(supervisor);
    // 34.49: 20.00 on Visa, 14.50 in cash (rounded up 0.01)
    Sold sold = sell(sup, "3", card(visa, "20.00", "4242"), pay(cash, "14.50"));
    Till desk = signIn(sup, cashier);
    String voidIt = RECEIPTS + "/" + sold.id() + "/post-void";
    String mistake = "{\"reasonCode\": \"MISTAKE\"}";
    assertEquals(List.of("reasonCode:REQUIRED"), errors(pos("POST", voidIt, desk, "{}")));
    assertCode(403, "PERMISSION_DENIED", pos("POST", voidIt, desk, mistake));
    assertEquals(List.of("approval:INVALID_APPROVAL"), errors(pos("POST", voidIt, desk, withApproval(mistake,
        desk.employeeNo()))));
    assertEquals(List.of("reasonCode:UNKNOWN_REASON_CODE"), errors(pos("POST", voidIt, sup,
        "{\"reasonCode\": \"PROMO\"}")));
    assertCode(409, "OTHER_REGISTER", pos("POST", voidIt, openTill(supervisor), mistake));
    assertCode(404, "NOT_FOUND", pos("POST", RECEIPTS + "/999999/post-void", sup, mistake));

    JsonNode answer = ok(201, pos("POST", voidIt, desk, withApproval(mistake, sup.employeeNo())));
    JsonNode cart = answer.get("cart");
    long pv = id(cart);
    assertEquals(sold.id(), cart.get("postVoidOfId").asLong());
    assertEquals("MISTAKE", cart.get("postVoidReasonCode").asText());
    assertEquals(sup.employeeId(), cart.get("postVoidApprovedByEmployeeId").asLong());
    assertEquals(1, cart.get("lines").size());
    assertEquals("RETURN", cart.get("lines").get(0).get("lineKind").asText());
    assertEquals("-34.49", money(cart.get("total")), "the whole receipt");
    assertTrue(cart.get("lines").get(0).get("approvedByEmployeeId").isNull(), "the post-void is the approval");

    // its lines don't change
    assertCode(409, "POST_VOID_LOCKED", pos("POST", CARTS + "/" + pv + "/scans", desk,
        "{\"scans\": [{\"code\": \"P-1\"}]}"));
    assertCode(409, "POST_VOID_LOCKED", pos("PATCH", CARTS + "/" + pv, desk, "{\"version\": %d, \"note\": \"x\"}"
        .formatted(cart.get("version").asLong())));
    assertCode(409, "POST_VOID_LOCKED", pos("POST", CARTS + "/" + pv + "/suspend", desk, "{}"));

    // back to the receipt's tenders, no more than each kept, whoever refunds it
    String payments = CARTS + "/" + pv + "/payments";
    assertEquals(List.of("tenderTypeId:NOT_AN_ORIGINAL_TENDER"), errors(pos("POST", payments, desk,
        withApproval(card(mc, "5.00", "1111"), sup.employeeNo()))));
    assertEquals(List.of("amount:REFUND_EXCEEDS_TENDER"), errors(pos("POST", payments, desk,
        card(visa, "20.05", "4242"))));
    ok(200, pos("POST", payments, desk, card(visa, "20.00", "4242")));
    JsonNode checkout = ok(200, pos("POST", payments, desk, pay(cash, "14.50"))).get("checkout");
    assertTrue(checkout.get("settled").asBoolean(), checkout.toString());

    JsonNode done = ok(200, pos("POST", CARTS + "/" + pv + "/complete", desk, "{}")).get("cart");
    assertEquals("CANCELLED", ok(200, send("GET", SalesModule.POSTED_INVOICES_PATH + "/" + sold.invoiceId(), null,
        admin)).get("status").asText(), "every line credited in full");
    // Visa 20.00 and the till 14.50 given back; receivables 34.49 and the 0.01 the sale rounded up
    assertEntry(done.get("journalEntryId").asLong(), Map.of(receivables, "34.49", rounding, "0.01"),
        Map.of(cards, "20.00", till, "14.50"));

    // the receipt says what it undoes
    JsonNode printed = ok(200, pos("POST", CARTS + "/" + pv + "/receipts", desk, "{\"language\": \"en\"}"));
    assertEquals(sold.receiptNo(), printed.get("receipt").get("postVoidOf").asText());
    assertTrue(printed.get("layout").toString().contains("Post-void of receipt " + sold.receiptNo()),
        printed.get("layout").toString());

    // once is enough; a post-void isn't a sale to post-void
    assertCode(409, "ALREADY_RETURNED", pos("POST", voidIt, sup, mistake));
    assertCode(409, "NOT_A_SALE", pos("POST", RECEIPTS + "/" + pv + "/post-void", sup, mistake));

    // the X report counts it apart from the returns
    JsonNode x = ok(200, pos("GET", DRAWER + "/x-report", sup, null)).get("sales");
    assertEquals(1, x.get("postVoids").get("transactions").asInt());
    assertEquals("-34.49", money(x.get("postVoids").get("total")));
    assertEquals(0, x.get("returns").get("transactions").asInt());
    assertEquals("0.00", money(x.get("total")), "the sale and its post-void net to nothing");
  }

  @Test
  void afterItsSessionClosesAReceiptIsAReturn() throws Exception {
    Till sup = openTill(supervisor);
    Sold sold = sell(sup, "1", pay(cash, "11.50"));
    ok(200, pos("POST", DRAWER + "/close", sup, """
        {"counts": [{"tenderTypeId": %d, "amount": "11.50"}, {"tenderTypeId": %d, "amount": 0},
                    {"tenderTypeId": %d, "amount": 0}, {"tenderTypeId": %d, "amount": 0},
                    {"tenderTypeId": %d, "amount": 0}], "closingFloat": 0}""".formatted(cash, debit, visa, mc,
        cheque)));
    ok(200, pos("POST", DRAWER + "/open", sup, null));
    assertCode(409, "SESSION_CLOSED", pos("POST", RECEIPTS + "/" + sold.id() + "/post-void", sup,
        "{\"reasonCode\": \"MISTAKE\"}"));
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

  /** A completed sale of planks, paid as given. */
  private static Sold sell(Till t, String quantity, String... payments) throws Exception {
    long id = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    ok(200, pos("POST", CARTS + "/" + id + "/scans", t, """
        {"scans": [{"code": "P-1", "quantity": "%s"}]}""".formatted(quantity)));
    for (String p : payments) {
      ok(200, pos("POST", CARTS + "/" + id + "/payments", t, p));
    }
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart");
    long line = ((Number) row("SELECT id FROM posted_sales_invoice_lines WHERE line_no = 1 AND invoice_id = ?",
        done.get("invoiceId").asLong())).longValue();
    return new Sold(id, line, done.get("receiptNo").asText(),
        done.get("invoiceId").asLong(), money(done.get("total")));
  }

  /** The customer ledger's entries of a receipt and its documents, as "TYPE:amount:open". */
  private static List<String> ledger(String receiptNo, long... documents) throws Exception {
    List<String> out = new ArrayList<>();
    ok(200, send("QUERY", SalesModule.LEDGER_PATH, """
        {"where": {"field": "customerId", "op": "equals", "value": %d}, "sort": [{"field": "id"}]}"""
        .formatted(walkIn), admin)).get("data").forEach(e -> {
          boolean ours = e.get("sourceNo").asText().equals(receiptNo);
          for (long d : documents) {
            ours |= e.get("sourceId").asLong() == d && !e.get("entryType").asText().equals("PAYMENT")
                && !e.get("entryType").asText().equals("REFUND");
          }
          if (ours) {
            out.add(e.get("entryType").asText() + ":" + money(e.get("amount")) + ":" + money(e.get("openAmount")));
          }
        });
    return out;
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
