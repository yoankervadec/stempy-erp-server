package com.lesconstructionssapete.stempyerpserver.modules.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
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
 * Sales on account at the till (docs/ARCHITECTURE.md §33.15 step 7c1)
 * against MySQL: the ON_ACCOUNT tender for a customer with a credit limit,
 * part paid in cash; the invoice left open for the rest, due on the
 * customer's terms; the tenders' entry, the customer ledger, the register
 * entry and the receipt (due date, balance, signature); the refusals (no
 * customer, no account, over the limit) and the approval that lifts them;
 * the check again at completion; the tender type's setup rule. Step 7c2:
 * a return of a sale on account given back to the account first, a
 * post-void of one, and the store's cheque limit. Step 7d: payments on
 * account at the register, applied to the oldest invoices first, on the X
 * report and the receipt.
 */
class PosOnAccountMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PIN = "1234";
  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2;
  /** U1 admin; U2 the store's account. */
  private static final long U1 = 2, U2 = 3;
  private static final long SITE = 10, YARD = 1;
  private static final String CARTS = PosCartController.CARTS_PATH;
  private static final String DRAWER = PosDrawerController.DRAWER_PATH;
  private static final String RECEIPTS = PosReturnController.RECEIPTS_PATH;
  private static final String BALANCE = "/sales/reports/customer-balance?customerId=";

  private static MySqlTestStack stack;
  private static String admin;
  private static long store, walkIn, supervisor, cashierRole, cad;
  private static long till, receivables;
  private static long cash, account, cheque;
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosOnAccountMySqlTest.class, AuthSettings.defaults(), PosOnAccountMySqlTest::seed);
    for (String u : List.of("U1", "STORE")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\": \"%s\"}"
        .formatted(LocalDate.now().withDayOfYear(1)), admin));
    till = stack.idOf("gl_accounts", "account_no", ACME, "1015");
    receivables = stack.idOf("gl_accounts", "account_no", ACME, "1200");
    cash = stack.idOf("tender_types", ACME, "CASH");
    account = stack.idOf("tender_types", ACME, "ACCOUNT");
    cheque = stack.idOf("tender_types", ACME, "CHEQUE");
    ok(201, send("POST", "/pricing/reason-codes", "{\"code\": \"MISTAKE\", \"name\": \"Mistake\", \"kind\": \"VOID\"}",
        admin));
    supervisor = stack.idOf("pos_roles", ACME, "SUPERVISOR");
    cashierRole = stack.idOf("pos_roles", ACME, "CASHIER");
    cad = stack.idOf("currencies", ACME, "CAD");
    walkIn = customer("Walk-in", "");
    store = id(ok(201, send("POST", PosModule.STORES_PATH, """
        {"code": "MILL", "name": "Sawmill counter", "siteId": %d, "walkInCustomerId": %d}"""
        .formatted(SITE, walkIn), admin)));
    ok(201, send("POST", DevicesModule.STORE_ACCOUNTS_PATH, "{\"userId\": %d, \"siteId\": %d}".formatted(U2, SITE),
        admin));
    long unit = stack.idOf("units_of_measure", ACME, "UN");
    long category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\": \"LUMBER\", \"description\": \"Lumber\"}", admin)));
    long plank = id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "P-1", "name": "2x6x12", "type": "INVENTORY", "unitAmount": "10.00", "currencyId": %d,
         "unitOfMeasureId": %d, "productCategoryId": %d, "isEnabled": true}""".formatted(cad, unit, category),
        admin)));
    long journal = id(ok(201, send("POST", "/inventory/journals", """
        {"postingDate": "%s", "description": "Opening", "lines": [
         {"lineType": "OPENING", "productId": %d, "locationId": %d, "quantity": "1000", "unitCost": "4.00"}]}"""
        .formatted(LocalDate.now(), plank, YARD), admin)));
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

  @Test
  void aSaleOnAccountLeavesItsInvoiceOpenForTheRest() throws Exception {
    long contractor = customer("Contractor", ", \"creditLimit\": \"100\", \"paymentDays\": 15");
    Till t = openTill(cashierRole);

    // the walk-in never buys on account
    Till next = openTill(cashierRole);
    long anonymous = cart(next, null, "4");
    assertEquals(List.of("tenderTypeId:CUSTOMER_REQUIRED"), errors(pos("POST", CARTS + "/" + anonymous
        + "/payments", next, onAccount("45.99", null))));
    assertEquals(List.of("bank:NOT_APPLICABLE"), errors(pos("POST", CARTS + "/" + anonymous + "/payments", next,
        "{\"tenderTypeId\": %d, \"amount\": \"1.00\", \"bank\": \"BNC\"}".formatted(account))));

    // 4 planks, 45.99: 10.00 in cash, the rest on account with the customer's purchase order
    long id = cart(t, contractor, "4");
    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "10.00")));
    assertEquals(List.of("amount:CHANGE_NOT_ALLOWED"), errors(pos("POST", CARTS + "/" + id + "/payments", t,
        onAccount("40.00", null))), "on account charges what is left, no more");
    JsonNode checkout = ok(200, pos("POST", CARTS + "/" + id + "/payments", t, onAccount("35.99", "PO-77")))
        .get("checkout");
    assertTrue(checkout.get("settled").asBoolean(), checkout.toString());
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart");
    LocalDate today = LocalDate.parse(done.get("businessDate").asText());
    assertEquals("35.99", money(done.get("onAccountAmount")));
    assertEquals(today.plusDays(15).toString(), done.get("accountDueDate").asText());
    assertEquals("35.99", money(done.get("accountBalance")));
    assertEquals("10.00", money(done.get("paidAmount")), "what the store kept in money");

    // the invoice, due on the customer's terms, open for what went on account
    long invoiceId = done.get("invoiceId").asLong();
    JsonNode invoice = ok(200, send("GET", "/sales/posted-invoices/" + invoiceId, null, admin));
    assertEquals(today.plusDays(15).toString(), invoice.get("dueDate").asText());
    assertEquals(List.of("INVOICE:45.99:35.99", "PAYMENT:-10.00:0.00"), ledger(contractor));
    assertEquals("35.99", money(ok(200, send("GET", BALANCE + contractor, null, admin)).get("balance")));

    // the tenders' entry takes only the money against receivables; the register knows what went on account
    assertEntry(done.get("journalEntryId").asLong(), Map.of(till, "10.00"), Map.of(receivables, "10.00"));
    long registerEntry = done.get("registerEntryId").asLong();
    assertEquals("35.99", decimal(row("SELECT on_account FROM sales_register_entries WHERE id = ?",
        registerEntry)));
    assertEquals("10.00", decimal(row("SELECT paid_amount FROM sales_register_entries WHERE id = ?",
        registerEntry)));

    // the receipt: the tender with its purchase order, the due date, the balance, a line to sign
    JsonNode printed = ok(200, pos("POST", CARTS + "/" + id + "/receipts", t, "{\"language\": \"en\"}"));
    JsonNode receiptAccount = printed.get("receipt").get("account");
    assertEquals("35.99", money(receiptAccount.get("amount")));
    assertEquals(today.plusDays(15).toString(), receiptAccount.get("dueDate").asText());
    String plain = printed.get("layout").get("plain").asText();
    for (String expected : List.of("Au compte", "PO PO-77", "Due on account", "Account balance", "Signature: ___")) {
      assertTrue(plain.contains(expected), expected + " in\n" + plain);
    }
    JsonNode gift = ok(200, pos("POST", CARTS + "/" + id + "/receipts", t,
        "{\"language\": \"en\", \"gift\": true}"));
    assertTrue(gift.get("receipt").get("account").isNull(), "a gift receipt shows no money");
    assertFalse(gift.get("layout").get("plain").asText().contains("Signature"));

    // a second sale sees the first in the balance: 35.99 + 45.99 is within 100
    long again = cart(t, contractor, "4");
    ok(200, pos("POST", CARTS + "/" + again + "/payments", t, onAccount("45.99", null)));
    JsonNode second = ok(200, pos("POST", CARTS + "/" + again + "/complete", t, "{}")).get("cart");
    assertEquals("81.98", money(second.get("accountBalance")));
    assertTrue(second.get("journalEntryId").isNull(), "all on account: no money, no tenders' entry");
    assertEquals(List.of("INVOICE:45.99:35.99", "PAYMENT:-10.00:0.00", "INVOICE:45.99:45.99"), ledger(contractor));
  }

  @Test
  void beyondTheLimitAnApprovalIsNeeded() throws Exception {
    long small = customer("Small", ", \"creditLimit\": \"20\"");
    long none = customer("Cash only", "");
    Till t = openTill(cashierRole);
    Till boss = signIn(t, supervisor);
    Till other = signIn(t, cashierRole);
    t = signIn(t, cashierRole);

    Till next = openTill(cashierRole);
    long noAccount = cart(next, none, "4");
    assertEquals(List.of("tenderTypeId:NO_CREDIT_ACCOUNT"), errors(pos("POST", CARTS + "/" + noAccount
        + "/payments", next, onAccount("45.99", null))));

    long id = cart(t, small, "4");
    HttpResponse<String> refused = pos("POST", CARTS + "/" + id + "/payments", t, onAccount("45.99", null));
    assertEquals(List.of("amount:CREDIT_LIMIT_EXCEEDED"), errors(refused));
    JsonNode params = MySqlTestStack.json(refused).get("errors").get(0).get("params");
    assertEquals("20.00", money(params.get("limit")));
    assertEquals("0.00", money(params.get("balance")));
    assertEquals("20.00", money(params.get("available")));

    // another cashier can't approve it; a supervisor can, and is recorded on the payment
    assertEquals(List.of("approval:INVALID_APPROVAL"), errors(pos("POST", CARTS + "/" + id + "/payments", t,
        withApproval(onAccount("45.99", null), other.employeeNo()))));
    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, withApproval(onAccount("45.99", null),
        boss.employeeNo())));
    assertEquals(boss.employeeId(), ((Number) row("SELECT approved_by_employee_id FROM pos_cart_lines "
        + "WHERE transaction_id = ? AND payment_status = 'APPROVED'", id)).longValue());
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart");
    assertEquals("45.99", money(done.get("accountBalance")), "over the limit, approved");

    // the supervisor holds pos.account.overLimit: no approval to ask for, nothing recorded
    long theirs = cart(boss, none, "1");
    ok(200, pos("POST", CARTS + "/" + theirs + "/payments", boss, onAccount("11.50", null)));
    assertNull(row("SELECT approved_by_employee_id FROM pos_cart_lines"
        + " WHERE line_kind = 'PAYMENT' AND transaction_id = ?", theirs));
    ok(200, pos("POST", CARTS + "/" + theirs + "/complete", boss, "{}"));
  }

  @Test
  void completingChecksTheAccountAgain() throws Exception {
    long tight = customer("Tight", ", \"creditLimit\": \"50\"");
    Till t = openTill(cashierRole);
    Till boss = signIn(t, supervisor);
    t = signIn(t, cashierRole);

    long id = cart(t, tight, "4");
    JsonNode paid = ok(200, pos("POST", CARTS + "/" + id + "/payments", t, onAccount("45.99", null)))
        .get("checkout");
    // meanwhile the limit came down
    sql("UPDATE customers SET credit_limit = 10 WHERE id = ?", tight);
    HttpResponse<String> refused = pos("POST", CARTS + "/" + id + "/complete", t, "{}");
    assertCode(409, "CREDIT_LIMIT_EXCEEDED", refused);
    assertEquals("0.00", money(ok(200, send("GET", BALANCE + tight, null, admin)).get("balance")),
        "nothing posted");

    // void it, take it again with an approval: it completes
    long paymentId = paid.get("payments").get(0).get("id").asLong();
    ok(200, pos("POST", CARTS + "/" + id + "/payments/" + paymentId + "/void", t, null));
    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, withApproval(onAccount("45.99", null),
        boss.employeeNo())));
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart");
    assertNotNull(done.get("receiptNo").asText());
    assertEquals("45.99", money(done.get("accountBalance")));
  }

  @Test
  void aReturnGoesBackToTheAccountFirst() throws Exception {
    long builder = customer("Builder", ", \"creditLimit\": \"500\"");
    Till t = openTill(cashierRole);
    Till boss = signIn(t, supervisor);
    Till desk = signIn(t, returnsRole());
    // 4 planks, 45.99: 10.00 in cash, 35.99 on account
    long sale = cart(t, builder, "4");
    ok(200, pos("POST", CARTS + "/" + sale + "/payments", t, pay(cash, "10.00")));
    ok(200, pos("POST", CARTS + "/" + sale + "/payments", t, onAccount("35.99", null)));
    long invoiceId = ok(200, pos("POST", CARTS + "/" + sale + "/complete", t, "{}")).get("cart").get("invoiceId")
        .asLong();
    long lineId = id(ok(200, pos("GET", "/pos/receipts/" + sale, desk, null)).get("lines").get(0));

    // two planks back: 23.00, all of it to the account while the account holds it
    long ret = id(ok(201, pos("POST", CARTS, desk, "{}")).get("cart"));
    JsonNode cart = ok(200, pos("POST", CARTS + "/" + ret + "/returns", desk,
        "{\"lines\": [{\"lineId\": %d, \"quantity\": 2}]}".formatted(lineId))).get("cart");
    String back = new BigDecimal(cart.get("total").asText()).negate().setScale(2).toPlainString();
    assertEquals(builder, cart.get("customerId").asLong(), "the receipt's customer");
    HttpResponse<String> cashFirst = pos("POST", CARTS + "/" + ret + "/payments", desk, pay(cash, "5.00"));
    assertEquals(List.of("tenderTypeId:ACCOUNT_FIRST"), errors(cashFirst));
    assertEquals("35.99", money(MySqlTestStack.json(cashFirst).get("errors").get(0).get("params").get("left")),
        "what the receipt's account still holds");
    // with a supervisor's approval cash may go first (recorded), here taken back again
    JsonNode approved = ok(200, pos("POST", CARTS + "/" + ret + "/payments", desk,
        withApproval(pay(cash, "5.00"), boss.employeeNo()))).get("checkout");
    long cashBack = approved.get("payments").get(0).get("id").asLong();
    assertEquals(boss.employeeId(), ((Number) row("SELECT approved_by_employee_id FROM pos_cart_lines WHERE id = ?",
        cashBack)).longValue());
    ok(200, pos("POST", CARTS + "/" + ret + "/payments/" + cashBack + "/void", desk, null));
    JsonNode checkout = ok(200, pos("POST", CARTS + "/" + ret + "/payments", desk, onAccount(back, null)))
        .get("checkout");
    assertTrue(checkout.get("settled").asBoolean(), checkout.toString());
    JsonNode done = ok(200, pos("POST", CARTS + "/" + ret + "/complete", desk, "{}")).get("cart");
    assertEquals("-" + back, money(done.get("onAccountAmount")));
    assertTrue(done.get("accountDueDate").isNull());
    String owed = new BigDecimal("35.99").subtract(new BigDecimal(back)).toPlainString();
    assertEquals(owed, money(done.get("accountBalance")));
    assertTrue(done.get("journalEntryId").isNull(), "no money moved: no tenders' entry");
    // the credit note settled the invoice for that much; no refund in the ledger
    assertEquals(List.of("INVOICE:45.99:" + owed, "PAYMENT:-10.00:0.00", "CREDIT_NOTE:-" + back + ":0.00"),
        ledger(builder));
    assertEquals(owed, money(ok(200, send("GET", BALANCE + builder, null, admin)).get("balance")));
    JsonNode printed = ok(200, pos("POST", CARTS + "/" + ret + "/receipts", desk, "{\"language\": \"en\"}"));
    String plain = printed.get("layout").get("plain").asText();
    assertTrue(plain.contains("Account balance") && !plain.contains("Signature") && !plain.contains("Due on"),
        plain);

    // the other two planks: the account holds what is left of it (12.99), then the cash may go back
    long again = id(ok(201, pos("POST", CARTS, desk, "{}")).get("cart"));
    cart = ok(200, pos("POST", CARTS + "/" + again + "/returns", desk,
        "{\"lines\": [{\"lineId\": %d, \"quantity\": 2}]}".formatted(lineId))).get("cart");
    String rest = new BigDecimal(cart.get("total").asText()).negate().setScale(2).toPlainString();
    ok(200, pos("POST", CARTS + "/" + again + "/payments", desk, onAccount(owed, null)));
    String inCash = new BigDecimal(rest).subtract(new BigDecimal(owed)).toPlainString();
    assertEquals("10.00", inCash, "what was paid in cash comes back in cash");
    ok(200, pos("POST", CARTS + "/" + again + "/payments", desk, pay(cash, inCash)));
    done = ok(200, pos("POST", CARTS + "/" + again + "/complete", desk, "{}")).get("cart");
    assertEquals("0.00", money(done.get("accountBalance")));
    assertEquals("0.00", money(ok(200, send("GET", BALANCE + builder, null, admin)).get("balance")));
    assertEquals("CANCELLED", ok(200, send("GET", SalesModule.POSTED_INVOICES_PATH + "/" + invoiceId, null,
        admin)).get("status").asText(), "credited in full");
    assertEntry(done.get("journalEntryId").asLong(), Map.of(receivables, "10.00"), Map.of(till, "10.00"));
  }

  @Test
  void aPostVoidOfASaleOnAccountGivesItBackToTheAccount() throws Exception {
    long firm = customer("Firm", ", \"creditLimit\": \"500\"");
    Till sup = openTill(supervisor);
    long sale = cart(sup, firm, "2");
    ok(200, pos("POST", CARTS + "/" + sale + "/payments", sup, onAccount("23.00", "PO-9")));
    JsonNode sold = ok(200, pos("POST", CARTS + "/" + sale + "/complete", sup, "{}")).get("cart");
    assertEquals("23.00", money(ok(200, send("GET", BALANCE + firm, null, admin)).get("balance")));

    long pv = id(ok(201, pos("POST", RECEIPTS + "/" + sale + "/post-void", sup,
        "{\"reasonCode\": \"MISTAKE\"}")).get("cart"));
    assertEquals(List.of("amount:REFUND_EXCEEDS_DUE"), errors(pos("POST", CARTS + "/" + pv + "/payments", sup,
        onAccount("23.05", null))));
    ok(200, pos("POST", CARTS + "/" + pv + "/payments", sup, onAccount("23.00", null)));
    JsonNode done = ok(200, pos("POST", CARTS + "/" + pv + "/complete", sup, "{}")).get("cart");
    assertEquals("0.00", money(done.get("accountBalance")));
    assertEquals("0.00", money(ok(200, send("GET", BALANCE + firm, null, admin)).get("balance")));
    assertEquals("CANCELLED", ok(200, send("GET", SalesModule.POSTED_INVOICES_PATH + "/"
        + sold.get("invoiceId").asLong(), null, admin)).get("status").asText());
  }

  @Test
  void aChequeAboveTheStoresLimitNeedsAnApproval() throws Exception {
    JsonNode s = ok(200, send("GET", PosModule.STORES_PATH + "/" + store, null, admin));
    ok(200, send("PATCH", PosModule.STORES_PATH + "/" + store, "{\"version\": %d, \"chequeLimit\": \"40\"}"
        .formatted(s.get("version").asLong()), admin));
    try {
      Till t = openTill(cashierRole);
      Till boss = signIn(t, supervisor);
      t = signIn(t, cashierRole);
      long id = cart(t, null, "4"); // 45.99
      String big = "{\"tenderTypeId\": %d, \"amount\": \"45.99\", \"reference\": \"101\", \"bank\": \"BNC\"}"
          .formatted(cheque);
      HttpResponse<String> refused = pos("POST", CARTS + "/" + id + "/payments", t, big);
      assertEquals(List.of("amount:CHEQUE_LIMIT_EXCEEDED"), errors(refused));
      assertEquals("40.00", money(MySqlTestStack.json(refused).get("errors").get(0).get("params").get("limit")));
      // within the limit: no approval
      JsonNode within = ok(200, pos("POST", CARTS + "/" + id + "/payments", t,
          "{\"tenderTypeId\": %d, \"amount\": \"40.00\", \"reference\": \"102\", \"bank\": \"BNC\"}"
              .formatted(cheque))).get("checkout");
      ok(200, pos("POST", CARTS + "/" + id + "/payments/" + within.get("payments").get(0).get("id").asLong()
          + "/void", t, null));
      ok(200, pos("POST", CARTS + "/" + id + "/payments", t, withApproval(big, boss.employeeNo())));
      assertEquals(boss.employeeId(), ((Number) row("SELECT approved_by_employee_id FROM pos_cart_lines "
          + "WHERE transaction_id = ? AND payment_status = 'APPROVED'", id)).longValue());
      ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}"));
    } finally {
      JsonNode now = ok(200, send("GET", PosModule.STORES_PATH + "/" + store, null, admin));
      ok(200, send("PATCH", PosModule.STORES_PATH + "/" + store, "{\"version\": %d, \"chequeLimit\": null}"
          .formatted(now.get("version").asLong()), admin));
    }
  }

  @Test
  void aPaymentOnAccountSettlesTheOldestInvoicesFirst() throws Exception {
    long builder = customer("Payer", ", \"creditLimit\": \"500\"");
    long cashOnly = customer("No account", "");
    Till t = openTill(cashierRole);
    // two sales all on account: 45.99 each
    for (int i = 0; i < 2; i++) {
      long sale = cart(t, builder, "4");
      ok(200, pos("POST", CARTS + "/" + sale + "/payments", t, onAccount("45.99", null)));
      ok(200, pos("POST", CARTS + "/" + sale + "/complete", t, "{}"));
    }
    assertEquals("91.98", money(ok(200, send("GET", BALANCE + builder, null, admin)).get("balance")));

    // the payment is a customer's, above zero, and a cart of its own
    assertEquals(List.of("customerId:CUSTOMER_REQUIRED"), errors(pos("POST", CARTS, t,
        "{\"accountPayment\": \"10.00\"}")));
    assertEquals(List.of("customerId:CUSTOMER_REQUIRED"), errors(pos("POST", CARTS, t,
        "{\"customerId\": %d, \"accountPayment\": \"10.00\"}".formatted(walkIn))));
    assertEquals(List.of("accountPayment:MUST_BE_POSITIVE"), errors(pos("POST", CARTS, t,
        "{\"customerId\": %d, \"accountPayment\": \"0\"}".formatted(builder))));
    JsonNode started = ok(201, pos("POST", CARTS, t, "{\"customerId\": %d, \"accountPayment\": \"60.00\"}"
        .formatted(builder))).get("cart");
    long id = id(started);
    assertEquals("60.00", money(started.get("total")));
    assertEquals(List.of("accountPayment:ACCOUNT_PAYMENT_ALONE"), errors(pos("PATCH", CARTS + "/" + id, t, """
        {"version": %d, "lines": [{"productId": %d, "quantity": "1"}]}""".formatted(started.get("version")
            .asLong(), stack.idOf("products", "product_no", ACME, "P-1")))));
    assertEquals(List.of("tenderTypeId:NOT_ON_ACCOUNT"), errors(pos("POST", CARTS + "/" + id + "/payments", t,
        onAccount("60.00", null))));

    // 100.00 in cash: 40.00 back; the oldest invoice settled, the next one in part
    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "100.00")));
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart");
    assertEquals("60.00", money(done.get("paidAmount")));
    assertEquals("40.00", money(done.get("changeGiven")));
    assertEquals("31.98", money(done.get("accountBalance")));
    assertTrue(done.get("invoiceId").isNull(), "no sale, no invoice");
    assertEquals(List.of("INVOICE:45.99:0.00", "INVOICE:45.99:31.98", "PAYMENT:-60.00:0.00"), ledger(builder));
    assertEquals("31.98", money(ok(200, send("GET", BALANCE + builder, null, admin)).get("balance")));
    assertEntry(done.get("journalEntryId").asLong(), Map.of(till, "60.00"), Map.of(receivables, "60.00"));
    long registerEntry = done.get("registerEntryId").asLong();
    assertEquals("0.00", decimal(row("SELECT total FROM sales_register_entries WHERE id = ?", registerEntry)));
    assertEquals("60.00", decimal(row("SELECT paid_amount FROM sales_register_entries WHERE id = ?",
        registerEntry)));
    assertEquals("-60.00", decimal(row("SELECT on_account FROM sales_register_entries WHERE id = ?",
        registerEntry)));

    // the receipt: the payment, how it was paid, the balance left; nothing to sign
    String plain = ok(200, pos("POST", CARTS + "/" + id + "/receipts", t, "{\"language\": \"en\"}"))
        .get("layout").get("plain").asText();
    for (String expected : List.of("Payment on account", "Account balance", "31.98", "Payer")) {
      assertTrue(plain.contains(expected), expected + " in\n" + plain);
    }
    for (String absent : List.of("Signature", "Subtotal")) {
      assertFalse(plain.contains(absent), absent + " in\n" + plain);
    }

    // more than is owed: the rest stays open as a credit; a customer without an account may pay too
    long more = id(ok(201, pos("POST", CARTS, t, "{\"customerId\": %d, \"accountPayment\": \"50.00\"}"
        .formatted(builder))).get("cart"));
    ok(200, pos("POST", CARTS + "/" + more + "/payments", t,
        "{\"tenderTypeId\": %d, \"amount\": \"50.00\", \"reference\": \"101\", \"bank\": \"BNC\"}"
            .formatted(cheque)));
    assertEquals("-18.02", money(ok(200, pos("POST", CARTS + "/" + more + "/complete", t, "{}")).get("cart")
        .get("accountBalance")));
    assertEquals(List.of("INVOICE:45.99:0.00", "INVOICE:45.99:0.00", "PAYMENT:-60.00:0.00",
        "PAYMENT:-50.00:-18.02"), ledger(builder));
    long deposit = id(ok(201, pos("POST", CARTS, t, "{\"customerId\": %d, \"accountPayment\": \"10.00\"}"
        .formatted(cashOnly))).get("cart"));
    ok(200, pos("POST", CARTS + "/" + deposit + "/payments", t, pay(cash, "10.00")));
    ok(200, pos("POST", CARTS + "/" + deposit + "/complete", t, "{}"));
    assertEquals(List.of("PAYMENT:-10.00:-10.00"), ledger(cashOnly));

    // the X report (a supervisor's): the sales apart from the payments, what went on account
    Till sup = signIn(t, supervisor);
    JsonNode sales = ok(200, pos("GET", DRAWER + "/x-report", sup, null)).get("sales");
    assertEquals(2, sales.get("transactions").asInt(), sales.toString());
    assertEquals("91.98", money(sales.get("total")));
    assertEquals(2, sales.get("onAccount").get("transactions").asInt());
    assertEquals("91.98", money(sales.get("onAccount").get("total")));
    assertEquals(3, sales.get("accountPayments").get("transactions").asInt());
    assertEquals("120.00", money(sales.get("accountPayments").get("total")));

    // a payment isn't post-voided
    assertCode(409, "ACCOUNT_PAYMENT_RECEIPT", pos("POST", RECEIPTS + "/" + id + "/post-void", sup,
        "{\"reasonCode\": \"MISTAKE\"}"));
  }

  @Test
  void anOnAccountTenderTypePostsNothing() throws Exception {
    assertEquals(List.of("glAccountId:NO_ACCOUNT_FOR_KIND"), errors(send("POST", PosModule.TENDER_TYPES_PATH, """
        {"code": "ACCT2", "name": "Account", "kind": "ON_ACCOUNT", "glAccountId": %d}""".formatted(receivables),
        admin)));
    JsonNode made = ok(200, send("GET", PosModule.TENDER_TYPES_PATH + "/" + account, null, admin));
    assertEquals("ON_ACCOUNT", made.get("kind").asText());
    assertFalse(made.get("isCounted").asBoolean(), "nothing to count at the close");
    assertFalse(made.get("opensDrawer").asBoolean());
  }

  // ---- helpers ----

  private record Till(long workstationId, String key, long registerId, String token, long employeeId,
      String employeeNo) {
  }

  private static long returnsRoleId;

  /** A POS role that sells and takes returns, nothing more. */
  private static synchronized long returnsRole() throws Exception {
    if (returnsRoleId == 0) {
      returnsRoleId = id(ok(201, send("POST", StaffModule.POS_ROLES_PATH, """
          {"code": "RETURNS", "name": "Returns desk", "permissions": ["pos.sale.make", "pos.return.make"]}""",
          admin)));
    }
    return returnsRoleId;
  }

  private static long customer(String name, String more) throws Exception {
    return id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "%s", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4"%s}"""
        .formatted(name, cad, more), admin)));
  }

  /** A cart of planks, to the customer (null: the walk-in). */
  private static long cart(Till t, Long customerId, String quantity) throws Exception {
    long id = id(ok(201, pos("POST", CARTS, t, customerId == null ? "{}"
        : "{\"customerId\": " + customerId + "}")).get("cart"));
    ok(200, pos("POST", CARTS + "/" + id + "/scans", t, """
        {"scans": [{"code": "P-1", "quantity": "%s"}]}""".formatted(quantity)));
    return id;
  }

  private static String onAccount(String amount, String reference) {
    return reference == null ? pay(account, amount)
        : "{\"tenderTypeId\": %d, \"amount\": \"%s\", \"reference\": \"%s\"}".formatted(account, amount, reference);
  }

  private static String pay(long tender, String amount) {
    return "{\"tenderTypeId\": %d, \"amount\": \"%s\"}".formatted(tender, amount);
  }

  /** The customer's ledger entries as "TYPE:amount:open", in order. */
  private static List<String> ledger(long customerId) throws Exception {
    List<String> out = new ArrayList<>();
    ok(200, send("QUERY", SalesModule.LEDGER_PATH, """
        {"where": {"field": "customerId", "op": "equals", "value": %d}, "sort": [{"field": "id"}]}"""
        .formatted(customerId), admin)).get("data").forEach(e -> out.add(e.get("entryType").asText() + ":"
            + money(e.get("amount")) + ":" + money(e.get("openAmount"))));
    return out;
  }

  /** A paired workstation of the store with a register, its drawer opened by an employee of this POS role. */
  private static Till openTill(long posRole) throws Exception {
    String code = "C" + (++codes);
    JsonNode w = ok(201, send("POST", WorkstationController.PATH, "{\"code\": \"%s\", \"siteId\": %d}"
        .formatted(code, SITE), admin));
    long workstation = id(w);
    String key = ok(200, send("POST", WorkstationController.PATH + "/" + workstation + "/pair", """
        {"version": %d, "installId": "%s", "host": "%s", "platform": "mac", "clientVersion": "1.0"}"""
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
    String storeAccount = stack.login("STORE", PASSWORD);
    String token = ok(200, stack.send("POST", "/pos/sign-in", """
        {"employeeNo": "%s", "pin": "%s"}""".formatted(employeeNo, PIN), storeAccount, ACME,
        Map.of(DeviceKeys.HEADER, t.key()))).get("token").asText();
    return new Till(t.workstationId(), t.key(), t.registerId(), token, employee, employeeNo);
  }

  private static String withApproval(String body, String employeeNo) {
    return body.substring(0, body.lastIndexOf('}')) + ", \"approval\": {\"employeeNo\": \"" + employeeNo
        + "\", \"pin\": \"" + PIN + "\"}}";
  }

  /** The entry's debits and credits by account. */
  private static void assertEntry(long entryId, Map<Long, String> debits, Map<Long, String> credits)
      throws Exception {
    JsonNode entry = ok(200, send("GET", "/gl/journal-entries/" + entryId, null, admin));
    Map<Long, BigDecimal> d = new HashMap<>(), c = new HashMap<>();
    entry.get("lines").forEach(l -> {
      long a = l.get("accountId").asLong();
      BigDecimal debit = new BigDecimal(l.get("debit").asText());
      BigDecimal credit = new BigDecimal(l.get("credit").asText());
      if (debit.signum() != 0) {
        d.merge(a, debit, BigDecimal::add);
      }
      if (credit.signum() != 0) {
        c.merge(a, credit, BigDecimal::add);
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

  private static String decimal(Object v) {
    return new BigDecimal(v.toString()).setScale(2).toPlainString();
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
