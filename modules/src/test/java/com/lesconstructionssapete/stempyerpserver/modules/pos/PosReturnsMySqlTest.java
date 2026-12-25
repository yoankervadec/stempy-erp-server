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
 * Returns with a receipt and refunds (docs/ARCHITECTURE.md §33.10, §33.15
 * step 5a) against MySQL: the receipt found, its lines brought back into a
 * cart at the price paid with the taxes charged, the permissions and
 * approvals (pos.return.make, pos.return.late, pos.refund.otherTender), the
 * refunds on the original tenders and others, and what completing posts: the
 * credit note, the stock back at its cost, the tenders' entry turned around,
 * the customer ledger, the sales register and the drawer.
 */
class PosReturnsMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PIN = "1234";
  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2;
  /** U1 admin; U2 the store's account. */
  private static final long U1 = 2, U2 = 3;
  private static final long SITE = 10, YARD = 1, BACK = 2;
  private static final String CARTS = PosCartController.CARTS_PATH;
  private static final String RECEIPTS = PosReturnController.RECEIPTS_PATH;
  private static final String DRAWER = PosDrawerController.DRAWER_PATH;

  private static MySqlTestStack stack;
  private static String admin;
  private static long store, walkIn, supervisor, cashier, returner;
  private static long till, cards, receivables, rounding;
  private static long cash, visa, mc, cheque;
  private static long plank;
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosReturnsMySqlTest.class, AuthSettings.defaults(), PosReturnsMySqlTest::seed);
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
    cheque = stack.idOf("tender_types", ACME, "CHEQUE");
    sql("UPDATE tender_types SET may_refund = FALSE WHERE id = ?", cheque);
    supervisor = stack.idOf("pos_roles", ACME, "SUPERVISOR");
    cashier = stack.idOf("pos_roles", ACME, "CASHIER");
    returner = id(ok(201, send("POST", StaffModule.POS_ROLES_PATH, """
        {"code": "RETURNS", "name": "Returns desk", "permissions": ["pos.sale.make", "pos.return.make"]}""",
        admin)));
    long cad = stack.idOf("currencies", ACME, "CAD");
    walkIn = id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "Walk-in", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4"}"""
        .formatted(cad), admin)));
    store = id(ok(201, send("POST", PosModule.STORES_PATH, """
        {"code": "MILL", "name": "Sawmill counter", "siteId": %d, "walkInCustomerId": %d}"""
        .formatted(SITE, walkIn), admin)));
    ok(201, send("POST", DevicesModule.STORE_ACCOUNTS_PATH, "{\"userId\": %d, \"siteId\": %d}".formatted(U2, SITE),
        admin));
    long unit = stack.idOf("units_of_measure", ACME, "UN");
    long category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\": \"LUMBER\", \"description\": \"Lumber\"}", admin)));
    plank = id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "P-1", "name": "2x6x12", "type": "INVENTORY", "unitAmount": "10.00", "currencyId": %d,
         "unitOfMeasureId": %d, "productCategoryId": %d, "isEnabled": true}""".formatted(cad, unit, category),
        admin)));
    long journal = id(ok(201, send("POST", "/inventory/journals", """
        {"postingDate": "%s", "description": "Opening", "lines": [{"lineType": "OPENING", "productId": %d,
         "locationId": %d, "quantity": "100", "unitCost": "4.00"}]}""".formatted(LocalDate.now(), plank, YARD),
        admin)));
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
           UTC_TIMESTAMP()),
          (20, 2, 'DEPOT', 'Depot', 'WAREHOUSE', NULL, 2, 2, 0, 'QC', 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.st().execute("""
        INSERT INTO locations (id, company_id, site_id, code, name, purpose, is_sellable, negative_policy,
                               created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 2, 10, 'MILL-YARD', 'Yard', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (2, 2, 10, 'MILL-BACK', 'Back room', 'DEFECTIVE', FALSE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(),
           UTC_TIMESTAMP()),
          (3, 2, 20, 'DEPOT-A', 'Depot', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
  }

  // ---- with a receipt ----

  @Test
  void aReceiptComesBackOnItsTendersAtThePricePaid() throws Exception {
    Till sup = openTill(supervisor);
    // 3 planks: 30.00 + GST 1.50 + QST 2.99 = 34.49; 20.00 on Visa, the rest in cash (14.50, rounded up 0.01)
    Sold sold = sell(sup, "3", card(visa, "20.00", "4242"), pay(cash, "14.50"));
    assertEquals("34.49", sold.total());
    long postedLine = sold.lineId();

    // the receipt found, and what may come back of it
    JsonNode found = ok(200, pos("GET", RECEIPTS + "?receiptNo=" + sold.receiptNo(), sup, null)).get("data");
    assertEquals(1, found.size());
    assertEquals(sold.id(), id(found.get(0)));
    assertEquals(0, ok(200, pos("GET", RECEIPTS + "?receiptNo=NOPE", sup, null)).get("data").size());
    JsonNode receipt = ok(200, pos("GET", RECEIPTS + "/" + sold.id(), sup, null));
    assertFalse(receipt.get("late").asBoolean());
    JsonNode line = receipt.get("lines").get(0);
    assertEquals(sold.lineId(), id(line));
    assertEquals(0, new BigDecimal("3").compareTo(new BigDecimal(line.get("remaining").asText())));
    assertEquals("34.49", money(line.get("refundable")));
    assertStatus(404, pos("GET", RECEIPTS + "/999999", sup, null));

    // a cashier may sell, not take back: a supervisor approves
    Till cash1 = signIn(openTill(cashier), cashier);
    long ret = id(ok(201, pos("POST", CARTS, cash1, "{}")).get("cart"));
    String one = "{\"lines\": [{\"lineId\": %d, \"quantity\": 1}]}".formatted(sold.lineId());
    assertCode(403, "PERMISSION_DENIED", pos("POST", CARTS + "/" + ret + "/returns", cash1, one));
    assertEquals(List.of("approval:INVALID_APPROVAL"), errors(pos("POST", CARTS + "/" + ret + "/returns", cash1,
        withApproval(one, cash1.employeeNo()))));
    JsonNode cart = ok(200, pos("POST", CARTS + "/" + ret + "/returns", cash1, withApproval(one,
        sup.employeeNo()))).get("cart");
    JsonNode back = cart.get("lines").get(0);
    assertEquals("RETURN", back.get("lineKind").asText());
    assertEquals(plank, back.get("productId").asLong());
    assertEquals("10.00", money(back.get("unitPrice")));
    assertEquals("-10.00", money(back.get("lineAmount")));
    // the taxes as charged, a third of each: 0.50 and 1.00 (of 2.99)
    assertEquals("-1.50", money(back.get("taxAmount")));
    assertEquals(sup.employeeId(), back.get("approvedByEmployeeId").asLong());
    assertEquals(YARD, back.get("locationId").asLong(), "the cart's location");
    assertEquals("-0.50", money(cart.get("gstAmount")));
    assertEquals("-1.00", money(cart.get("qstAmount")));
    assertEquals("-11.50", money(cart.get("total")));

    // no more than was sold; no discount on a return; no sale with it; only a completed sale's line
    assertEquals(List.of("lines[0].quantity:RETURN_EXCEEDS_SOLD"), errors(pos("POST", CARTS + "/" + ret
        + "/returns", cash1, "{\"lines\": [{\"lineId\": %d, \"quantity\": 3}]}".formatted(sold.lineId()))));
    long version = cart.get("version").asLong();
    assertTrue(errors(pos("PATCH", CARTS + "/" + ret, cash1, """
        {"version": %d, "lines": [{"id": %d, "discountPercent": 10}]}""".formatted(version, id(back))))
        .contains("lines[0].discountPercent:NOT_APPLICABLE"));
    // a cart of returns only takes no discount: the cart's discount is its sales' (§33.15 step 5b)
    List<String> cartDiscount = errors(pos("PATCH", CARTS + "/" + ret, cash1, """
        {"version": %d, "discountPercent": 10}""".formatted(version)));
    assertTrue(cartDiscount.contains("discountPercent:NOT_APPLICABLE"), cartDiscount.toString());
    assertEquals(List.of("lines[0].locationId:LOCATION_OF_ANOTHER_SITE"), errors(pos("PATCH", CARTS + "/" + ret,
        cash1, "{\"version\": %d, \"lines\": [{\"id\": %d, \"locationId\": 3}]}".formatted(version, id(back)))));
    Till elsewhere = openTill(supervisor);
    long open = id(ok(201, pos("POST", CARTS, elsewhere, "{}")).get("cart"));
    long openLine = id(ok(200, pos("POST", CARTS + "/" + open + "/scans", elsewhere,
        "{\"scans\": [{\"code\": \"P-1\"}]}")).get("cart").get("lines").get(0));
    // a live cart's line is no receipt's: unknown there, so its product isn't filled in either
    assertEquals(List.of("lines[1].productId:REQUIRED", "lines[1].returnOfLineId:NOT_RETURNABLE"), errors(pos("POST",
        CARTS + "/" + ret + "/returns", cash1, withApproval("{\"lines\": [{\"lineId\": %d}]}".formatted(openLine),
            sup.employeeNo()))));

    // the refund: not on a tender that doesn't refund, not more than is due
    String payments = CARTS + "/" + ret + "/payments";
    assertEquals(List.of("tenderTypeId:TENDER_NOT_REFUNDABLE"), errors(pos("POST", payments, cash1, """
        {"tenderTypeId": %d, "amount": "5", "reference": "1", "bank": "B"}""".formatted(cheque))));
    assertEquals(List.of("amount:REFUND_EXCEEDS_DUE"), errors(pos("POST", payments, cash1, pay(cash, "12.00"))));
    // Mastercard paid nothing on the receipt: another tender, approved
    assertCode(403, "PERMISSION_DENIED", pos("POST", payments, cash1, card(mc, "5.00", "1111")));
    JsonNode refunded = ok(200, pos("POST", payments, cash1, withApproval(card(mc, "5.00", "1111"),
        sup.employeeNo()))).get("checkout");
    assertEquals("-5.00", money(refunded.get("payments").get(0).get("amount")));
    assertEquals("-6.50", money(refunded.get("balance")));
    assertEquals(sup.employeeId(), ((Number) row("SELECT approved_by_employee_id FROM pos_cart_lines WHERE id = ?",
        id(refunded.get("payments").get(0)))).longValue());
    // cash went in: it goes back without approval
    refunded = ok(200, pos("POST", payments, cash1, pay(cash, "6.50"))).get("checkout");
    assertTrue(refunded.get("settled").asBoolean(), refunded.toString());

    BigDecimal before = onHand(plank);
    JsonNode done = ok(200, pos("POST", CARTS + "/" + ret + "/complete", cash1, "{}")).get("cart");
    assertEquals("COMPLETED", done.get("status").asText());
    assertTrue(done.get("invoiceId").isNull(), "a return posts credit notes, no invoice");
    assertEquals(walkIn, done.get("invoicedCustomerId").asLong());
    String receiptNo = done.get("receiptNo").asText();
    assertEquals(0, before.add(BigDecimal.ONE).compareTo(onHand(plank)), "one plank back");

    // the receipt shows the line given back and the receipt it was bought on
    JsonNode printed = ok(200, pos("POST", CARTS + "/" + ret + "/receipts", cash1, "{\"language\": \"en\"}"));
    JsonNode printedLine = printed.get("receipt").get("lines").get(0);
    assertEquals(sold.receiptNo(), printedLine.get("returnOf").asText());
    assertEquals("-10.00", money(printedLine.get("amount")));
    assertTrue(printedLine.get("discount").isNull());
    assertTrue(printed.get("layout").toString().contains("Return - receipt " + sold.receiptNo()),
        printed.get("layout").toString());

    // the credit note of the receipt's invoice, at the price paid; the stock back at the cost it left at
    long creditId = ((Number) row("SELECT id FROM posted_sales_invoices WHERE customer_reference = ? AND kind = "
        + "'CREDIT_NOTE'", receiptNo)).longValue();
    JsonNode credit = ok(200, send("GET", SalesModule.POSTED_INVOICES_PATH + "/" + creditId, null, admin));
    assertEquals("11.50", money(credit.get("total")));
    assertEquals(sold.invoiceId(), credit.get("creditedInvoiceId").asLong());
    long creditLine = ((Number) row("""
        SELECT l.id FROM pos_transactions t
        JOIN sales_register_links k ON k.entry_id = t.register_entry_id AND k.kind = 'CREDIT_NOTE'
        JOIN posted_sales_invoice_lines l ON l.invoice_id = k.target_id
        WHERE l.line_no = 1 AND t.id = ?""",
        ret)).longValue();
    assertEquals(creditId, ((Number) row("SELECT invoice_id FROM posted_sales_invoice_lines WHERE id = ?",
        creditLine)).longValue());
    assertEquals("RETURN", row("SELECT credit_kind FROM posted_sales_invoice_lines WHERE id = ?", creditLine));
    long stockEntry = ((Number) row("SELECT id FROM inventory_entries WHERE product_id = ? AND source_line_id = ?",
        plank, creditLine)).longValue();
    assertTrue(row("SELECT applies_to_entry_id FROM inventory_entries WHERE id = ?", stockEntry) != null,
        "it brings back the sale's entry");
    assertEquals(0, new BigDecimal("4.00").compareTo((BigDecimal) row("SELECT SUM(cost_amount) FROM "
        + "inventory_value_entries WHERE entry_id = ?", stockEntry)));

    // the tenders' entry turned around: the till and the cards give back 11.50, receivables take it
    assertEntry(done.get("journalEntryId").asLong(), Map.of(receivables, "11.50"),
        Map.of(till, "6.50", cards, "5.00"));

    // the customer ledger: the credit note, and the refund applied to it
    List<String> ledger = new ArrayList<>();
    ok(200, send("QUERY", SalesModule.LEDGER_PATH, """
        {"where": {"field": "customerId", "op": "equals", "value": %d}, "sort": [{"field": "id"}]}"""
        .formatted(walkIn), admin)).get("data").forEach(e -> {
          if (e.get("sourceNo").asText().equals(receiptNo) || e.get("sourceId").asLong() == creditId) {
            ledger.add(e.get("entryType").asText() + ":" + money(e.get("amount")) + ":"
                + money(e.get("openAmount")));
          }
        });
    assertEquals(List.of("CREDIT_NOTE:-11.50:0.00", "REFUND:11.50:0.00"), ledger);

    // the register, below zero
    JsonNode register = ok(200, send("GET", SalesModule.REGISTER_PATH + "/" + done.get("registerEntryId").asLong(),
        null, admin));
    assertEquals("-11.50", money(register.get("total")));
    assertEquals("-11.50", money(register.get("paidAmount")));
    assertEquals("0.00", money(register.get("onAccount")));

    // the drawer gives back the cash
    JsonNode x = ok(200, pos("GET", DRAWER + "/x-report", signIn(cash1, supervisor), null));
    assertEquals("-6.50", money(x.get("cashExpected")));

    // what remains: 2 planks, 22.99; Visa still holds 20.00 of it, so 22.99 on Visa needs the permission
    receipt = ok(200, pos("GET", RECEIPTS + "/" + sold.id(), sup, null));
    assertEquals(0, new BigDecimal("2").compareTo(new BigDecimal(receipt.get("lines").get(0).get("remaining")
        .asText())));
    assertEquals("22.99", money(receipt.get("lines").get(0).get("refundable")));
    long rest = id(ok(201, pos("POST", CARTS, sup, "{}")).get("cart"));
    cart = ok(200, pos("POST", CARTS + "/" + rest + "/returns", sup, """
        {"lines": [{"lineId": %d, "quantity": 2, "locationId": %d}]}""".formatted(sold.lineId(), BACK)))
        .get("cart");
    assertEquals("-22.99", money(cart.get("total")));
    assertTrue(cart.get("lines").get(0).get("approvedByEmployeeId").isNull(), "the supervisor may");
    ok(200, pos("POST", CARTS + "/" + rest + "/payments", sup, card(visa, "22.99", "4242")));
    assertTrue(row("SELECT approved_by_employee_id FROM pos_cart_lines"
        + " WHERE line_kind = 'PAYMENT' AND transaction_id = ? LIMIT 1", rest)
        == null, "the supervisor holds pos.refund.otherTender");
    ok(200, pos("POST", CARTS + "/" + rest + "/complete", sup, "{}"));
    assertEquals("CANCELLED", ok(200, send("GET", SalesModule.POSTED_INVOICES_PATH + "/" + sold.invoiceId(), null,
        admin)).get("status").asText(), "credited in full");
    assertEquals(0, new BigDecimal("2").compareTo((BigDecimal) row("SELECT COALESCE(SUM(on_hand), 0) FROM "
        + "inventory_balances WHERE product_id = ? AND location_id = ?", plank, BACK)));
    receipt = ok(200, pos("GET", RECEIPTS + "/" + sold.id(), sup, null));
    assertEquals(0, receipt.get("lines").get(0).get("remaining").decimalValue().signum());
  }

  @Test
  void pastTheReturnDaysAReturnNeedsPosReturnLate() throws Exception {
    Till sup = openTill(supervisor);
    Sold sold = sell(sup, "1", pay(cash, "11.50"));
    sql("UPDATE pos_transactions SET business_date = ? WHERE id = ?", LocalDate.now().minusDays(40), sold.id());
    assertTrue(ok(200, pos("GET", RECEIPTS + "/" + sold.id(), sup, null)).get("late").asBoolean());

    Till desk = signIn(openTill(returner), returner);
    Till other = signIn(desk, returner);
    long ret = id(ok(201, pos("POST", CARTS, desk, "{}")).get("cart"));
    String one = "{\"lines\": [{\"lineId\": %d}]}".formatted(sold.lineId());
    assertCode(403, "PERMISSION_DENIED", pos("POST", CARTS + "/" + ret + "/returns", desk, one));
    // another returns clerk takes back too, but not late
    assertEquals(List.of("approval:INVALID_APPROVAL"), errors(pos("POST", CARTS + "/" + ret + "/returns", desk,
        withApproval(one, other.employeeNo()))));
    JsonNode cart = ok(200, pos("POST", CARTS + "/" + ret + "/returns", desk, withApproval(one,
        sup.employeeNo()))).get("cart");
    assertEquals(sup.employeeId(), cart.get("lines").get(0).get("approvedByEmployeeId").asLong());
    assertEquals("-11.50", money(cart.get("total")));
    ok(200, pos("POST", CARTS + "/" + ret + "/payments", desk, pay(cash, "11.50")));
    ok(200, pos("POST", CARTS + "/" + ret + "/complete", desk, "{}"));
  }

  // ---- helpers ----

  private record Till(long workstationId, String key, long registerId, String token, long employeeId,
      String employeeNo) {
  }

  /** lineId: its invoice's line, what a return names. */
  private record Sold(long id, long lineId, String receiptNo, long invoiceId, String total) {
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
    return t;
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
      BigDecimal debit = new BigDecimal(l.get("debit").asText());
      BigDecimal credit = new BigDecimal(l.get("credit").asText());
      if (debit.signum() != 0) {
        d.merge(account, debit, BigDecimal::add);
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

  private static HttpResponse<String> assertStatus(int status, HttpResponse<String> r) {
    assertEquals(status, r.statusCode(), r.body());
    return r;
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
