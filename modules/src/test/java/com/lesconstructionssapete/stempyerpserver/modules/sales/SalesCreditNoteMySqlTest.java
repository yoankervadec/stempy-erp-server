package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.sales.events.SalesInvoicePosted;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.events.EventBus;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;

/**
 * Credit notes (docs/ARCHITECTURE.md §28.7) against MySQL: the mirror entry
 * and their own series, the invoice's customer, place and rate when they
 * credit one, the limit of what remains to credit, an invoice cancelled when
 * credited in full, and the link checked.
 */
class SalesCreditNoteMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String INVOICES = SalesModule.INVOICES_PATH;
  private static final String POSTED = SalesModule.POSTED_INVOICES_PATH;
  private static final String INVOICE_DATE = "2026-11-15";
  private static final String CREDIT_DATE = "2026-11-20";
  private static long cad, usd;

  static final List<SalesInvoicePosted> EVENTS = new CopyOnWriteArrayList<>();

  static final class ListenerModule implements ERPModule {
    @Override
    public String name() {
      return "test-credit-listener";
    }

    @Override
    public void registerEntities(EntityRegistry entityRegistry) {
    }

    @Override
    public void registerEventHandlers(EventBus eventBus, ServiceRegistry serviceRegistry) {
      eventBus.subscribe(SalesInvoicePosted.class, (uow, event) -> EVENTS.add(event));
    }
  }

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static String admin;
  private static long quebec, ontario, american;
  private static long bolts;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(SalesCreditNoteMySqlTest.class, AuthSettings.defaults(),
        SalesCreditNoteMySqlTest::seed, List.of(new ListenerModule()));
    stack.users().setPassword("U1", PASSWORD.toCharArray());
    admin = stack.login("U1", PASSWORD);
    uow = new UnitOfWorkFactory(stack.dataSource());

    cad = stack.idOf("currencies", ACME, "CAD");
    usd = stack.idOf("currencies", ACME, "USD");
    // the books: 2026 and the ca-accounts chart and sales setup
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\":\"2026-01-01\"}"));
    ok(201, send("POST", "/company/exchange-rates",
        "{\"currencyId\": %d, \"startingDate\": \"2026-01-01\", \"rate\": \"1.37\"}".formatted(usd)));
    // a later rate: a credit note of an older USD invoice still converts at the
    // invoice's 1.37
    ok(201, send("POST", "/company/exchange-rates",
        "{\"currencyId\": %d, \"startingDate\": \"2026-11-16\", \"rate\": \"1.50\"}".formatted(usd)));

    quebec = customer("Quebec client", cad, "CA", ",\"provinceCode\":\"QC\",\"postalCode\":\"H2X 1Y4\"");
    ontario = customer("Ontario client", cad, "CA", ",\"provinceCode\":\"ON\",\"postalCode\":\"M5V 2T6\"");
    american = customer("US client", usd, "US", "");
    long category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\":\"HW\",\"description\":\"Hardware\"}")));
    // stock is not what this test is about: SalesStockMySqlTest moves it (§30.8)
    bolts = id(ok(201, send("POST", "/masterdata/products", """
        {"type": "NON_INVENTORY", "productNo": "BOLT", "name": "Bolts", "unitAmount": "100.0000", "currencyId": %d, "unitOfMeasureId": %d,
         "productCategoryId": %d}""".formatted(cad, stack.idOf("units_of_measure", ACME, "UN"), category))));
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
  private static final long U1 = 2;

  private static void seed(TestSeed seed) throws SQLException {
    seed.companyWith(ACME, "ACME", TestSeed.WITH_ACCOUNTS);
    seed.currency(ACME, "USD", "US dollar");
    seed.user(U1, "U1", "Admin", ACME);
    seed.member(U1, ACME);
    seed.administrator(U1, ACME);
    // each user is an employee: their new invoices go to them (§33.11)
    seed.employee(ACME, "S1", "Staff 1", U1);
  }

  // ---- helpers ----

  private static HttpResponse<String> send(String method, String path, String body) throws Exception {
    return stack.send(method, path, body, admin);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static void refused(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    assertEquals(code, MySqlTestStack.json(r).get("code").asText(), r.body());
  }

  private static long id(JsonNode row) {
    return row.get("id").asLong();
  }

  private static long customer(String name, long currency, String country, String more) throws Exception {
    return id(
        ok(201, send("POST", "/masterdata/customers", "{\"name\":\"%s\",\"currencyId\":%d,\"countryCode\":\"%s\"%s}"
            .formatted(name, currency, country, more))));
  }

  private static String bolts(int quantity) {
    return "{\"productId\": %d, \"quantity\": \"%d\"}".formatted(bolts, quantity);
  }

  /**
   * A posted Quebec invoice of {@code quantity} bolts (114.98 each with taxes).
   */
  private static JsonNode postedInvoice(int quantity) throws Exception {
    long id = id(ok(201, send("POST", INVOICES, "{\"customerId\": %d, \"invoiceDate\": \"%s\", \"lines\": [%s]}"
        .formatted(quebec, INVOICE_DATE, bolts(quantity)))));
    return ok(200, send("POST", INVOICES + "/" + id + "/post", null));
  }

  /**
   * A draft credit note of {@code invoice}; {@code more} adds header fields (with
   * a leading comma).
   */
  private static HttpResponse<String> creditNote(long invoice, String more, String lines) throws Exception {
    return send("POST", INVOICES, """
        {"kind": "CREDIT_NOTE", "creditedInvoiceId": %d, "invoiceDate": "%s"%s, "lines": [%s]}"""
        .formatted(invoice, CREDIT_DATE, more, lines));
  }

  private static HttpResponse<String> post(long id) throws Exception {
    return send("POST", INVOICES + "/" + id + "/post", null);
  }

  private static List<String> entryLines(long entryId) throws Exception {
    List<String> out = new ArrayList<>();
    for (JsonNode l : ok(200, send("GET", "/gl/journal-entries/" + entryId, null)).get("lines")) {
      boolean debit = !l.get("debit").isNull() && new BigDecimal(l.get("debit").asText()).signum() != 0;
      out.add(l.get("accountNo").asText() + (debit ? " D " + l.get("debit").asText()
          : " C " + l.get("credit")
              .asText()));
    }
    return out.stream().sorted().toList();
  }

  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out.stream().sorted().toList();
  }

  private static void assertAmount(String expected, JsonNode value) {
    assertEquals(0, new BigDecimal(expected).compareTo(new BigDecimal(value.asText())),
        "expected " + expected + ", was " + value);
  }

  // ---- crediting an invoice ----

  @Test
  void aCreditNoteOfAnInvoiceMirrorsItAndCountsAgainstIt() throws Exception {
    JsonNode invoice = postedInvoice(2);
    long invoiceId = id(invoice);

    JsonNode draft = ok(201, creditNote(invoiceId, "", bolts(1)));
    JsonNode note = ok(200, post(id(draft)));
    JsonNode after = ok(200, send("GET", POSTED + "/" + invoiceId, null));

    // what it didn't say comes from the invoice
    assertEquals(quebec, draft.get("customerId").asLong());
    assertEquals(cad, draft.get("currencyId").asLong());
    assertEquals("CA-QC", draft.get("placeOfSupply").asText());
    assertEquals("CREDIT_NOTE", note.get("kind").asText());
    assertTrue(note.get("invoiceNo").asText().matches("CN-\\d{6}"), note.get("invoiceNo").asText());
    assertAmount("114.98", note.get("total")); // positive amounts
    // the mirror: receivables credited, sales and taxes debited
    assertEquals(List.of("1200 C 114.98", "2310 D 5.00", "2320 D 9.98", "4000 D 100.00"),
        entryLines(note.get("journalEntryId").asLong()));
    assertEquals("sales.credit-note", ok(200, send("GET", "/gl/journal-entries/" + note.get("journalEntryId")
        .asLong(), null)).get("sourceType").asText());
    // the invoice: credited, still posted, its history says so
    assertEquals("POSTED", after.get("status").asText());
    assertAmount("114.98", after.get("creditedTotal"));
    assertEquals("CREDITED", ok(200, send("GET", POSTED + "/" + invoiceId + "/history", null)).get("data").get(0)
        .get("action").asText());
    SalesInvoicePosted event = EVENTS.stream().filter(e -> e.invoiceId() == id(note)).findFirst().orElseThrow();
    assertEquals("CREDIT_NOTE", event.kind());
    assertEquals(invoiceId, event.creditedInvoiceId());
    // the customer ledger: the credit note applied to the invoice, which stays open for the rest (§33.15 step 4d)
    JsonNode invoiceEntry = ledgerEntry(invoiceId);
    JsonNode noteEntry = ledgerEntry(id(note));
    assertEquals("CREDIT_NOTE", noteEntry.get("entryType").asText());
    assertAmount("-114.98", noteEntry.get("amount"));
    assertAmount("0", noteEntry.get("openAmount"));
    assertEquals(id(invoiceEntry), noteEntry.get("appliedToEntryId").asLong());
    assertAmount(new BigDecimal(invoice.get("total").asText()).subtract(new BigDecimal("114.98")).toPlainString(),
        invoiceEntry.get("openAmount"));
  }

  /** The customer ledger entry a posted invoice or credit note wrote. */
  private static JsonNode ledgerEntry(long postedId) throws Exception {
    JsonNode rows = ok(200, send("QUERY", SalesModule.LEDGER_PATH, """
        {"where": {"field": "sourceId", "op": "equals", "value": %d}}""".formatted(postedId))).get("data");
    assertEquals(1, rows.size(), rows.toString());
    return rows.get(0);
  }

  @Test
  void anInvoiceCreditedInFullIsCancelled() throws Exception {
    JsonNode invoice = postedInvoice(1);
    long invoiceId = id(invoice);

    ok(200, post(id(ok(201, creditNote(invoiceId, "", bolts(1))))));
    JsonNode cancelled = ok(200, send("GET", POSTED + "/" + invoiceId, null));

    assertEquals("CANCELLED", cancelled.get("status").asText());
    assertAmount(invoice.get("total").asText(), cancelled.get("creditedTotal"));
    assertEquals("[\"*\"]", cancelled.get("_meta").get("locked").toString());
    assertEquals(List.of("creditedInvoiceId:INVOICE_NOT_CREDITABLE"), errors(creditNote(invoiceId, "", bolts(1))));
  }

  @Test
  void notMoreThanRemainsCanBeCredited() throws Exception {
    long invoiceId = id(postedInvoice(2));
    ok(200, post(id(ok(201, creditNote(invoiceId, "", bolts(1))))));

    // 114.98 remain: two bolts is a warning on the draft, a refusal when posting
    JsonNode calculated = ok(200, send("POST", INVOICES + "/calculate", """
        {"kind": "CREDIT_NOTE", "creditedInvoiceId": %d, "invoiceDate": "%s", "lines": [%s]}"""
        .formatted(invoiceId, CREDIT_DATE, bolts(2))));
    long tooMuch = id(ok(201, creditNote(invoiceId, "", bolts(2))));
    HttpResponse<String> refused = post(tooMuch);

    assertEquals("CREDIT_EXCEEDS_INVOICE", calculated.get("warnings").get(0).get("code").asText());
    refused(409, "CREDIT_EXCEEDS_INVOICE", refused);
    JsonNode still = ok(200, send("GET", INVOICES + "/" + tooMuch, null));
    assertEquals("DRAFT", still.get("status").asText());
    assertEquals("DRAFT", still.get("status").asText());
    assertAmount("114.98", ok(200, send("GET", POSTED + "/" + invoiceId, null)).get("creditedTotal"));
  }

  @Test
  void aUsdInvoiceIsCreditedAtItsOwnRate() throws Exception {
    long invoiceId = id(ok(201, send("POST", INVOICES, """
        {"customerId": %d, "invoiceDate": "%s", "placeOfSupply": "CA-QC",
         "lines": [{"description": "Consulting", "quantity": "1", "unitPrice": "100"}]}"""
        .formatted(american, INVOICE_DATE))));
    JsonNode invoice = ok(200, post(invoiceId));

    // dated after the 1.50 rate, it still converts at the invoice's 1.37:
    // receivables net to zero
    JsonNode note = ok(200, post(id(ok(201, creditNote(invoiceId, "",
        "{\"description\": \"Consulting\", \"quantity\": \"1\", \"unitPrice\": \"100\"}")))));

    assertAmount("1.37", note.get("exchangeRate"));
    assertEquals(List.of("1200 C 157.52", "2310 D 6.85", "2320 D 13.67", "4000 D 137.00"),
        entryLines(note.get("journalEntryId").asLong()));
    assertEquals(List.of("1200 D 157.52", "2310 C 6.85", "2320 C 13.67", "4000 C 137.00"),
        entryLines(invoice.get("journalEntryId").asLong()));
    assertEquals("CANCELLED", ok(200, send("GET", POSTED + "/" + invoiceId, null)).get("status").asText());
  }

  // ---- the link, checked ----

  @Test
  void onlyACreditNoteCreditsAndOnlyAPostedInvoiceOfTheSameCustomer() throws Exception {
    long posted = id(postedInvoice(1));
    long draftInvoice = id(
        ok(201, send("POST", INVOICES, "{\"customerId\": %d, \"invoiceDate\": \"%s\", \"lines\": [%s]}"
            .formatted(quebec, INVOICE_DATE, bolts(1)))));
    long creditNote = id(ok(201, creditNote(posted, "", bolts(1))));

    assertEquals(List.of("creditedInvoiceId:NOT_A_CREDIT_NOTE"), errors(send("POST", INVOICES, """
        {"customerId": %d, "creditedInvoiceId": %d, "invoiceDate": "%s", "lines": [%s]}"""
        .formatted(quebec, posted, INVOICE_DATE, bolts(1)))));
    // a draft is no posted invoice: nothing to take the customer and currency from either
    assertTrue(errors(creditNote(draftInvoice, "", bolts(1))).contains("creditedInvoiceId:INVOICE_NOT_CREDITABLE"));
    assertTrue(errors(creditNote(creditNote, "", bolts(1))).contains("creditedInvoiceId:INVOICE_NOT_CREDITABLE"));
    assertEquals(List.of("customerId:CREDIT_CUSTOMER_MISMATCH"),
        errors(creditNote(posted, ", \"customerId\": " + ontario, bolts(1))));
    assertEquals(List.of("placeOfSupply:CREDIT_PLACE_MISMATCH"),
        errors(creditNote(posted, ", \"placeOfSupply\": \"CA-ON\"", bolts(1))));
    // a kind is chosen once (the rules, seeing the kind asked for, add that an
    // invoice credits nothing)
    assertEquals(List.of("creditedInvoiceId:NOT_A_CREDIT_NOTE", "kind:READ_ONLY"), errors(send("PATCH",
        INVOICES + "/" + creditNote, "{\"version\": 0, \"kind\": \"INVOICE\"}")));
  }

  @Test
  void anUnlinkedCreditNoteStandsAloneInItsOwnSeries() throws Exception {
    long goodwill = id(ok(201, send("POST", INVOICES, """
        {"kind": "CREDIT_NOTE", "customerId": %d, "invoiceDate": "%s",
         "lines": [{"description": "Goodwill", "quantity": "1", "unitPrice": "100"}]}"""
        .formatted(ontario, CREDIT_DATE))));

    JsonNode note = ok(200, post(goodwill));

    assertTrue(note.get("invoiceNo").asText().startsWith("CN-"));
    assertTrue(note.get("creditedInvoiceId").isNull());
    assertEquals(List.of("1200 C 113.00", "2310 D 13.00", "4000 D 100.00"),
        entryLines(note.get("journalEntryId").asLong()));
    // two series, each gapless whatever the other tests posted
    for (String prefix : List.of("INV-", "CN-")) {
      List<String> numbers = uow.executeReadOnly(u -> Jdbc.queryList(u,
          "SELECT invoice_no FROM posted_sales_invoices WHERE invoice_no LIKE ? ORDER BY invoice_no",
          rs -> rs.getString(1),
          prefix + "%"));
      for (int i = 0; i < numbers.size(); i++) {
        assertEquals(String.format("%s%06d", prefix, i + 1), numbers.get(i));
      }
    }
  }
}
