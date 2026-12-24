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
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffModule;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.IdempotencyKey;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;

/**
 * Drawer sessions (docs/ARCHITECTURE.md §33.3, §33.15 step 4b) against MySQL:
 * a day at a drawer and the entries it posts, the float left for the next
 * session, the refusals, idempotent movements, a register without a drawer,
 * and the back office's view.
 */
class PosDrawerMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PIN = "1234";
  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2;
  /** U1 admin; U2 the store's account; U3 a back-office reader of sessions. */
  private static final long U1 = 2, U2 = 3, U3 = 4;
  private static final long SITE = 10;
  private static final String DRAWER = PosDrawerController.DRAWER_PATH;

  private static MySqlTestStack stack;
  private static String admin, reader;
  private static long store, till, safe, overShort, expense, supervisor, cashier;
  private static long cash, debit, visa, mc, cheque;
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosDrawerMySqlTest.class, AuthSettings.defaults(), PosDrawerMySqlTest::seed);
    for (String u : List.of("U1", "STORE", "READER")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    reader = stack.login("READER", PASSWORD);
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\": \"%s\"}"
        .formatted(LocalDate.now().withDayOfYear(1)), admin));
    till = account("1015");
    safe = account("1016");
    overShort = account("5900");
    expense = account("5100");
    cash = stack.idOf("tender_types", ACME, "CASH");
    debit = stack.idOf("tender_types", ACME, "DEBIT");
    visa = stack.idOf("tender_types", ACME, "VISA");
    mc = stack.idOf("tender_types", ACME, "MC");
    cheque = stack.idOf("tender_types", ACME, "CHEQUE");
    supervisor = stack.idOf("pos_roles", ACME, "SUPERVISOR");
    cashier = stack.idOf("pos_roles", ACME, "CASHIER");
    long cad = stack.idOf("currencies", ACME, "CAD");
    long walkIn = id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "Walk-in", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4"}"""
        .formatted(cad), admin)));
    store = id(ok(201, send("POST", PosModule.STORES_PATH, """
        {"code": "MILL", "name": "Sawmill counter", "siteId": %d, "walkInCustomerId": %d}"""
        .formatted(SITE, walkIn), admin)));
    ok(201, send("POST", DevicesModule.STORE_ACCOUNTS_PATH, "{\"userId\": %d, \"siteId\": %d}".formatted(U2, SITE),
        admin));
    for (String[] r : List.of(new String[] {"PAYOUT", "PAID_OUT"}, new String[] {"NOSALE", "NO_SALE"},
        new String[] {"DISC", "DISCOUNT"}, new String[] {"BARE", "PAID_OUT"}, new String[] {"FLOAT", "PAID_IN"},
        new String[] {"TILLIN", "PAID_IN"})) {
      ok(201, send("POST", "/pricing/reason-codes", "{\"code\": \"%s\", \"name\": \"%s\", \"kind\": \"%s\"}"
          .formatted(r[0], r[0], r[1]), admin));
    }
    reasonAccount("PAYOUT", expense);
    reasonAccount("FLOAT", safe);
    reasonAccount("TILLIN", till);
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
    seed.user(U1, "U1", "Admin", ACME).user(U2, "STORE", "Store", ACME).user(U3, "READER", "Reader", ACME);
    seed.member(U1, ACME).member(U2, ACME).member(U3, ACME);
    seed.role(ACME, 11, "STORE", List.of("devices.storeAccount.read"));
    seed.role(ACME, 12, "SESSION_READER", List.of("posAdmin.session.read"));
    seed.administrator(U1, ACME).assign(U2, ACME, 11).assign(U3, ACME, 12);
    seed.st().execute("""
        INSERT INTO sites (id, company_id, code, name, kind, default_location_id, created_by, updated_by, version,
                           country_code, is_enabled, created_at, updated_at) VALUES
          (10, 2, 'STORE', 'Sawmill counter', 'STORE', 1, 2, 2, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.st().execute("""
        INSERT INTO locations (id, company_id, site_id, code, name, purpose, is_sellable, negative_policy,
                               created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 2, 10, 'MILL-YARD', 'Yard', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
  }

  // ---- a day at the drawer ----

  @Test
  void aDayAtTheDrawerPostsWhatTheCashDidAndLeavesTheFloatForTomorrow() throws Exception {
    Till t = till(true, supervisor);
    JsonNode before = ok(200, pos("GET", DRAWER, t, null));
    assertTrue(before.get("session").isNull());
    assertEquals("0.00", before.get("lastClosingFloat").asText());
    assertEquals(t.registerCode(), before.get("register").get("code").asText());

    // the float, counted by denomination: 150.00, all of it from the safe
    JsonNode opened = ok(200, pos("POST", DRAWER + "/open", t, """
        {"openingFloat": {"denominations": [{"value": "20", "count": 5}, {"value": 10, "count": 4},
                                            {"value": "0.25", "count": 40}]}}"""));
    assertTrue(opened.get("warnings").isEmpty(), opened.toString());
    JsonNode session = opened.get("session");
    assertEquals(t.registerCode() + "-1", session.get("sessionNo").asText());
    assertEquals("150.00", session.get("openingFloat").asText());
    long sessionId = session.get("id").asLong();
    assertEntry(openingEntry(sessionId), Map.of(till, "150.00"), Map.of(safe, "150.00"));

    // a drop, a paid out, a paid in, a no sale
    JsonNode drop = ok(201, pos("POST", DRAWER + "/drops", t, "{\"amount\": \"100.00\"}"));
    assertEquals("DROP", drop.get("kind").asText());
    assertEquals(t.registerCode() + "-1/1", drop.get("movementNo").asText());
    assertEntry(drop.get("journalEntryId").asLong(), Map.of(safe, "100.00"), Map.of(till, "100.00"));
    JsonNode paidOut = ok(201, pos("POST", DRAWER + "/paid-outs", t, """
        {"amount": 20, "reasonCode": "PAYOUT", "note": "Coffee"}"""));
    assertEntry(paidOut.get("journalEntryId").asLong(), Map.of(expense, "20.00"), Map.of(till, "20.00"));
    assertEquals("Coffee", paidOut.get("note").asText());
    JsonNode paidIn = ok(201, pos("POST", DRAWER + "/paid-ins", t, """
        {"amount": "10.00", "reasonCode": "FLOAT"}"""));
    assertEquals(safe, paidIn.get("accountId").asLong(), "the reason's");
    assertEntry(paidIn.get("journalEntryId").asLong(), Map.of(till, "10.00"), Map.of(safe, "10.00"));
    JsonNode noSale = ok(201, pos("POST", DRAWER + "/no-sales", t, "{\"reasonCode\": \"NOSALE\"}"));
    assertTrue(noSale.get("journalEntryId").isNull());
    assertEquals("0.00", noSale.get("amount").asText());

    // the X report: 150 - 100 - 20 + 10 = 40 expected; nothing counted yet
    JsonNode x = ok(200, pos("GET", DRAWER + "/x-report", t, null));
    assertEquals("X", x.get("report").asText());
    assertEquals("40.00", x.get("cashExpected").asText());
    assertEquals(4, x.get("movements").size());
    assertEquals("100.00", x.get("totals").get("dropTotal").asText());
    assertEquals(1, x.get("totals").get("noSales").asInt());
    assertEquals(List.of("CASH:40.00", "DEBIT:0.00", "VISA:0.00", "MC:0.00", "CHEQUE:0.00"), tenders(x));
    assertTrue(x.get("tenders").get(0).get("counted").isNull());

    // the blind count: cash 38.00 (2.00 short), 30.00 left for tomorrow, 8.00 to the safe
    JsonNode z = ok(200, pos("POST", DRAWER + "/close", t, close("38.00", "30.00")));
    assertEquals("Z", z.get("report").asText());
    assertEquals("CLOSED", z.get("status").asText());
    assertEquals("40.00", z.get("cashExpected").asText());
    assertEquals("38.00", z.get("cashCounted").asText());
    assertEquals("-2.00", z.get("cashOverShort").asText());
    assertEquals("30.00", z.get("closingFloat").asText());
    assertEquals("8.00", z.get("cashToSafe").asText());
    assertEquals("-2.00", z.get("tenders").get(0).get("overShort").asText());
    assertEquals(t.employeeNo(), z.get("closedBy").get("employeeNo").asText());
    long closing = z.get("closingJournalEntryId").asLong();
    assertEntry(closing, Map.of(overShort, "2.00", safe, "8.00"), Map.of(till, "10.00"));
    // the till's account holds what stays in the drawer
    assertEquals(new BigDecimal("30.00"), balance(till, sessionId));

    // the session is done: the next one starts from the float left
    assertCode(409, "NO_OPEN_SESSION", pos("POST", DRAWER + "/drops", t, "{\"amount\": 1}"));
    JsonNode after = ok(200, pos("GET", DRAWER, t, null));
    assertTrue(after.get("session").isNull());
    assertEquals("30.00", after.get("lastClosingFloat").asText());
    assertEquals("Z", ok(200, pos("GET", DRAWER + "/last-report", t, null)).get("report").asText());
    JsonNode second = ok(200, pos("POST", DRAWER + "/open", t, "{\"openingFloat\": {\"amount\": \"30.00\"}}"))
        .get("session");
    assertEquals(t.registerCode() + "-2", second.get("sessionNo").asText());
    assertTrue(row("SELECT opening_journal_entry_id FROM pos_sessions WHERE id = ?", second.get("id").asLong())
        == null, "the same float as left: nothing moves");
    ok(200, pos("POST", DRAWER + "/close", t, close("30.00", "0")));
    // a float above what was left takes the rest from the safe
    long third = ok(200, pos("POST", DRAWER + "/open", t, "{\"openingFloat\": {\"amount\": 50}}"))
        .get("session").get("id").asLong();
    assertEntry(openingEntry(third), Map.of(till, "50.00"), Map.of(safe, "50.00"));
  }

  @Test
  void anOverCountAndCardDifferencesPostAgainstOverShort() throws Exception {
    Till t = till(true, supervisor);
    ok(200, pos("POST", DRAWER + "/open", t, "{\"openingFloat\": {\"amount\": 100}}"));
    JsonNode z = ok(200, pos("POST", DRAWER + "/close", t, """
        {"counts": [{"tenderTypeId": %d, "amount": "101.00"}, {"tenderTypeId": %d, "amount": "5.00"},
                    {"tenderTypeId": %d, "amount": 0}, {"tenderTypeId": %d, "amount": 0},
                    {"tenderTypeId": %d, "amount": 0}],
         "closingFloat": "100.00"}""".formatted(cash, debit, visa, mc, cheque)));
    assertEquals("1.00", z.get("cashOverShort").asText());
    long card = account("1030");
    // 1.00 over in cash and 5.00 on debit; 101.00 counted less 100.00 left: 1.00 to the safe
    assertEntry(z.get("closingJournalEntryId").asLong(), Map.of(till, "1.00", card, "5.00", safe, "1.00"),
        Map.of(overShort, "6.00", till, "1.00"));
  }

  // ---- refusals ----

  @Test
  void theDrawerRoutesRefuseInOrder() throws Exception {
    Till t = till(true, supervisor);
    assertCode(409, "NO_OPEN_SESSION", pos("GET", DRAWER + "/x-report", t, null));
    assertCode(409, "NO_OPEN_SESSION", pos("POST", DRAWER + "/close", t, close("0", "0")));
    assertCode(404, "NO_CLOSED_SESSION", pos("GET", DRAWER + "/last-report", t, null));
    assertEquals(List.of("openingFloat:AMOUNT_OR_DENOMINATIONS"), errors(pos("POST", DRAWER + "/open", t,
        "{\"openingFloat\": {\"amount\": 1, \"denominations\": [{\"value\": 1, \"count\": 1}]}}")));
    assertEquals(List.of("openingFloat.denominations[1].value:DUPLICATE_DENOMINATION"),
        errors(pos("POST", DRAWER + "/open", t, """
            {"openingFloat": {"denominations": [{"value": "5.00", "count": 1}, {"value": 5, "count": 2}]}}""")));
    assertEquals(List.of("openingFloat.amount:TOO_MANY_DECIMALS"),
        errors(pos("POST", DRAWER + "/open", t, "{\"openingFloat\": {\"amount\": \"1.005\"}}")));
    ok(200, pos("POST", DRAWER + "/open", t, "{\"openingFloat\": {\"amount\": 50}}"));
    assertCode(409, "SESSION_ALREADY_OPEN", pos("POST", DRAWER + "/open", t, null));

    assertEquals(List.of("amount:REQUIRED"), errors(pos("POST", DRAWER + "/drops", t, "{}")));
    assertEquals(List.of("amount:MUST_BE_POSITIVE"), errors(pos("POST", DRAWER + "/drops", t, "{\"amount\": 0}")));
    for (String path : List.of("/paid-outs", "/paid-ins")) {
      assertEquals(List.of("amount:REQUIRED", "reasonCode:REQUIRED"), errors(pos("POST", DRAWER + path, t, "{}")));
    }
    assertEquals(List.of("reasonCode:UNKNOWN_REASON_CODE"), errors(pos("POST", DRAWER + "/paid-outs", t,
        "{\"amount\": 5, \"reasonCode\": \"DISC\"}")));
    assertEquals(List.of("reasonCode:UNKNOWN_REASON_CODE"), errors(pos("POST", DRAWER + "/paid-ins", t,
        "{\"amount\": 5, \"reasonCode\": \"PAYOUT\"}")), "a paid out's");
    // the account is the reason's, never the till's to name
    assertEquals(List.of("accountId:UNKNOWN_FIELD"), errors(pos("POST", DRAWER + "/paid-outs", t,
        "{\"amount\": 5, \"reasonCode\": \"PAYOUT\", \"accountId\": %d}".formatted(expense))));
    assertEquals(List.of("reasonCode:REASON_WITHOUT_ACCOUNT"), errors(pos("POST", DRAWER + "/paid-outs", t,
        "{\"amount\": 5, \"reasonCode\": \"BARE\"}")));
    assertEquals(List.of("reasonCode:TILL_ACCOUNT"), errors(pos("POST", DRAWER + "/paid-ins", t,
        "{\"amount\": 5, \"reasonCode\": \"TILLIN\"}")));
    sql("UPDATE gl_accounts SET is_enabled = FALSE WHERE id = ?", expense);
    try {
      assertEquals(List.of("reasonCode:ACCOUNT_DISABLED"), errors(pos("POST", DRAWER + "/paid-outs", t,
          "{\"amount\": 5, \"reasonCode\": \"PAYOUT\"}")));
    } finally {
      sql("UPDATE gl_accounts SET is_enabled = TRUE WHERE id = ?", expense);
    }
    assertEquals(List.of("reasonCode:UNKNOWN_REASON_CODE"), errors(pos("POST", DRAWER + "/no-sales", t,
        "{\"reasonCode\": \"PAYOUT\"}")));
    assertEquals(List.of("amount:UNKNOWN_FIELD"), errors(pos("POST", DRAWER + "/no-sales", t,
        "{\"reasonCode\": \"NOSALE\", \"amount\": 1}")));

    // the count: every counted tender, nothing else, no more left than counted
    assertEquals(List.of("counts:COUNT_MISSING"), errors(pos("POST", DRAWER + "/close", t, """
        {"counts": [{"tenderTypeId": %d, "amount": 50}], "closingFloat": 0}""".formatted(cash))));
    assertEquals(List.of("counts[0].tenderTypeId:NOT_COUNTED"), errors(pos("POST", DRAWER + "/close", t, """
        {"counts": [{"tenderTypeId": 999999, "amount": 50}], "closingFloat": 0}""")));
    assertEquals(List.of("counts[1].tenderTypeId:DUPLICATE_TENDER"), errors(pos("POST", DRAWER + "/close", t, """
        {"counts": [{"tenderTypeId": %d, "amount": 1}, {"tenderTypeId": %d, "amount": 1}]}"""
        .formatted(cash, cash))));
    assertEquals(List.of("closingFloat:MORE_THAN_COUNTED"),
        errors(pos("POST", DRAWER + "/close", t, close("50.00", "60.00"))));
    assertEquals(List.of("closingFloat:REQUIRED"), errors(pos("POST", DRAWER + "/close", t, close("50.00", null))));
    // nothing of it was written
    assertEquals("OPEN", ok(200, pos("GET", DRAWER + "/x-report", t, null)).get("status").asText());
  }

  @Test
  void eachActionNeedsItsPosPermissionAndAPosSession() throws Exception {
    Till t = till(true, cashier);
    ok(200, pos("GET", DRAWER, t, null));
    assertCode(403, "PERMISSION_DENIED", pos("POST", DRAWER + "/open", t, null));
    assertCode(403, "PERMISSION_DENIED", pos("POST", DRAWER + "/drops", t, "{\"amount\": 1}"));
    assertCode(403, "PERMISSION_DENIED", pos("GET", DRAWER + "/x-report", t, null));
    assertCode(403, "PERMISSION_DENIED", pos("POST", DRAWER + "/close", t, null));
    // an account session never holds a pos.* permission
    assertCode(403, "PERMISSION_DENIED", stack.send("GET", DRAWER, null, stack.login("STORE", PASSWORD), ACME,
        Map.of(DeviceKeys.HEADER, t.key())));
  }

  @Test
  void aWorkstationWithoutARegisterOrADisabledOneCantOpen() throws Exception {
    Till t = till(true, supervisor);
    sql("UPDATE pos_registers SET workstation_id = NULL WHERE id = ?", t.registerId());
    assertCode(409, "NOT_A_REGISTER", pos("GET", DRAWER, t, null));
    sql("UPDATE pos_registers SET workstation_id = ?, is_enabled = FALSE WHERE id = ?", t.workstationId(),
        t.registerId());
    assertCode(409, "REGISTER_DISABLED", pos("POST", DRAWER + "/open", t, null));
    sql("UPDATE pos_registers SET is_enabled = TRUE WHERE id = ?", t.registerId());
    ok(200, pos("POST", DRAWER + "/open", t, null));
  }

  @Test
  void theSetupMustNameTheAccountsWhatMovesPostsTo() throws Exception {
    Till t = till(true, supervisor);
    long setup = ((Number) row("SELECT id FROM pos_setup WHERE company_id = ? AND deleted_at IS NULL", ACME))
        .longValue();
    sql("UPDATE pos_setup SET safe_account_id = NULL WHERE id = ?", setup);
    try {
      HttpResponse<String> r = pos("POST", DRAWER + "/open", t, "{\"openingFloat\": {\"amount\": 10}}");
      assertCode(409, "POS_SETUP_INCOMPLETE", r);
      assertTrue(MySqlTestStack.json(r).get("detail").asText().contains("safeAccountId"), r.body());
      ok(200, pos("POST", DRAWER + "/open", t, null)); // no float, nothing to post
      assertCode(409, "POS_SETUP_INCOMPLETE", pos("POST", DRAWER + "/drops", t, "{\"amount\": 1}"));
    } finally {
      sql("UPDATE pos_setup SET safe_account_id = ? WHERE id = ?", safe, setup);
    }
  }

  @Test
  void aCashierSeesTheSessionsMovementsButNoTotals() throws Exception {
    Till t = till(true, supervisor);
    assertCode(409, "NO_OPEN_SESSION", pos("GET", DRAWER + "/movements", t, null));
    ok(200, pos("POST", DRAWER + "/open", t, "{\"openingFloat\": {\"amount\": 50}}"));
    assertTrue(ok(200, pos("GET", DRAWER + "/movements", t, null)).get("data").isEmpty());
    JsonNode drop = ok(201, pos("POST", DRAWER + "/drops", t, "{\"amount\": 5, \"note\": \"Noon\"}"));
    ok(201, pos("POST", DRAWER + "/no-sales", t, "{\"reasonCode\": \"NOSALE\"}"));
    // the register's next cashier, without pos.report.read
    sql("UPDATE employees SET pos_role_id = ? WHERE employee_no = ?", cashier, t.employeeNo());
    assertCode(403, "PERMISSION_DENIED", pos("GET", DRAWER + "/x-report", t, null));
    JsonNode answer = ok(200, pos("GET", DRAWER + "/movements", t, null));
    assertEquals(1, answer.size(), "the movements and nothing added up: " + answer);
    assertEquals(2, answer.get("data").size());
    ((com.fasterxml.jackson.databind.node.ObjectNode) drop).remove(List.of("layout", "printer", "escpos"));
    assertEquals(drop, answer.get("data").get(0), "as the drop answered, without its print");
    assertEquals("NO_SALE", answer.get("data").get(1).get("kind").asText());
  }

  // ---- idempotency ----

  @Test
  void aMovementRetriedWithItsKeyIsRecordedOnce() throws Exception {
    Till t = till(true, supervisor);
    ok(200, pos("POST", DRAWER + "/open", t, "{\"openingFloat\": {\"amount\": 100}}"));
    String key = UUID.randomUUID().toString();
    HttpResponse<String> first = pos("POST", DRAWER + "/drops", t, "{\"amount\": 25}", key);
    HttpResponse<String> again = pos("POST", DRAWER + "/drops", t, "{\"amount\": 25.00}", key);
    assertEquals(ok(201, first).get("id").asLong(), ok(201, again).get("id").asLong());
    assertEquals("true", again.headers().firstValue(PosDrawerController.REPLAYED_HEADER).orElse(null));
    assertFalse(first.headers().firstValue(PosDrawerController.REPLAYED_HEADER).isPresent());
    assertCode(409, "IDEMPOTENCY_KEY_REUSED", pos("POST", DRAWER + "/drops", t, "{\"amount\": 26}", key));
    assertEquals(1, ok(200, pos("GET", DRAWER + "/x-report", t, null)).get("movements").size());
  }

  // ---- registers without a drawer, or without a wired one ----

  @Test
  void aRegisterWithoutADrawerTakesNoCash() throws Exception {
    Till t = till(false, supervisor);
    assertEquals(List.of("openingFloat:NO_CASH_DRAWER"), errors(pos("POST", DRAWER + "/open", t,
        "{\"openingFloat\": {\"amount\": 10}}")));
    JsonNode opened = ok(200, pos("POST", DRAWER + "/open", t, null));
    assertFalse(opened.get("hasCashDrawer").asBoolean());
    assertTrue(opened.get("lastClosingFloat").isNull());
    assertCode(409, "NO_CASH_DRAWER", pos("POST", DRAWER + "/drops", t, "{\"amount\": 1}"));
    assertCode(409, "NO_CASH_DRAWER", pos("POST", DRAWER + "/no-sales", t, "{\"reasonCode\": \"NOSALE\"}"));
    JsonNode x = ok(200, pos("GET", DRAWER + "/x-report", t, null));
    assertTrue(x.get("cashExpected").isNull());
    assertEquals(List.of("DEBIT:0.00", "VISA:0.00", "MC:0.00", "CHEQUE:0.00"), tenders(x));
    assertEquals(List.of("counts[0].tenderTypeId:NOT_COUNTED"), errors(pos("POST", DRAWER + "/close", t,
        close("0", null))));
    JsonNode z = ok(200, pos("POST", DRAWER + "/close", t, """
        {"counts": [{"tenderTypeId": %d, "amount": 0}, {"tenderTypeId": %d, "amount": 0},
                    {"tenderTypeId": %d, "amount": 0}, {"tenderTypeId": %d, "amount": 0}]}"""
        .formatted(debit, visa, mc, cheque)));
    assertTrue(z.get("cashCounted").isNull() && z.get("closingJournalEntryId").isNull());
  }

  @Test
  void aDrawerTheWorkstationDoesntDriveIsAWarning() throws Exception {
    Till t = till(true, supervisor);
    sql("UPDATE workstations SET cash_drawer = 'NONE' WHERE id = ?", t.workstationId());
    JsonNode opened = ok(200, pos("POST", DRAWER + "/open", t, null));
    assertEquals("CASH_DRAWER_NOT_WIRED", opened.get("warnings").get(0).get("code").asText());

    // nothing opens it: a no sale has nothing to print, a drop's slip still prints
    assertTrue(opened.get("escpos").isNull());
    assertTrue(ok(201, pos("POST", DRAWER + "/no-sales", t, "{\"reasonCode\": \"NOSALE\"}")).get("escpos").isNull());
    JsonNode drop = ok(201, pos("POST", DRAWER + "/drops", t, "{\"amount\": 1}"));
    assertTrue(job(drop).endsWith(CUT) && !job(drop).contains(KICK));
    long sessionId = opened.get("session").get("id").asLong();
    assertTrue(ok(200, pos("POST", DRAWER + "/close/kick", t, null)).get("escpos").isNull());
    assertEquals(0L, kicksRecorded(sessionId), "nothing opened");
  }

  // ---- the kick, the slips and the printed reports ----

  @Test
  void theDrawerOpensAndEachMovementHasItsSlipToSign() throws Exception {
    Till t = till(true, supervisor);
    sql("UPDATE workstations SET receipt_printer_width = 'MM_58' WHERE id = ?", t.workstationId());
    assertCode(409, "NO_OPEN_SESSION", pos("POST", DRAWER + "/close/kick", t, null));
    JsonNode opened = ok(200, pos("POST", DRAWER + "/open", t, "{\"openingFloat\": {\"amount\": 100}}"));
    assertKickAlone(opened);
    assertFalse(ok(200, pos("GET", DRAWER, t, null)).has("escpos"), "reading the drawer opens nothing");
    assertKickAlone(ok(201, pos("POST", DRAWER + "/no-sales", t, "{\"reasonCode\": \"NOSALE\"}")));

    String key = UUID.randomUUID().toString();
    String body = "{\"amount\": \"12.50\", \"reasonCode\": \"PAYOUT\", \"note\": \"Café\"}";
    JsonNode out = ok(201, pos("POST", DRAWER + "/paid-outs", t, body, key));
    String plain = out.get("layout").get("plain").asText();
    assertEquals(32, out.get("layout").get("columns").asInt());
    for (String line : List.of("S O R T I E   D E   F O N D S", "No : " + t.registerCode() + "-1/2",
        "Caissier : " + t.employeeNo(), "Motif : PAYOUT", "Note : Café", "1 2 , 5 0", "Signature : ____")) {
      assertTrue(plain.contains(line), line + " in\n" + plain);
    }
    assertTrue(job(out).contains(KICK) && job(out).endsWith(CUT));
    assertTrue(out.has("printer"));
    // a retry answers the same job: the first answer may never have reached the till
    JsonNode again = ok(201, pos("POST", DRAWER + "/paid-outs", t, body, key));
    assertEquals(out, again);
    for (String[] m : List.of(new String[] {"/drops", "{\"amount\": 5}", "D É P Ô T"},
        new String[] {"/paid-ins", "{\"amount\": 5, \"reasonCode\": \"FLOAT\"}", "E N T R É E"})) {
      JsonNode slip = ok(201, pos("POST", DRAWER + m[0], t, m[1]));
      assertTrue(slip.get("layout").get("plain").asText().contains(m[2]), slip.toString());
      assertTrue(job(slip).contains(KICK) && job(slip).endsWith(CUT));
    }

    // the X report on paper, which doesn't open the drawer
    JsonNode x = ok(200, pos("GET", DRAWER + "/x-report", t, null));
    String xPlain = x.get("layout").get("plain").asText();
    assertTrue(xPlain.contains("R A P P O R T   X") && xPlain.contains("Sorties de fonds (1)")
        && xPlain.contains("Ouvertures sans vente") && !xPlain.contains("Signature"), xPlain);
    assertFalse(job(x).contains(KICK));

    // the drawer opened for the count is in the session's history; then the Z report, to sign
    long sessionId = opened.get("session").get("id").asLong();
    assertKickAlone(ok(200, pos("POST", DRAWER + "/close/kick", t, null)));
    assertEquals(1L, kicksRecorded(sessionId));
    JsonNode z = ok(200, pos("POST", DRAWER + "/close", t, close("87.00", "50.00")));
    String zPlain = z.get("layout").get("plain").asText();
    for (String line : List.of("R A P P O R T   Z", "-0,50", "Laissé dans le tiroir", "37,00", "Signature : ____")) {
      assertTrue(zPlain.contains(line), line + " in\n" + zPlain);
    }
    assertFalse(job(z).contains(KICK));
    JsonNode last = ok(200, pos("GET", DRAWER + "/last-report", t, null));
    assertEquals(z.get("cashCounted"), last.get("cashCounted"));
    assertTrue(last.get("layout").get("plain").asText().contains("R A P P O R T   Z"));
  }

  @Test
  void onlyWhoClosesOpensTheDrawerForTheCount() throws Exception {
    Till t = till(true, supervisor);
    ok(200, pos("POST", DRAWER + "/open", t, null));
    sql("UPDATE employees SET pos_role_id = ? WHERE employee_no = ?", cashier, t.employeeNo());
    assertCode(403, "PERMISSION_DENIED", pos("POST", DRAWER + "/close/kick", t, null));
    Till tablet = till(false, supervisor);
    assertTrue(ok(200, pos("POST", DRAWER + "/open", tablet, null)).get("escpos").isNull());
    assertCode(409, "NO_CASH_DRAWER", pos("POST", DRAWER + "/close/kick", tablet, null));
  }

  // ---- the back office ----

  @Test
  void theBackOfficeReadsSessionsAndReportsAndARegisterKeepsItsHistory() throws Exception {
    Till t = till(true, supervisor);
    long sessionId = ok(200, pos("POST", DRAWER + "/open", t, "{\"openingFloat\": {\"amount\": 20}}"))
        .get("session").get("id").asLong();
    ok(201, pos("POST", DRAWER + "/drops", t, "{\"amount\": 5}"));

    JsonNode session = ok(200, send("GET", PosDrawerController.SESSIONS_PATH + "/" + sessionId, null, reader));
    assertEquals("OPEN", session.get("status").asText());
    assertEquals("X", ok(200, send("GET", PosDrawerController.SESSIONS_PATH + "/" + sessionId + "/report", null,
        reader)).get("report").asText());
    JsonNode movements = ok(200, send("QUERY", PosModule.CASH_MOVEMENTS_PATH, """
        {"where": {"field": "sessionId", "op": "equals", "value": %d}}""".formatted(sessionId), reader)).get("data");
    assertEquals(1, movements.size());
    assertCode(404, "NOT_FOUND", send("GET", PosDrawerController.SESSIONS_PATH + "/999999/report", null, reader));
    assertEquals(403, send("GET", PosDrawerController.SESSIONS_PATH + "/" + sessionId + "/report", null,
        stack.login("STORE", PASSWORD)).statusCode());

    // while open, the register's workstation, drawer and till stay; with sessions, it stays
    JsonNode register = ok(200, send("GET", PosModule.REGISTERS_PATH + "/" + t.registerId(), null, admin));
    List<String> locked = new ArrayList<>();
    register.get("_meta").get("locked").forEach(f -> locked.add(f.asText()));
    assertEquals(List.of("cashAccountId", "hasCashDrawer", "workstationId"), locked.stream().sorted().toList());
    ok(200, pos("POST", DRAWER + "/close", t, close("15.00", "15.00")));
    assertCode(409, "RECORD_LOCKED", send("DELETE", PosModule.REGISTERS_PATH + "/" + t.registerId()
        + "?version=" + register.get("version").asLong(), null, admin));
  }

  // ---- helpers ----

  private record Till(long workstationId, String key, long registerId, String registerCode, String token,
      String employeeNo) {
  }

  /**
   * A paired workstation of the store with a wired drawer, its register
   * (with a drawer on the till account, or none), and an employee with this
   * POS role signed in on it.
   */
  private static Till till(boolean drawer, long posRole) throws Exception {
    String code = code();
    JsonNode w = ok(201, send("POST", WorkstationController.PATH, "{\"code\": \"%s\", \"siteId\": %d}"
        .formatted(code, SITE), admin));
    long workstation = id(w);
    String key = ok(200, send("POST", WorkstationController.PATH + "/" + workstation + "/pair", """
        {"version": %d, "installId": "%s", "host": "%s", "platform": "win", "clientVersion": "1.0"}"""
        .formatted(w.get("version").asLong(), UUID.randomUUID(), code), admin)).get("deviceKey").asText();
    sql("UPDATE workstations SET cash_drawer = 'RECEIPT_PRINTER' WHERE id = ?", workstation);
    JsonNode register = ok(201, send("POST", PosModule.REGISTERS_PATH, drawer ? """
        {"code": "%s", "name": "Till", "storeId": %d, "workstationId": %d, "cashAccountId": %d}"""
        .formatted(code, store, workstation, till) : """
        {"code": "%s", "name": "Tablet", "storeId": %d, "workstationId": %d, "hasCashDrawer": false}"""
        .formatted(code, store, workstation), admin));
    String employeeNo = "E" + code;
    long employee = id(ok(201, send("POST", StaffModule.EMPLOYEES_PATH, """
        {"employeeNo": "%s", "name": "%s", "homeSiteId": %d, "posRoleId": %d}"""
        .formatted(employeeNo, employeeNo, SITE, posRole), admin)));
    ok(200, send("POST", StaffModule.EMPLOYEES_PATH + "/" + employee + "/pin", "{\"pin\": \"" + PIN + "\"}", admin));
    String account = stack.login("STORE", PASSWORD);
    String token = ok(200, stack.send("POST", "/pos/sign-in", """
        {"employeeNo": "%s", "pin": "%s"}""".formatted(employeeNo, PIN), account, ACME,
        Map.of(DeviceKeys.HEADER, key))).get("token").asText();
    return new Till(workstation, key, id(register), code, token, employeeNo);
  }

  /** ESC p 0 25 250: the drawer's pulse; GS V 66 0: the cut. */
  private static final String KICK = "\u001Bp\u0000\u0019\u00FA", CUT = "\u001DVB\u0000";

  private static String job(JsonNode answer) {
    return new String(java.util.Base64.getDecoder().decode(answer.get("escpos").asText()),
        java.nio.charset.StandardCharsets.ISO_8859_1);
  }

  /** The drawer opens and no paper comes out. */
  private static void assertKickAlone(JsonNode answer) {
    assertTrue(answer.get("layout").isNull(), answer.toString());
    assertTrue(job(answer).endsWith(KICK), "nothing after the pulse");
  }

  private static long kicksRecorded(long sessionId) {
    return ((Number) row("SELECT COUNT(*) FROM audit_log WHERE entity = 'posSession' AND entity_id = ?"
        + " AND action = 'DRAWER_KICKED'", sessionId)).longValue();
  }

  private static void reasonAccount(String code, long account) throws Exception {
    sql("UPDATE reason_codes SET gl_account_id = ? WHERE company_id = ? AND code = ?", account, ACME, code);
  }

  /** Every counted tender at 0 but cash; closingFloat null: left out. */
  private static String close(String cashCounted, String closingFloat) {
    return """
        {"counts": [{"tenderTypeId": %d, "amount": "%s"}, {"tenderTypeId": %d, "amount": 0},
                    {"tenderTypeId": %d, "amount": 0}, {"tenderTypeId": %d, "amount": 0},
                    {"tenderTypeId": %d, "amount": 0}]%s}""".formatted(cash, cashCounted, debit, visa, mc, cheque,
        closingFloat == null ? "" : ", \"closingFloat\": \"" + closingFloat + "\"");
  }

  private static HttpResponse<String> pos(String method, String path, Till t, String body) throws Exception {
    return pos(method, path, t, body, null);
  }

  private static HttpResponse<String> pos(String method, String path, Till t, String body, String idempotencyKey)
      throws Exception {
    Map<String, String> headers = new HashMap<>();
    headers.put(DeviceKeys.HEADER, t.key());
    if (idempotencyKey != null) {
      headers.put(IdempotencyKey.HEADER, idempotencyKey);
    }
    return stack.send(method, path, body, t.token(), ACME, headers);
  }

  private static List<String> tenders(JsonNode report) {
    List<String> out = new ArrayList<>();
    report.get("tenders").forEach(l -> out.add(l.get("code").asText() + ":" + l.get("expected").asText()));
    return out;
  }

  private static long openingEntry(long sessionId) {
    Object id = row("SELECT opening_journal_entry_id FROM pos_sessions WHERE id = ?", sessionId);
    assertTrue(id != null, "an opening entry");
    return ((Number) id).longValue();
  }

  /** The entry's debits and credits per account. */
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
    assertEquals(amounts(debits), strip(d), "debits of " + entry);
    assertEquals(amounts(credits), strip(c), "credits of " + entry);
  }

  private static Map<Long, BigDecimal> amounts(Map<Long, String> in) {
    Map<Long, BigDecimal> out = new HashMap<>();
    in.forEach((k, v) -> out.put(k, new BigDecimal(v).stripTrailingZeros()));
    return out;
  }

  private static Map<Long, BigDecimal> strip(Map<Long, BigDecimal> in) {
    Map<Long, BigDecimal> out = new HashMap<>();
    in.forEach((k, v) -> out.put(k, v.stripTrailingZeros()));
    return out;
  }

  /** The account's balance over the entries of the session and its movements. */
  private static BigDecimal balance(long account, long sessionId) {
    Object v = row("""
        SELECT SUM(l.debit - l.credit) FROM gl_journal_lines l JOIN gl_journal_entries e ON e.id = l.entry_id
        WHERE l.account_id = ? AND (
          (e.source_type = 'pos.session' AND e.source_id = ?)
          OR (e.source_type = 'pos.cash-movement'
              AND e.source_id IN (SELECT id FROM pos_cash_movements WHERE session_id = ?)))""",
        account, sessionId, sessionId);
    return ((BigDecimal) v).setScale(2);
  }

  private static long account(String accountNo) {
    return stack.idOf("gl_accounts", "account_no", ACME, accountNo);
  }

  private static String code() {
    return "D" + (++codes);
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
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out.stream().sorted().toList();
  }
}
