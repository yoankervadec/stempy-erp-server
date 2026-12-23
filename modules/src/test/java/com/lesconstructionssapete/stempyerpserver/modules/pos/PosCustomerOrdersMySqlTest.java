package com.lesconstructionssapete.stempyerpserver.modules.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesModule;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationController;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationService;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffModule;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.JobContext;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.Scheduler;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.TriggerType;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Customer orders taken at the till (docs/ARCHITECTURE.md §33.8, §33.15 step
 * 9d1) against MySQL: a cart switched to an order, a line taken from another
 * sellable location of the store's site, completed without payment into a
 * customer order and one reserved sales order per source location, its
 * receipt, the drawer's sales without it, the sales orders closed only with
 * it; a delivery taxed where it goes; the refusals (no customer, a quote too,
 * a return, a location not sellable or of another site, a delivery without
 * its address, order fields on a sale). Step 9d2: a deposit taken with the
 * order, below the store's minimum only with an approval, never on account;
 * a later deposit from a cart of its own, up to what is left; the ledger's
 * DEPOSIT entries out of the customer's balance, the deposits account
 * credited, the X report's deposits, the receipts, the post-void refusal.
 * Step 9e: a pickup of what is ready (fully reserved), the deposits paying
 * first and the rest paid, then the rest of the order on account; the
 * refusals (a line not ready, a cart with lines, a line in another cart, a
 * delivery order); a voided pickup cart releasing its lines; the X report's
 * pickups; a deposit applied that won't unapply; a delivery posted in the
 * back office applying the deposits. Step 9f1: a change cart cancelling a
 * line, what the deposits hold beyond the rest refunded in cash (the
 * ledger's DEPOSIT_RETURN, the sales order closed, the receipt, the X
 * report); a whole order cancelled by a cashier with an approval, its
 * deposits transferred to another order, then posted; orders done moving
 * to the posted orders. Planks at 10.00, taxed in Quebec.
 */
class PosCustomerOrdersMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final String PIN = "1234";
  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2;
  /** U1 admin; U2 the mill's store account; U3 the town store's. */
  private static final long U1 = 2, U2 = 3, U3 = 4;
  private static final long MILL_SITE = 10, TOWN_SITE = 20, MILL_YARD = 1, TOWN_FLOOR = 2, MILL_SHED = 3,
      MILL_DOCK = 4;
  private static final String CARTS = PosCartController.CARTS_PATH;
  private static final String DRAWER = PosDrawerController.DRAWER_PATH;

  private static MySqlTestStack stack;
  private static String admin;
  private static long mill, town, walkIn, supervisor, cashierRole, cad, plank;
  private static long till, deposits;
  private static long cash, onAccount;
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(PosCustomerOrdersMySqlTest.class, AuthSettings.defaults(), PosCustomerOrdersMySqlTest::seed);
    for (String u : List.of("U1", "MILL", "TOWN")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    ok(201, send("POST", "/gl/fiscal-years", "{\"startDate\": \"%s\"}"
        .formatted(LocalDate.now().withDayOfYear(1)), admin));
    till = stack.idOf("gl_accounts", "account_no", ACME, "1015");
    cash = stack.idOf("tender_types", ACME, "CASH");
    onAccount = stack.idOf("tender_types", ACME, "ACCOUNT");
    deposits = stack.idOf("gl_accounts", "account_no", ACME, "2400");
    ok(201, send("POST", "/pricing/reason-codes", "{\"code\": \"MISTAKE\", \"name\": \"Mistake\", \"kind\": \"VOID\"}",
        admin));
    supervisor = stack.idOf("pos_roles", ACME, "SUPERVISOR");
    cashierRole = stack.idOf("pos_roles", ACME, "CASHIER");
    cad = stack.idOf("currencies", ACME, "CAD");
    walkIn = customer("Walk-in");
    mill = id(ok(201, send("POST", PosModule.STORES_PATH, """
        {"code": "MILL", "name": "Sawmill counter", "siteId": %d, "walkInCustomerId": %d}"""
        .formatted(MILL_SITE, walkIn), admin)));
    town = id(ok(201, send("POST", PosModule.STORES_PATH, """
        {"code": "TOWN", "name": "Town store", "siteId": %d, "walkInCustomerId": %d}"""
        .formatted(TOWN_SITE, walkIn), admin)));
    ok(201, send("POST", DevicesModule.STORE_ACCOUNTS_PATH, "{\"userId\": %d, \"siteId\": %d}"
        .formatted(U2, MILL_SITE), admin));
    ok(201, send("POST", DevicesModule.STORE_ACCOUNTS_PATH, "{\"userId\": %d, \"siteId\": %d}"
        .formatted(U3, TOWN_SITE), admin));
    long unit = stack.idOf("units_of_measure", ACME, "UN");
    long category = id(ok(201, send("POST", "/masterdata/product-categories",
        "{\"code\": \"LUMBER\", \"description\": \"Lumber\"}", admin)));
    plank = id(ok(201, send("POST", "/masterdata/products", """
        {"productNo": "P-1", "name": "2x6x12", "type": "INVENTORY", "unitAmount": "10.00", "currencyId": %d,
         "unitOfMeasureId": %d, "productCategoryId": %d, "isEnabled": true}""".formatted(cad, unit, category),
        admin)));
    long journal = id(ok(201, send("POST", "/inventory/journals", """
        {"postingDate": "%s", "description": "Opening", "lines": [
         {"lineType": "OPENING", "productId": %d, "locationId": %d, "quantity": "1000", "unitCost": "4.00"},
         {"lineType": "OPENING", "productId": %d, "locationId": %d, "quantity": "1000", "unitCost": "4.00"},
         {"lineType": "OPENING", "productId": %d, "locationId": %d, "quantity": "1", "unitCost": "4.00"}]}"""
        .formatted(LocalDate.now(), plank, MILL_YARD, plank, TOWN_FLOOR, plank, MILL_SHED), admin)));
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
    seed.user(U1, "U1", "Admin", ACME).user(U2, "MILL", "Mill", ACME).user(U3, "TOWN", "Town", ACME);
    seed.member(U1, ACME).member(U2, ACME).member(U3, ACME);
    seed.role(ACME, 11, "STORE", List.of("devices.storeAccount.read"));
    seed.administrator(U1, ACME).assign(U2, ACME, 11).assign(U3, ACME, 11);
    seed.st().execute("""
        INSERT INTO sites (id, company_id, code, name, kind, default_location_id, created_by, updated_by, version,
                           province_code, country_code, is_enabled, created_at, updated_at) VALUES
          (10, 2, 'MILL', 'Sawmill counter', 'STORE', 1, 2, 2, 0, 'QC', 'CA', TRUE, UTC_TIMESTAMP(),
           UTC_TIMESTAMP()),
          (20, 2, 'TOWN', 'Town store', 'STORE', 2, 2, 2, 0, 'QC', 'CA', TRUE, UTC_TIMESTAMP(),
           UTC_TIMESTAMP())""");
    seed.st().execute("""
        INSERT INTO locations (id, company_id, site_id, code, name, purpose, is_sellable, negative_policy,
                               created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
          (1, 2, 10, 'MILL-YARD', 'Yard', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (2, 2, 20, 'TOWN-FLOOR', 'Floor', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(),
           UTC_TIMESTAMP()),
          (3, 2, 10, 'MILL-SHED', 'Shed', 'STOCK', TRUE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
          (4, 2, 10, 'MILL-DOCK', 'Dock', 'STOCK', FALSE, NULL, 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
  }

  // ---- tests ----

  @Test
  void anOrderIsTakenIntoACustomerOrderAndItsSalesOrders() throws Exception {
    long customer = customer("Deck builder");
    Till t = openTill(supervisor, MILL_SITE, mill, "MILL"); // a supervisor: the X report too
    long id = cart(t, customer, "4");
    JsonNode before = cartOf(t, id);
    long line = before.get("lines").get(0).get("id").asLong();
    // an order: 4 planks from the yard (the cart's location), 3 from the shed (1 in stock: 2 on backorder)
    JsonNode order = ok(200, pos("PATCH", CARTS + "/" + id, t, """
        {"version": %d, "isOrder": true, "requestedDate": "%s",
         "lines": [{"id": %d}, {"productId": %d, "quantity": "3", "locationId": %d}]}"""
        .formatted(before.get("version").asLong(), LocalDate.now().plusDays(7), line, plank, MILL_SHED)))
        .get("cart");
    assertTrue(order.get("isOrder").asBoolean(), order.toString());
    assertEquals("PICKUP", order.get("fulfillment").asText());
    assertEquals("CA-QC", order.get("placeOfSupply").asText());
    assertEquals(MILL_SHED, order.get("lines").get(1).get("locationId").asLong());
    assertEquals("80.48", money(order.get("total"))); // 70.00 taxed

    // completed, nothing paid (the store asks no minimum deposit): the customer order and a sales order per source
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart");
    assertEquals("COMPLETED", done.get("status").asText());
    assertTrue(done.get("invoiceId").isNull() && done.get("registerEntryId").isNull(), done.toString());
    assertTrue(done.get("depositAmount").isNull(), done.toString());
    long orderId = done.get("customerOrderId").asLong();
    JsonNode co = ok(200, send("GET", PosModule.CUSTOMER_ORDERS_PATH + "/" + orderId, null, admin));
    String orderNo = co.get("orderNo").asText();
    assertTrue(orderNo.matches("%04d\\d{6}".formatted(mill)), orderNo);
    assertEquals("OPEN", co.get("status").asText());
    assertEquals(customer, co.get("customerId").asLong());
    assertEquals(mill, co.get("storeId").asLong());
    assertEquals(id, co.get("transactionId").asLong());
    assertEquals("PICKUP", co.get("fulfillment").asText());
    assertEquals(LocalDate.now().plusDays(7).toString(), co.get("requestedDate").asText());
    assertEquals("80.48", money(co.get("total")));
    JsonNode lines = orderLines(orderId);
    assertEquals(2, lines.size(), lines.toString());
    assertEquals(MILL_YARD, lines.get(0).get("sourceLocationId").asLong());
    assertEquals(MILL_SHED, lines.get(1).get("sourceLocationId").asLong());
    long yardOrder = lines.get(0).get("salesOrderId").asLong();
    long shedOrder = lines.get(1).get("salesOrderId").asLong();
    assertTrue(yardOrder != shedOrder, co.toString());

    JsonNode yard = ok(200, send("GET", "/sales/orders/" + yardOrder, null, admin));
    assertEquals(orderNo, yard.get("customerOrderNo").asText());
    assertEquals(orderId, yard.get("customerOrderId").asLong());
    assertEquals(MILL_YARD, yard.get("locationId").asLong());
    assertEquals(customer, yard.get("customerId").asLong());
    assertEquals("45.99", money(yard.get("total")));
    assertEquals(lines.get(0).get("salesOrderLineId").asLong(), yard.get("lines").get(0).get("id").asLong());
    JsonNode shed = ok(200, send("GET", "/sales/orders/" + shedOrder, null, admin));
    assertEquals(MILL_SHED, shed.get("locationId").asLong());
    assertEquals("34.49", money(shed.get("total")));
    JsonNode reserved = ok(200, send("GET", "/sales/orders/" + shedOrder + "/reservations", null, admin));
    assertEquals(1, reserved.size(), reserved.toString());

    // the back office reads and posts them, but closes them only with their customer order
    assertCode(409, "PART_OF_A_CUSTOMER_ORDER", send("POST", "/sales/orders/" + shedOrder + "/close", "{}", admin));
    HttpResponse<String> changed = send("PATCH", "/sales/orders/" + shedOrder, "{\"version\": %d, \"notes\": \"x\"}"
        .formatted(shed.get("version").asLong()), admin);
    assertTrue(changed.statusCode() >= 400, changed.body());

    // its receipt says which order, picked up when; the drawer sold nothing
    String receipt = ok(200, pos("POST", CARTS + "/" + id + "/receipts", t, "{\"language\": \"en\"}"))
        .get("layout").get("plain").asText();
    for (String expected : List.of("Customer order " + orderNo, "Pickup at the store",
        "Wanted on " + LocalDate.now().plusDays(7), "Deck builder")) {
      assertTrue(receipt.contains(expected), expected + " in\n" + receipt);
    }
    JsonNode x = ok(200, pos("GET", DRAWER + "/x-report", t, null));
    assertEquals(0, x.get("sales").get("transactions").asInt(), x.toString());

    // the history of each says where it came from
    String history = ok(200, send("GET", PosModule.CUSTOMER_ORDERS_PATH + "/" + orderId + "/history", null, admin))
        .toString();
    assertTrue(history.contains("CREATED"), history);
    history = ok(200, send("GET", "/sales/orders/" + yardOrder + "/history", null, admin)).toString();
    assertTrue(history.contains(orderNo), history);
  }

  @Test
  void aDeliveryIsTaxedWhereItGoes() throws Exception {
    long customer = id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "Cottage owner", "currencyId": %d, "addressLine1": "12 Lake Rd", "city": "Ottawa",
         "countryCode": "CA", "provinceCode": "ON", "postalCode": "K1A 0B1"}""".formatted(cad), admin)));
    Till t = openTill(cashierRole, MILL_SITE, mill, "MILL");
    long id = cart(t, customer, "4");
    JsonNode delivery = ok(200, pos("PATCH", CARTS + "/" + id, t, """
        {"version": %d, "isOrder": true, "fulfillment": "DELIVERY"}""".formatted(cartOf(t, id).get("version")
        .asLong()))).get("cart");
    assertEquals("12 Lake Rd", delivery.get("deliveryAddressLine1").asText());
    assertEquals("ON", delivery.get("deliveryProvinceCode").asText());
    assertEquals("CA-ON", delivery.get("placeOfSupply").asText());
    assertEquals("45.20", money(delivery.get("total"))); // 40.00 and Ontario's HST

    long orderId = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart").get("customerOrderId")
        .asLong();
    JsonNode co = ok(200, send("GET", PosModule.CUSTOMER_ORDERS_PATH + "/" + orderId, null, admin));
    assertEquals("DELIVERY", co.get("fulfillment").asText());
    assertEquals("Ottawa", co.get("deliveryCity").asText());
    assertEquals("CA-ON", co.get("placeOfSupply").asText());
    JsonNode so = ok(200, send("GET", "/sales/orders/" + orderLines(orderId).get(0).get("salesOrderId").asLong(), null,
        admin));
    assertEquals("CA-ON", so.get("placeOfSupply").asText());
    assertEquals("45.20", money(so.get("total")));
    String receipt = ok(200, pos("POST", CARTS + "/" + id + "/receipts", t, "{\"language\": \"en\"}"))
        .get("layout").get("plain").asText();
    assertTrue(receipt.contains("Delivery to:") && receipt.contains("12 Lake Rd"), receipt);
  }

  @Test
  void anOrderIsACustomersOfSalesFromItsStore() throws Exception {
    long customer = customer("Fence builder");
    Till t = openTill(cashierRole, MILL_SITE, mill, "MILL");
    long id = cart(t, null, "2");
    long version = cartOf(t, id).get("version").asLong();
    long line = cartOf(t, id).get("lines").get(0).get("id").asLong();
    assertEquals(List.of("customerId:ORDER_CUSTOMER_REQUIRED"), errors(pos("PATCH", CARTS + "/" + id, t,
        "{\"version\": %d, \"isOrder\": true}".formatted(version))));
    assertEquals(List.of("customerId:ORDER_CUSTOMER_REQUIRED"), errors(pos("PATCH", CARTS + "/" + id, t,
        "{\"version\": %d, \"isOrder\": true, \"customerId\": %d}".formatted(version, walkIn))));
    assertEquals(List.of("isOrder:NOT_WITH_A_QUOTE"), errors(pos("PATCH", CARTS + "/" + id, t,
        "{\"version\": %d, \"isOrder\": true, \"isQuote\": true, \"customerId\": %d}"
            .formatted(version, customer))));
    // its sources: sellable locations of the store's site
    assertEquals(List.of("lines[0].locationId:LOCATION_NOT_SELLABLE"), errors(pos("PATCH", CARTS + "/" + id, t, """
        {"version": %d, "isOrder": true, "customerId": %d, "lines": [{"id": %d, "locationId": %d}]}"""
        .formatted(version, customer, line, MILL_DOCK))));
    assertEquals(List.of("lines[0].locationId:LOCATION_OF_ANOTHER_SITE"), errors(pos("PATCH", CARTS + "/" + id, t,
        """
        {"version": %d, "isOrder": true, "customerId": %d, "lines": [{"id": %d, "locationId": %d}]}"""
        .formatted(version, customer, line, TOWN_FLOOR))));
    // a delivery needs its address: this customer has no street on file
    assertEquals(List.of("deliveryAddressLine1:REQUIRED", "deliveryCity:REQUIRED"), errors(pos("PATCH",
        CARTS + "/" + id, t, """
        {"version": %d, "isOrder": true, "customerId": %d, "fulfillment": "DELIVERY"}"""
        .formatted(version, customer))));
    // a sale takes neither
    assertEquals(List.of("fulfillment:NOT_APPLICABLE", "lines[0].locationId:NOT_APPLICABLE"), errors(pos("PATCH",
        CARTS + "/" + id, t, """
        {"version": %d, "fulfillment": "PICKUP", "lines": [{"id": %d, "locationId": %d}]}"""
        .formatted(version, line, MILL_SHED))));

    // an order, switched back to a sale, drops its sources and becomes payable again
    JsonNode order = ok(200, pos("PATCH", CARTS + "/" + id, t, """
        {"version": %d, "isOrder": true, "customerId": %d, "lines": [{"id": %d, "locationId": %d}]}"""
        .formatted(version, customer, line, MILL_SHED))).get("cart");
    JsonNode sale = ok(200, pos("PATCH", CARTS + "/" + id, t, "{\"version\": %d, \"isOrder\": false}"
        .formatted(order.get("version").asLong()))).get("cart");
    assertTrue(sale.get("lines").get(0).get("locationId").isNull(), sale.toString());
    assertTrue(sale.get("fulfillment").isNull(), sale.toString());
    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "23.00")));
  }

  @Test
  void depositsAreTakenWithTheOrderAndLater() throws Exception {
    // the town store asks 20% down
    JsonNode store = ok(200, send("GET", PosModule.STORES_PATH + "/" + town, null, admin));
    ok(200, send("PATCH", PosModule.STORES_PATH + "/" + town, "{\"version\": %d, \"minimumDepositPercent\": \"20\"}"
        .formatted(store.get("version").asLong()), admin));
    long customer = customer("Shed builder");
    Till boss = openTill(supervisor, TOWN_SITE, town, "TOWN");
    Till t = openTill(cashierRole, TOWN_SITE, town, "TOWN");
    long id = cart(t, customer, "10");
    JsonNode order = ok(200, pos("PATCH", CARTS + "/" + id, t, "{\"version\": %d, \"isOrder\": true}"
        .formatted(cartOf(t, id).get("version").asLong()))).get("cart");
    assertEquals("114.98", money(order.get("total"))); // 100.00 taxed: 23.00 is the minimum

    // never on account; 20.00 is below the minimum: an approval
    assertEquals(List.of("tenderTypeId:NOT_ON_ACCOUNT"), errors(pos("POST", CARTS + "/" + id + "/payments", t,
        pay(onAccount, "20.00"))));
    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "20.00")));
    HttpResponse<String> below = pos("POST", CARTS + "/" + id + "/complete", t, "{}");
    assertCode(409, "DEPOSIT_BELOW_MINIMUM", below);
    assertTrue(below.body().contains("23,00"), below.body()); // the minimum, in the detail
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, """
        {"approval": {"employeeNo": "%s", "pin": "%s"}}""".formatted(boss.employeeNo(), PIN))).get("cart");
    assertEquals("20.00", money(done.get("depositAmount")));
    assertEquals(boss.employeeId(), done.get("depositApprovedByEmployeeId").asLong());
    assertEquals("20.00", money(done.get("paidAmount")));
    assertTrue(done.get("invoiceId").isNull(), done.toString());
    assertFalse(done.get("registerEntryId").isNull(), done.toString());
    long orderId = done.get("customerOrderId").asLong();
    assertEquals("20.00", money(ok(200, send("GET", PosModule.CUSTOMER_ORDERS_PATH + "/" + orderId, null, admin))
        .get("depositTotal")));
    assertEntry(done.get("journalEntryId").asLong(), Map.of(till, "20.00"), Map.of(deposits, "20.00"));
    // in the ledger, but not owed: the customer's balance leaves it out
    assertEquals(List.of("DEPOSIT:-20.00"), ledger(customer));
    assertEquals("0.00", money(ok(200, send("GET", "/sales/reports/customer-balance?customerId=" + customer, null,
        admin)).get("balance")));
    String receipt = ok(200, pos("POST", CARTS + "/" + id + "/receipts", t, "{\"language\": \"en\"}"))
        .get("layout").get("plain").asText();
    for (String expected : List.of("Deposit", "Deposits to date", "Left to pay", "94.98")) {
      assertTrue(receipt.contains(expected), expected + " in\n" + receipt);
    }
    assertCode(409, "ORDER_RECEIPT", pos("POST", PosReturnController.RECEIPTS_PATH + "/" + id + "/post-void",
        signIn(t, supervisor),
        "{\"reasonCode\": \"MISTAKE\"}"));

    // later, at another till: a cart of its own, up to what is left, the order's customer's
    long other = customer("Someone else");
    assertEquals(List.of("orderPayment:DEPOSIT_EXCEEDS_BALANCE"), errors(pos("POST", CARTS, boss, """
        {"customerId": %d, "depositOrderId": %d, "orderPayment": "95.00"}""".formatted(customer, orderId))));
    assertEquals(List.of("customerId:ORDER_OTHER_CUSTOMER"), errors(pos("POST", CARTS, boss, """
        {"customerId": %d, "depositOrderId": %d, "orderPayment": "50.00"}""".formatted(other, orderId))));
    long later = id(ok(201, pos("POST", CARTS, boss, """
        {"depositOrderId": %d, "orderPayment": "50.00"}""".formatted(orderId))).get("cart"));
    JsonNode paying = cartOf(boss, later);
    assertEquals(customer, paying.get("customerId").asLong()); // the order's
    assertEquals("50.00", money(paying.get("total")));
    assertEquals(List.of("tenderTypeId:NOT_ON_ACCOUNT"), errors(pos("POST", CARTS + "/" + later + "/payments",
        boss, pay(onAccount, "50.00"))));
    assertCode(409, "BALANCE_DUE", pos("POST", CARTS + "/" + later + "/complete", boss, "{}"));
    ok(200, pos("POST", CARTS + "/" + later + "/payments", boss, pay(cash, "60.00")));
    JsonNode paid = ok(200, pos("POST", CARTS + "/" + later + "/complete", boss, "{}")).get("cart");
    assertEquals("50.00", money(paid.get("depositAmount")));
    assertEquals("10.00", money(paid.get("changeGiven")));
    assertEquals(orderId, paid.get("customerOrderId").asLong());
    assertEntry(paid.get("journalEntryId").asLong(), Map.of(till, "50.00"), Map.of(deposits, "50.00"));
    assertEquals("70.00", money(ok(200, send("GET", PosModule.CUSTOMER_ORDERS_PATH + "/" + orderId, null, admin))
        .get("depositTotal")));
    assertEquals(List.of("DEPOSIT:-20.00", "DEPOSIT:-50.00"), ledger(customer));
    receipt = ok(200, pos("POST", CARTS + "/" + later + "/receipts", boss, "{\"language\": \"en\"}"))
        .get("layout").get("plain").asText();
    for (String expected : List.of("Payment on the order", "Deposits to date", "70.00", "44.98")) {
      assertTrue(receipt.contains(expected), expected + " in\n" + receipt);
    }
    // the first receipt, printed again, still stands where it stood
    receipt = ok(200, pos("POST", CARTS + "/" + id + "/receipts", boss, "{\"language\": \"en\"}"))
        .get("layout").get("plain").asText();
    assertTrue(receipt.contains("94.98"), receipt);

    // the X report: a deposit, no sale; the drawer holds the 50.00 kept
    JsonNode x = ok(200, pos("GET", DRAWER + "/x-report", boss, null));
    assertEquals(0, x.get("sales").get("transactions").asInt(), x.toString());
    assertEquals(1, x.get("sales").get("deposits").get("transactions").asInt(), x.toString());
    assertEquals("50.00", money(x.get("sales").get("deposits").get("total")));
    assertEquals("10.00", money(x.get("sales").get("changeGiven")));
  }


  @Test
  void aPickupTakesWhatIsReadyTheDepositsPayingFirst() throws Exception {
    long customer = customer("Barn builder", ", \"creditLimit\": \"500\", \"paymentDays\": 30");
    Till t = openTill(supervisor, MILL_SITE, mill, "MILL");
    // 4 planks from the yard, 3 from the shed (short of stock: not ready); 20.00 down
    long id = cart(t, customer, "4");
    JsonNode before = cartOf(t, id);
    ok(200, pos("PATCH", CARTS + "/" + id, t, """
        {"version": %d, "isOrder": true,
         "lines": [{"id": %d}, {"productId": %d, "quantity": "3", "locationId": %d}]}"""
        .formatted(before.get("version").asLong(), before.get("lines").get(0).get("id").asLong(), plank,
            MILL_SHED)));
    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "20.00")));
    long orderId = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart").get("customerOrderId")
        .asLong();
    String orderNo = ok(200, send("GET", PosModule.CUSTOMER_ORDERS_PATH + "/" + orderId, null, admin))
        .get("orderNo").asText();
    runJob();

    // the order as a pickup sees it: the yard's line ready, the shed's not
    JsonNode view = ok(200, pos("GET", CARTS + "/pickup?orderNo=" + orderNo, t, null));
    assertEquals(orderId, id(view));
    assertEquals("20.00", money(view.get("depositsHeld")));
    assertEquals("60.48", money(view.get("balance"))); // 80.48 less 20.00
    JsonNode lines = view.get("lines");
    assertTrue(lines.get(0).get("ready").asBoolean(), view.toString());
    assertFalse(lines.get(1).get("ready").asBoolean(), view.toString());
    long yardLine = id(lines.get(0));
    long shedLine = id(lines.get(1));

    // a pickup is a cart of its own, of what is ready
    long busy = cart(t, null, "1");
    assertCode(409, "PICKUP_ALONE", pos("POST", CARTS + "/" + busy + "/pickup", t, "{\"orderId\": %d}"
        .formatted(orderId)));
    ok(200, pos("POST", CARTS + "/" + busy + "/void", t, "{\"reasonCode\": \"MISTAKE\"}"));
    long first = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    assertEquals(List.of("lineIds[0]:LINE_NOT_READY"), errors(pos("POST", CARTS + "/" + first + "/pickup", t,
        "{\"orderId\": %d, \"lineIds\": [%d]}".formatted(orderId, shedLine))));
    // taken by a cart, a line is no other's until that cart lets go of it
    ok(200, pos("POST", CARTS + "/" + first + "/pickup", t, "{\"orderId\": %d}".formatted(orderId)));
    Till t2 = openTill(supervisor, MILL_SITE, mill, "MILL");
    long pickup = id(ok(201, pos("POST", CARTS, t2, "{}")).get("cart"));
    assertEquals(List.of("lineIds[0]:LINE_IN_ANOTHER_CART"), errors(pos("POST", CARTS + "/" + pickup + "/pickup",
        t2, "{\"orderId\": %d, \"lineIds\": [%d]}".formatted(orderId, yardLine))));
    ok(200, pos("POST", CARTS + "/" + first + "/void", t, "{\"reasonCode\": \"MISTAKE\"}"));
    t = t2;
    JsonNode held = ok(200, pos("POST", CARTS + "/" + pickup + "/pickup", t, "{\"orderId\": %d, \"lineIds\": [%d]}"
        .formatted(orderId, yardLine))).get("cart");
    assertEquals(customer, held.get("customerId").asLong()); // the order's
    assertEquals("45.99", money(held.get("pickupTotal"))); // the yard's 40.00 taxed
    assertEquals("20.00", money(held.get("depositApplied")));
    assertEquals("25.99", money(held.get("total")));

    ok(200, pos("POST", CARTS + "/" + pickup + "/payments", t, pay(cash, "26.00"))); // cash in nickels: 0.01 of rounding
    JsonNode done = ok(200, pos("POST", CARTS + "/" + pickup + "/complete", t, "{}")).get("cart");
    assertEquals("COMPLETED", done.get("status").asText());
    assertEquals(orderId, done.get("customerOrderId").asLong());
    assertEntry(done.get("journalEntryId").asLong(), Map.of(till, "26.00", deposits, "20.00"), null);
    assertEquals("0.01", money(done.get("cashRounding")));
    JsonNode co = ok(200, send("GET", PosModule.CUSTOMER_ORDERS_PATH + "/" + orderId, null, admin));
    assertEquals("PARTLY_FULFILLED", co.get("status").asText());
    assertEquals("20.00", money(co.get("depositApplied")));
    JsonNode fulfilled = orderLines(orderId).get(0);
    assertFalse(fulfilled.get("invoiceNo").isNull(), fulfilled.toString());
    assertEquals(LocalDate.now().toString(), fulfilled.get("fulfilledOn").asText());
    // the invoice, paid by the deposit and the cash: nothing owed
    List<String> ledger = ledger(customer);
    assertTrue(ledger.contains("DEPOSIT:-20.00") && ledger.contains("INVOICE:45.99"), ledger.toString());
    assertEquals("0.00", money(ok(200, send("GET", "/sales/reports/customer-balance?customerId=" + customer, null,
        admin)).get("balance")));
    // a deposit applied stays applied
    long deposit = ledgerRows(customer).stream().filter(e -> e.get("entryType").asText().equals("DEPOSIT"))
        .findFirst().map(PosCustomerOrdersMySqlTest::id).orElseThrow();
    assertCode(409, "DEPOSIT_APPLIED", send("POST", com.lesconstructionssapete.stempyerpserver.modules.sales
        .SalesModule.LEDGER_PATH + "/" + deposit + "/unapply", null, admin));

    String receipt = ok(200, pos("POST", CARTS + "/" + pickup + "/receipts", t, "{\"language\": \"en\"}"))
        .get("layout").get("plain").asText();
    for (String expected : List.of("P I C K U P", "Customer order " + orderNo, "2x6x12", "Invoiced", "45.99",
        "Deposits applied", "-20.00", "2 5 . 9 9")) {
      assertTrue(receipt.contains(expected), expected + " in\n" + receipt);
    }
    assertCode(409, "ORDER_RECEIPT", pos("POST", PosReturnController.RECEIPTS_PATH + "/" + pickup + "/post-void", t,
        "{\"reasonCode\": \"MISTAKE\"}"));
    JsonNode x = ok(200, pos("GET", DRAWER + "/x-report", t, null)).get("sales");
    assertEquals(1, x.get("pickups").get("transactions").asInt(), x.toString());
    assertEquals("45.99", money(x.get("pickups").get("total")));
    assertEquals("20.00", money(x.get("pickups").get("depositApplied")));

    // the shed restocked: the rest, on account
    long journal = id(ok(201, send("POST", "/inventory/journals", """
        {"postingDate": "%s", "description": "Restock", "lines": [
         {"lineType": "OPENING", "productId": %d, "locationId": %d, "quantity": "10", "unitCost": "4.00"}]}"""
        .formatted(LocalDate.now(), plank, MILL_SHED), admin)));
    ok(200, send("POST", "/inventory/journals/" + journal + "/post", null, admin));
    runJob();
    long rest = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    JsonNode restCart = ok(200, pos("POST", CARTS + "/" + rest + "/pickup", t, "{\"orderId\": %d}"
        .formatted(orderId))).get("cart");
    assertEquals("34.49", money(restCart.get("total"))); // no deposit left to apply
    ok(200, pos("POST", CARTS + "/" + rest + "/payments", t, pay(onAccount, "34.49")));
    JsonNode charged = ok(200, pos("POST", CARTS + "/" + rest + "/complete", t, "{}")).get("cart");
    assertEquals("34.49", money(charged.get("onAccountAmount")));
    // done, its deposits all applied: among the posted orders now (§33.15 step 9f1)
    assertEquals(404, send("GET", PosModule.CUSTOMER_ORDERS_PATH + "/" + orderId, null, admin).statusCode());
    JsonNode posted = ok(200, send("GET", PosModule.POSTED_CUSTOMER_ORDERS_PATH + "/" + orderId, null, admin));
    assertEquals("FULFILLED", posted.get("status").asText());
    assertEquals(orderNo, posted.get("orderNo").asText());
    assertFalse(posted.get("completedAt").isNull(), posted.toString());
    assertEquals(2, postedLines(orderId).size());
    assertEquals("34.49", money(ok(200, send("GET", "/sales/reports/customer-balance?customerId=" + customer, null,
        admin)).get("balance")));
    assertEquals(List.of("orderId:NOT_FOUND"), errors(pos("POST", CARTS + "/" + id(ok(201, pos("POST", CARTS, t,
        "{}")).get("cart")) + "/pickup", t, "{\"orderId\": %d}".formatted(orderId))));
    // its receipts still print, from the posted order
    receipt = ok(200, pos("POST", CARTS + "/" + pickup + "/receipts", t, "{\"language\": \"en\"}"))
        .get("layout").get("plain").asText();
    assertTrue(receipt.contains("Customer order " + orderNo) && receipt.contains("2x6x12"), receipt);
  }

  @Test
  void aDeliveryIsPostedInTheBackOfficeItsDepositsApplied() throws Exception {
    long customer = id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "Roofer", "currencyId": %d, "addressLine1": "5 Main St", "city": "Laval",
         "countryCode": "CA", "provinceCode": "QC", "postalCode": "H7N 1A1"}""".formatted(cad), admin)));
    Till t = openTill(cashierRole, MILL_SITE, mill, "MILL");
    long id = cart(t, customer, "2");
    ok(200, pos("PATCH", CARTS + "/" + id, t, "{\"version\": %d, \"isOrder\": true, \"fulfillment\": \"DELIVERY\"}"
        .formatted(cartOf(t, id).get("version").asLong())));
    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "10.00")));
    long orderId = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart").get("customerOrderId")
        .asLong();
    runJob();
    // not picked up at the till
    long pickup = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    assertCode(409, "NOT_A_PICKUP", pos("POST", CARTS + "/" + pickup + "/pickup", t, "{\"orderId\": %d}"
        .formatted(orderId)));

    // posted in the back office: its invoice, the deposit applied to it, the order fulfilled
    long salesOrder = orderLines(orderId).get(0).get("salesOrderId").asLong();
    ok(200, send("POST", "/sales/orders/" + salesOrder + "/post", null, admin));
    JsonNode co = ok(200, send("GET", PosModule.POSTED_CUSTOMER_ORDERS_PATH + "/" + orderId, null, admin));
    assertEquals("FULFILLED", co.get("status").asText());
    assertEquals("10.00", money(co.get("depositApplied")));
    assertFalse(postedLines(orderId).get(0).get("invoiceNo").isNull(), postedLines(orderId).toString());
    List<String> ledger = ledger(customer);
    assertTrue(ledger.contains("DEPOSIT:-10.00") && ledger.contains("INVOICE:23.00"), ledger.toString());
    assertEquals("13.00", money(ok(200, send("GET", "/sales/reports/customer-balance?customerId=" + customer, null,
        admin)).get("balance")));
  }

  @Test
  void aChangeCancelsLinesAndRefundsWhatTheDepositsHoldBeyond() throws Exception {
    long customer = customer("Fence builder");
    Till t = openTill(supervisor, MILL_SITE, mill, "MILL");
    // 4 planks from the yard, 2 from the shed; 50.00 down
    long id = cart(t, customer, "4");
    JsonNode before = cartOf(t, id);
    ok(200, pos("PATCH", CARTS + "/" + id, t, """
        {"version": %d, "isOrder": true,
         "lines": [{"id": %d}, {"productId": %d, "quantity": "2", "locationId": %d}]}"""
        .formatted(before.get("version").asLong(), before.get("lines").get(0).get("id").asLong(), plank,
            MILL_SHED)));
    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "50.00")));
    long orderId = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart").get("customerOrderId")
        .asLong();
    runJob();
    JsonNode lines = orderLines(orderId);
    long yardLine = id(lines.get(0));
    long yardOrder = lines.get(0).get("salesOrderId").asLong();
    BigDecimal yard = new BigDecimal(lines.get(0).get("lineAmount").asText())
        .add(new BigDecimal(lines.get(0).get("taxAmount").asText()));
    BigDecimal shed = new BigDecimal(lines.get(1).get("lineAmount").asText())
        .add(new BigDecimal(lines.get(1).get("taxAmount").asText()));
    String excess = new BigDecimal("50.00").subtract(shed).setScale(2).toPlainString();

    // a change is a cart of its own; it changes something; a reason for what it cancels
    long busy = cart(t, null, "1");
    assertCode(409, "CHANGE_ALONE", pos("POST", CARTS + "/" + busy + "/order-change", t, "{\"orderId\": %d}"
        .formatted(orderId)));
    ok(200, pos("POST", CARTS + "/" + busy + "/void", t, "{\"reasonCode\": \"MISTAKE\"}"));
    long change = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    ok(200, pos("POST", CARTS + "/" + change + "/order-change", t, "{\"orderId\": %d}".formatted(orderId)));
    assertCode(409, "NOTHING_TO_CHANGE", pos("POST", CARTS + "/" + change + "/complete", t, "{}"));
    assertEquals(List.of("reasonCode:REQUIRED"), errors(pos("POST", CARTS + "/" + change + "/order-change", t,
        "{\"orderId\": %d, \"lineIds\": [%d]}".formatted(orderId, yardLine))));
    assertEquals(List.of("reasonCode:UNKNOWN_REASON_CODE"), errors(pos("POST", CARTS + "/" + change
        + "/order-change", t, "{\"orderId\": %d, \"lineIds\": [%d], \"reasonCode\": \"MISTAKE\"}"
        .formatted(orderId, yardLine))));

    // any store changes an order, unless the POS setup says only the one that took it
    Till townTill = openTill(supervisor, TOWN_SITE, town, "TOWN");
    long elsewhere = id(ok(201, pos("POST", CARTS, townTill, "{}")).get("cart"));
    ok(200, pos("POST", CARTS + "/" + elsewhere + "/order-change", townTill, "{\"orderId\": %d}"
        .formatted(orderId))); // past the store's check
    JsonNode setup = ok(200, send("QUERY", PosModule.SETUP_PATH, "{}", admin)).get("data").get(0);
    assertTrue(setup.get("orderChangesAnyStore").asBoolean(), setup.toString());
    setup = ok(200, send("PATCH", PosModule.SETUP_PATH + "/" + id(setup), ("{\"version\": %d, "
        + "\"orderChangesAnyStore\": false}").formatted(setup.get("version").asLong()), admin));
    assertCode(409, "ORDER_OF_ANOTHER_STORE", pos("POST", CARTS + "/" + elsewhere + "/order-change", townTill,
        "{\"orderId\": %d}".formatted(orderId)));
    ok(200, send("PATCH", PosModule.SETUP_PATH + "/" + id(setup), "{\"version\": %d, \"orderChangesAnyStore\": true}"
        .formatted(setup.get("version").asLong()), admin));
    ok(200, pos("POST", CARTS + "/" + elsewhere + "/void", townTill, "{\"reasonCode\": \"MISTAKE\"}"));

    // the yard's line cancelled: the deposits hold more than the shed's line needs, the rest goes back
    JsonNode held = ok(200, pos("POST", CARTS + "/" + change + "/order-change", t, """
        {"orderId": %d, "lineIds": [%d], "reasonCode": "ORD_CUSTOMER"}""".formatted(orderId, yardLine)))
        .get("cart");
    assertEquals(customer, held.get("customerId").asLong());
    assertEquals(yard.setScale(2).toPlainString(), money(held.get("cancelledTotal")));
    assertEquals(excess, money(held.get("depositRefund")));
    assertEquals("-" + excess, money(held.get("total")));
    assertEquals(List.of("tenderTypeId:NOT_ON_ACCOUNT"), errors(pos("POST", CARTS + "/" + change + "/payments", t,
        pay(onAccount, excess))));
    assertCode(409, "BALANCE_DUE", pos("POST", CARTS + "/" + change + "/complete", t, "{}"));
    ok(200, pos("POST", CARTS + "/" + change + "/payments", t, pay(cash, excess)));
    // the page reloaded before completing: the cart and its payment are on the server, the order untouched
    JsonNode current = ok(200, pos("GET", CARTS + "/current", t, null));
    assertEquals(change, id(current.get("cart")));
    assertEquals(orderId, current.get("cart").get("changeOrderId").asLong());
    assertEquals(excess, money(current.get("cart").get("depositRefund")));
    assertEquals(1, current.get("checkout").get("payments").size(), current.toString());
    JsonNode untouched = ok(200, send("GET", PosModule.CUSTOMER_ORDERS_PATH + "/" + orderId, null, admin));
    assertEquals("0.00", money(untouched.get("cancelledTotal")));
    assertEquals("0.00", money(untouched.get("depositRefunded")));
    assertTrue(orderLines(orderId).get(0).get("cancelledOn").isNull(), orderLines(orderId).toString());
    assertEquals("OPEN", ok(200, send("GET", "/sales/orders/" + yardOrder, null, admin)).get("status").asText());
    assertEquals(List.of("DEPOSIT:-50.00"), ledger(customer));
    JsonNode done = ok(200, pos("POST", CARTS + "/" + change + "/complete", t, "{}")).get("cart");
    assertEquals("COMPLETED", done.get("status").asText());
    assertEquals(orderId, done.get("customerOrderId").asLong());
    assertEquals("ORD_CUSTOMER", done.get("changeReasonCode").asText());
    assertTrue(done.get("changeApprovedByEmployeeId").isNull(), done.toString()); // a supervisor's own
    assertEntry(done.get("journalEntryId").asLong(), Map.of(deposits, excess), Map.of(till, excess));
    assertFalse(done.get("registerEntryId").isNull(), done.toString());

    JsonNode co = ok(200, send("GET", PosModule.CUSTOMER_ORDERS_PATH + "/" + orderId, null, admin));
    assertEquals("OPEN", co.get("status").asText());
    assertEquals(yard.setScale(2).toPlainString(), money(co.get("cancelledTotal")));
    assertEquals(excess, money(co.get("depositRefunded")));
    JsonNode cancelled = orderLines(orderId).get(0);
    assertEquals(LocalDate.now().toString(), cancelled.get("cancelledOn").asText());
    assertEquals("ORD_CUSTOMER", cancelled.get("cancelReasonCode").asText());
    assertEquals(List.of("DEPOSIT:-50.00", "DEPOSIT_RETURN:" + excess), ledger(customer));
    assertEquals("0.00", money(ok(200, send("GET", "/sales/reports/customer-balance?customerId=" + customer, null,
        admin)).get("balance")));
    // the yard's sales order: its only line cancelled, closed (among the posted orders), nothing reserved
    assertEquals(404, send("GET", "/sales/orders/" + yardOrder, null, admin).statusCode());
    JsonNode so = ok(200, send("GET", com.lesconstructionssapete.stempyerpserver.modules.sales.SalesModule
        .POSTED_ORDERS_PATH + "/" + yardOrder, null, admin));
    assertEquals("CLOSED", so.get("status").asText(), so.toString());
    long soLine = lines.get(0).get("salesOrderLineId").asLong();
    assertEquals(0, count("SELECT COUNT(*) FROM inventory_demands WHERE demand_line_id = ?", soLine));
    runJob(); // the job lets go of what it reserved
    assertEquals(0, count("SELECT COUNT(*) FROM inventory_reservations WHERE demand_line_id = ?", soLine));

    // a cancelled line is no more to cancel, nor to pick up
    long again = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    assertEquals(List.of("lineIds[0]:LINE_CANCELLED"), errors(pos("POST", CARTS + "/" + again + "/order-change", t,
        "{\"orderId\": %d, \"lineIds\": [%d], \"reasonCode\": \"ORD_CUSTOMER\"}".formatted(orderId, yardLine))));
    assertEquals(List.of("lineIds[0]:LINE_CANCELLED"), errors(pos("POST", CARTS + "/" + again + "/pickup", t,
        "{\"orderId\": %d, \"lineIds\": [%d]}".formatted(orderId, yardLine))));
    ok(200, pos("POST", CARTS + "/" + again + "/void", t, "{\"reasonCode\": \"MISTAKE\"}"));

    String receipt = ok(200, pos("POST", CARTS + "/" + change + "/receipts", t, "{\"language\": \"en\"}"))
        .get("layout").get("plain").asText();
    for (String expected : List.of("O R D E R   C H A N G E", "2x6x12", "Cancelled", yard.setScale(2).toPlainString(),
        "Deposit refunded", excess)) {
      assertTrue(receipt.contains(expected), expected + " in\n" + receipt);
    }
    JsonNode x = ok(200, pos("GET", DRAWER + "/x-report", t, null)).get("sales");
    assertEquals(0, x.get("transactions").asInt(), x.toString());
    assertEquals(1, x.get("depositRefunds").get("transactions").asInt(), x.toString());
    assertEquals(excess, money(x.get("depositRefunds").get("total")));
  }

  @Test
  void aCancelledOrderTransfersItsDepositsAndIsPosted() throws Exception {
    long customer = customer("Patio builder");
    Till boss = openTill(supervisor, MILL_SITE, mill, "MILL");
    Till t = openTill(cashierRole, MILL_SITE, mill, "MILL");
    // two orders of the customer: the first 20.00 down, the second none
    long first = cart(t, customer, "2");
    ok(200, pos("PATCH", CARTS + "/" + first + "", t, "{\"version\": %d, \"isOrder\": true}"
        .formatted(cartOf(t, first).get("version").asLong())));
    ok(200, pos("POST", CARTS + "/" + first + "/payments", t, pay(cash, "20.00")));
    long orderId = ok(200, pos("POST", CARTS + "/" + first + "/complete", t, "{}")).get("cart")
        .get("customerOrderId").asLong();
    String orderNo = ok(200, send("GET", PosModule.CUSTOMER_ORDERS_PATH + "/" + orderId, null, admin))
        .get("orderNo").asText();
    long second = cart(t, customer, "2");
    ok(200, pos("PATCH", CARTS + "/" + second + "", t, "{\"version\": %d, \"isOrder\": true}"
        .formatted(cartOf(t, second).get("version").asLong())));
    long otherId = ok(200, pos("POST", CARTS + "/" + second + "/complete", t, "{}")).get("cart")
        .get("customerOrderId").asLong();
    String otherNo = ok(200, send("GET", PosModule.CUSTOMER_ORDERS_PATH + "/" + otherId, null, admin))
        .get("orderNo").asText();
    long stranger = customer("Stranger");
    long strangerCart = cart(boss, stranger, "1");
    ok(200, pos("PATCH", CARTS + "/" + strangerCart + "", boss, "{\"version\": %d, \"isOrder\": true}"
        .formatted(cartOf(boss, strangerCart).get("version").asLong())));
    long strangerOrder = ok(200, pos("POST", CARTS + "/" + strangerCart + "/complete", boss, "{}")).get("cart")
        .get("customerOrderId").asLong();

    // the whole first order cancelled, its 20.00 to the second: the same customer's, another order
    long change = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    String body = "{\"orderId\": %d, \"cancelOrder\": true, \"reasonCode\": \"ORD_SUPPLY\", "
        + "\"transferOrderId\": %d}";
    assertEquals(List.of("transferOrderId:SAME_ORDER"), errors(pos("POST", CARTS + "/" + change + "/order-change",
        t, body.formatted(orderId, orderId))));
    assertEquals(List.of("transferOrderId:ORDER_OTHER_CUSTOMER"), errors(pos("POST", CARTS + "/" + change
        + "/order-change", t, body.formatted(orderId, strangerOrder))));
    JsonNode held = ok(200, pos("POST", CARTS + "/" + change + "/order-change", t, body.formatted(orderId, otherId)))
        .get("cart");
    assertEquals("20.00", money(held.get("transferAmount")));
    assertEquals(otherId, held.get("transferOrderId").asLong());
    assertTrue(held.get("depositRefund").isNull(), held.toString());
    assertEquals("0.00", money(held.get("total")));
    // a cashier cancels with an approval
    assertEquals(403, pos("POST", CARTS + "/" + change + "/complete", t, "{}").statusCode());
    JsonNode done = ok(200, pos("POST", CARTS + "/" + change + "/complete", t, """
        {"approval": {"employeeNo": "%s", "pin": "%s"}}""".formatted(boss.employeeNo(), PIN))).get("cart");
    assertEquals(boss.employeeId(), done.get("changeApprovedByEmployeeId").asLong());
    assertTrue(done.get("journalEntryId").isNull(), done.toString()); // the money stays in the deposits account

    // cancelled, nothing held: posted; the second order holds the 20.00
    assertEquals(404, send("GET", PosModule.CUSTOMER_ORDERS_PATH + "/" + orderId, null, admin).statusCode());
    JsonNode posted = ok(200, send("GET", PosModule.POSTED_CUSTOMER_ORDERS_PATH + "/" + orderId, null, admin));
    assertEquals("CANCELLED", posted.get("status").asText());
    assertEquals("20.00", money(posted.get("depositRefunded")));
    assertFalse(postedLines(orderId).get(0).get("cancelledOn").isNull(), postedLines(orderId).toString());
    JsonNode other = ok(200, send("GET", PosModule.CUSTOMER_ORDERS_PATH + "/" + otherId, null, admin));
    assertEquals("20.00", money(other.get("depositTotal")));
    assertEquals(List.of("DEPOSIT:-20.00", "DEPOSIT_RETURN:20.00", "DEPOSIT:-20.00"), ledger(customer));
    String receipt = ok(200, pos("POST", CARTS + "/" + change + "/receipts", t, "{\"language\": \"en\"}"))
        .get("layout").get("plain").asText();
    for (String expected : List.of("O R D E R   C H A N G E", "Customer order " + orderNo,
        "To order " + otherNo, "20.00")) {
      assertTrue(receipt.contains(expected), expected + " in\n" + receipt);
    }
    // the order's first receipt still prints
    receipt = ok(200, pos("POST", CARTS + "/" + first + "/receipts", t, "{\"language\": \"en\"}"))
        .get("layout").get("plain").asText();
    assertTrue(receipt.contains("Customer order " + orderNo), receipt);
  }

  @Test
  void aChangeAddsLinesAndReplacesOthersAtAnotherPriceOrSource() throws Exception {
    long customer = customer("Deck builder");
    Till t = openTill(supervisor, MILL_SITE, mill, "MILL");
    // 2 planks from the yard, 10.00 down
    long id = cart(t, customer, "2");
    ok(200, pos("PATCH", CARTS + "/" + id, t, "{\"version\": %d, \"isOrder\": true}"
        .formatted(cartOf(t, id).get("version").asLong())));
    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "10.00")));
    long orderId = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart").get("customerOrderId")
        .asLong();
    String orderNo = ok(200, send("GET", PosModule.CUSTOMER_ORDERS_PATH + "/" + orderId, null, admin))
        .get("orderNo").asText();
    runJob();
    JsonNode line = orderLines(orderId).get(0);
    long oldLine = id(line);
    long yardOrder = line.get("salesOrderId").asLong();
    BigDecimal unitPrice = new BigDecimal(line.get("unitPrice").asText()).setScale(2);
    BigDecimal taken = new BigDecimal(line.get("lineAmount").asText()).add(new BigDecimal(line.get("taxAmount")
        .asText()));

    // the line replaced: held by the cart, copied into it at its price and source
    long change = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    JsonNode cart = ok(200, pos("POST", CARTS + "/" + change + "/order-change", t, """
        {"orderId": %d, "replaceLineIds": [%d]}""".formatted(orderId, oldLine))).get("cart");
    JsonNode copy = cart.get("lines").get(0);
    long copyId = id(copy);
    assertEquals(oldLine, copy.get("replacesOrderLineId").asLong(), cart.toString());
    assertEquals(unitPrice.toPlainString(), money(copy.get("unitPrice")));
    assertEquals(MILL_YARD, copy.get("locationId").asLong());
    assertEquals(taken.subtract(new BigDecimal("10.00")).setScale(2).toPlainString(), money(cart.get("total")));
    Till t2 = openTill(supervisor, MILL_SITE, mill, "MILL");
    long other = id(ok(201, pos("POST", CARTS, t2, "{}")).get("cart"));
    assertEquals(List.of("replaceLineIds[0]:LINE_IN_ANOTHER_CART"), errors(pos("POST", CARTS + "/" + other
        + "/order-change", t2, "{\"orderId\": %d, \"replaceLineIds\": [%d]}".formatted(orderId, oldLine))));
    assertEquals(List.of("replaceLineIds:NOT_APPLICABLE"), errors(pos("POST", CARTS + "/" + other
        + "/order-change", t2, """
        {"orderId": %d, "cancelOrder": true, "reasonCode": "ORD_CUSTOMER", "replaceLineIds": [%d]}"""
        .formatted(orderId, oldLine))));
    ok(200, pos("POST", CARTS + "/" + other + "/void", t2, "{\"reasonCode\": \"MISTAKE\"}"));
    cart = cartOf(t, change);
    // its product, unit and quantity are the line's
    assertEquals(List.of("lines[0].quantity:REPLACEMENT_FIXED"), errors(pos("PATCH", CARTS + "/" + change, t, """
        {"version": %d, "lines": [{"id": %d, "quantity": "3"}]}""".formatted(cart.get("version").asLong(),
        copyId))));
    // a scan adds a line of its own; the copy keeps its quantity
    ok(200, pos("POST", CARTS + "/" + change + "/scans", t, "{\"scans\": [{\"code\": \"P-1\", \"quantity\": \"1\"}]}"));
    cart = cartOf(t, change);
    assertEquals(2, cart.get("lines").size(), cart.toString());
    assertEquals("2", new BigDecimal(cart.get("lines").get(0).get("quantity").asText()).stripTrailingZeros()
        .toPlainString());
    long addedId = id(cart.get("lines").get(1));
    // the copy from the shed, for a little less
    BigDecimal lower = unitPrice.subtract(new BigDecimal("0.50"));
    cart = ok(200, pos("PATCH", CARTS + "/" + change, t, """
        {"version": %d, "lines": [{"id": %d, "locationId": %d, "unitPrice": "%s",
         "priceOverrideReasonCode": "PRICE_MATCH"}, {"id": %d}]}""".formatted(cart.get("version").asLong(), copyId,
        MILL_SHED, lower.toPlainString(), addedId))).get("cart");
    BigDecimal lines = new BigDecimal(cart.get("subtotal").asText()).add(new BigDecimal(cart.get("taxTotal")
        .asText()));
    String due = lines.subtract(new BigDecimal("10.00")).setScale(2).toPlainString();
    assertEquals(due, money(cart.get("total")));

    // the page reloaded: the cart is on the server, the order untouched
    JsonNode current = ok(200, pos("GET", CARTS + "/current", t, null)).get("cart");
    assertEquals(change, id(current));
    assertEquals(2, current.get("lines").size());
    assertEquals(1, orderLines(orderId).size());
    assertTrue(orderLines(orderId).get(0).get("cancelledOn").isNull());

    // nothing paid now: the deposit is optional (no minimum at the mill)
    JsonNode done = ok(200, pos("POST", CARTS + "/" + change + "/complete", t, "{}")).get("cart");
    assertEquals("COMPLETED", done.get("status").asText());
    assertTrue(done.get("depositAmount").isNull(), done.toString());
    assertTrue(done.get("journalEntryId").isNull(), done.toString());
    JsonNode after = orderLines(orderId);
    assertEquals(3, after.size(), after.toString());
    JsonNode replaced = after.get(0);
    assertEquals(LocalDate.now().toString(), replaced.get("cancelledOn").asText());
    assertTrue(replaced.get("cancelReasonCode").isNull(), replaced.toString());
    assertEquals(id(after.get(1)), replaced.get("replacedByLineId").asLong());
    JsonNode shedLine = after.get(1);
    assertEquals(MILL_SHED, shedLine.get("sourceLocationId").asLong());
    assertEquals(lower.toPlainString(), money(shedLine.get("unitPrice")));
    assertEquals(change, shedLine.get("addedTransactionId").asLong());
    assertNotEquals(yardOrder, shedLine.get("salesOrderId").asLong()); // a sales order of its own, at the shed
    JsonNode yardLine = after.get(2);
    assertEquals(MILL_YARD, yardLine.get("sourceLocationId").asLong());
    assertEquals(yardOrder, yardLine.get("salesOrderId").asLong()); // added to the yard's
    assertEquals(3, yardLine.get("lineNo").asLong());
    JsonNode co = ok(200, send("GET", PosModule.CUSTOMER_ORDERS_PATH + "/" + orderId, null, admin));
    assertEquals("OPEN", co.get("status").asText());
    assertEquals(taken.setScale(2).toPlainString(), money(co.get("cancelledTotal")));
    assertEquals(taken.add(lines).setScale(2).toPlainString(), money(co.get("total")));
    // the yard's sales order: its first line cancelled, the new one open
    assertEquals("OPEN", ok(200, send("GET", "/sales/orders/" + yardOrder, null, admin)).get("status").asText());
    assertEquals(0, count("SELECT COUNT(*) FROM inventory_demands WHERE demand_line_id = ?",
        line.get("salesOrderLineId").asLong()));
    assertEquals(1, count("SELECT COUNT(*) FROM inventory_demands WHERE demand_line_id = ?",
        yardLine.get("salesOrderLineId").asLong()));
    assertEquals(List.of("DEPOSIT:-10.00"), ledger(customer));

    String receipt = ok(200, pos("POST", CARTS + "/" + change + "/receipts", t, "{\"language\": \"en\"}"))
        .get("layout").get("plain").asText();
    for (String expected : List.of("O R D E R   C H A N G E", "Customer order " + orderNo, "Cancelled",
        taken.setScale(2).toPlainString(), "2x6x12")) {
      assertTrue(receipt.contains(expected), expected + " in\n" + receipt);
    }
  }

  @Test
  void aChangeRaisingTheOrderKeepsTheStoresMinimumDeposit() throws Exception {
    JsonNode store = ok(200, send("GET", PosModule.STORES_PATH + "/" + town, null, admin));
    ok(200, send("PATCH", PosModule.STORES_PATH + "/" + town, "{\"version\": %d, \"minimumDepositPercent\": \"20\"}"
        .formatted(store.get("version").asLong()), admin));
    long customer = customer("Gazebo builder");
    Till boss = openTill(supervisor, TOWN_SITE, town, "TOWN");
    Till t = openTill(cashierRole, TOWN_SITE, town, "TOWN");
    long id = cart(t, customer, "2");
    JsonNode order = ok(200, pos("PATCH", CARTS + "/" + id, t, "{\"version\": %d, \"isOrder\": true}"
        .formatted(cartOf(t, id).get("version").asLong()))).get("cart");
    BigDecimal total = new BigDecimal(order.get("total").asText());
    BigDecimal half = total.divide(new BigDecimal("2"), 2, java.math.RoundingMode.UP);
    half = half.multiply(new BigDecimal("20")).setScale(0, java.math.RoundingMode.UP)
        .divide(new BigDecimal("20"), 2, java.math.RoundingMode.UNNECESSARY);
    ok(200, pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, half.toPlainString())));
    long orderId = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart").get("customerOrderId")
        .asLong();

    // 8 planks more: the deposits, half of the order, fall below 20% of it
    long change = id(ok(201, pos("POST", CARTS, t, "{}")).get("cart"));
    ok(200, pos("POST", CARTS + "/" + change + "/order-change", t, "{\"orderId\": %d}".formatted(orderId)));
    ok(200, pos("POST", CARTS + "/" + change + "/scans", t, "{\"scans\": [{\"code\": \"P-1\", \"quantity\": \"8\"}]}"));
    JsonNode cart = cartOf(t, change);
    BigDecimal added = new BigDecimal(cart.get("subtotal").asText()).add(new BigDecimal(cart.get("taxTotal")
        .asText()));
    assertEquals(total.add(added).subtract(half).setScale(2).toPlainString(), money(cart.get("total")));
    assertEquals(List.of("tenderTypeId:NOT_ON_ACCOUNT"), errors(pos("POST", CARTS + "/" + change + "/payments", t,
        pay(onAccount, "5.00"))));
    ok(200, pos("POST", CARTS + "/" + change + "/payments", t, pay(cash, "5.00")));
    HttpResponse<String> below = pos("POST", CARTS + "/" + change + "/complete", t, "{}");
    assertCode(409, "DEPOSIT_BELOW_MINIMUM", below);
    JsonNode done = ok(200, pos("POST", CARTS + "/" + change + "/complete", t, """
        {"approval": {"employeeNo": "%s", "pin": "%s"}}""".formatted(boss.employeeNo(), PIN))).get("cart");
    assertEquals("5.00", money(done.get("depositAmount")));
    assertEquals(boss.employeeId(), done.get("depositApprovedByEmployeeId").asLong());
    assertTrue(done.get("changeApprovedByEmployeeId").isNull(), done.toString()); // nothing cancelled
    assertEntry(done.get("journalEntryId").asLong(), Map.of(till, "5.00"), Map.of(deposits, "5.00"));
    JsonNode co = ok(200, send("GET", PosModule.CUSTOMER_ORDERS_PATH + "/" + orderId, null, admin));
    assertEquals(half.add(new BigDecimal("5.00")).toPlainString(), money(co.get("depositTotal")));
    assertEquals(total.add(added).setScale(2).toPlainString(), money(co.get("total")));
    assertEquals(2, orderLines(orderId).size());
    assertEquals(List.of("DEPOSIT:-" + half.toPlainString(), "DEPOSIT:-5.00"), ledger(customer));
    String receipt = ok(200, pos("POST", CARTS + "/" + change + "/receipts", t, "{\"language\": \"en\"}"))
        .get("layout").get("plain").asText();
    for (String expected : List.of("O R D E R   C H A N G E", "Deposits to date")) {
      assertTrue(receipt.contains(expected), expected + " in\n" + receipt);
    }
  }

  // ---- helpers ----

  /** The reservations job, run once now. */
  private static void runJob() throws Exception {
    stack.services().get(Scheduler.class).jobType(ReservationService.ALLOCATE_JOB).orElseThrow().job()
        .execute(new JobContext() {
          @Override
          public long runId() {
            return 0;
          }

          @Override
          public long scheduleId() {
            return 0;
          }

          @Override
          public String scheduleName() {
            return "test";
          }

          @Override
          public String jobKey() {
            return ReservationService.ALLOCATE_JOB;
          }

          @Override
          public TriggerType trigger() {
            return TriggerType.MANUAL;
          }

          @Override
          public int attempt() {
            return 1;
          }

          @Override
          public Instant scheduledFor() {
            return Instant.now();
          }

          @Override
          public OptionalLong companyId() {
            return OptionalLong.empty();
          }

          @Override
          public OptionalLong requestedBy() {
            return OptionalLong.empty();
          }

          @Override
          public RequestContext requestContext() {
            return new RequestContext("job-test", 1, 0, Set.of());
          }

          @Override
          public JsonNode parameters() {
            return JsonNodeFactory.instance.objectNode();
          }

          @Override
          public boolean isCancelled() {
            return false;
          }

          @Override
          public void throwIfCancelled() {
          }

          @Override
          public void setResultSummary(String summary) {
          }
        });
  }

  /** A customer's ledger entries in order. */
  private static List<JsonNode> ledgerRows(long customerId) throws Exception {
    List<JsonNode> out = new ArrayList<>();
    ok(200, send("QUERY", com.lesconstructionssapete.stempyerpserver.modules.sales.SalesModule.LEDGER_PATH, """
        {"where": {"field": "customerId", "op": "equals", "value": %d}, "sort": [{"field": "id"}]}"""
        .formatted(customerId), admin)).get("data").forEach(out::add);
    return out;
  }

  /** A customer's ledger entries in order: type and amount. */
  private static List<String> ledger(long customerId) throws Exception {
    List<String> out = new ArrayList<>();
    ok(200, send("QUERY", com.lesconstructionssapete.stempyerpserver.modules.sales.SalesModule.LEDGER_PATH, """
        {"where": {"field": "customerId", "op": "equals", "value": %d}, "sort": [{"field": "id"}]}"""
        .formatted(customerId), admin)).get("data").forEach(e -> out.add(e.get("entryType").asText() + ":"
            + money(e.get("amount"))));
    return out;
  }

  /** The entry's debits and credits by account. */
  private static void assertEntry(long entryId, Map<Long, String> debits, Map<Long, String> credits)
      throws Exception {
    JsonNode entry = ok(200, send("GET", "/gl/journal-entries/" + entryId, null, admin));
    Map<Long, String> d = new java.util.HashMap<>(), c = new java.util.HashMap<>();
    entry.get("lines").forEach(l -> {
      BigDecimal debit = new BigDecimal(l.get("debit").asText());
      BigDecimal credit = new BigDecimal(l.get("credit").asText());
      if (debit.signum() != 0) {
        d.merge(l.get("accountId").asLong(), debit.setScale(2).toPlainString(), (a, b) -> new BigDecimal(a)
            .add(new BigDecimal(b)).toPlainString());
      }
      if (credit.signum() != 0) {
        c.merge(l.get("accountId").asLong(), credit.setScale(2).toPlainString(), (a, b) -> new BigDecimal(a)
            .add(new BigDecimal(b)).toPlainString());
      }
    });
    assertEquals(debits, d, entry.toString());
    if (credits != null) {
      assertEquals(credits, c, entry.toString());
    }
  }

  private record Till(long workstationId, String key, long registerId, String token, long employeeId,
      String employeeNo, long site, String storeUser) {
  }

  /** A customer order's lines, in order. */
  private static JsonNode orderLines(long orderId) throws Exception {
    return ok(200, send("QUERY", PosModule.CUSTOMER_ORDER_LINES_PATH, """
        {"where": {"field": "orderId", "op": "equals", "value": %d}, "sort": [{"field": "lineNo"}]}"""
        .formatted(orderId), admin)).get("data");
  }

  /** A posted customer order's lines, in order. */
  private static JsonNode postedLines(long orderId) throws Exception {
    return ok(200, send("QUERY", PosModule.POSTED_CUSTOMER_ORDER_LINES_PATH, """
        {"where": {"field": "orderId", "op": "equals", "value": %d}, "sort": [{"field": "lineNo"}]}"""
        .formatted(orderId), admin)).get("data");
  }

  private static JsonNode cartOf(Till t, long id) throws Exception {
    return ok(200, pos("GET", CARTS + "/" + id, t, null)).get("cart");
  }

  private static long customer(String name) throws Exception {
    return customer(name, "");
  }

  /** A customer, with more fields (", \"creditLimit\": ..."). */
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

  /** The plank's regular price from now on. */
  private static void price(String unitPrice) throws SQLException {
    sql("UPDATE product_prices SET unit_price = ? WHERE product_id = ?", new BigDecimal(unitPrice), plank);
  }

  private static String pay(long tender, String amount) {
    return "{\"tenderTypeId\": %d, \"amount\": \"%s\"}".formatted(tender, amount);
  }

  /** A paired workstation of the store with a register, its drawer opened by an employee of this POS role. */
  private static Till openTill(long posRole, long site, long storeId, String storeUser) throws Exception {
    String code = "C" + (++codes);
    JsonNode w = ok(201, send("POST", WorkstationController.PATH, "{\"code\": \"%s\", \"siteId\": %d}"
        .formatted(code, site), admin));
    long workstation = id(w);
    String key = ok(200, send("POST", WorkstationController.PATH + "/" + workstation + "/pair", """
        {"version": %d, "installId": "%s", "host": "%s", "platform": "mac", "clientVersion": "1.0"}"""
        .formatted(w.get("version").asLong(), UUID.randomUUID(), code), admin)).get("deviceKey").asText();
    long register = id(ok(201, send("POST", PosModule.REGISTERS_PATH, """
        {"code": "%s", "name": "Till", "storeId": %d, "workstationId": %d, "cashAccountId": %d}"""
        .formatted(code, storeId, workstation, till), admin)));
    Till t = signIn(new Till(workstation, key, register, null, 0, null, site, storeUser), supervisor);
    ok(200, pos("POST", DRAWER + "/open", t, null));
    return posRole == supervisor ? t : signIn(t, posRole);
  }

  /** Another employee of this POS role signed in on the same workstation. */
  private static Till signIn(Till t, long posRole) throws Exception {
    String employeeNo = "E" + (++codes);
    long employee = id(ok(201, send("POST", StaffModule.EMPLOYEES_PATH, """
        {"employeeNo": "%s", "name": "%s", "homeSiteId": %d, "posRoleId": %d}"""
        .formatted(employeeNo, employeeNo, t.site(), posRole), admin)));
    ok(200, send("POST", StaffModule.EMPLOYEES_PATH + "/" + employee + "/pin", "{\"pin\": \"" + PIN + "\"}", admin));
    String storeAccount = stack.login(t.storeUser(), PASSWORD);
    String token = ok(200, stack.send("POST", "/pos/sign-in", """
        {"employeeNo": "%s", "pin": "%s"}""".formatted(employeeNo, PIN), storeAccount, ACME,
        Map.of(DeviceKeys.HEADER, t.key()))).get("token").asText();
    return new Till(t.workstationId(), t.key(), t.registerId(), token, employee, employeeNo, t.site(),
        t.storeUser());
  }

  private static String money(JsonNode n) {
    return new BigDecimal(n.asText()).setScale(2).toPlainString();
  }

  private static HttpResponse<String> pos(String method, String path, Till t, String body) throws Exception {
    return stack.send(method, path, body, t.token(), ACME, Map.of(DeviceKeys.HEADER, t.key()));
  }

  private static long count(String sql, Object... params) throws SQLException {
    try (var c = stack.dataSource().getConnection(); var ps = c.prepareStatement(sql)) {
      for (int i = 0; i < params.length; i++) {
        ps.setObject(i + 1, params[i]);
      }
      try (var rs = ps.executeQuery()) {
        rs.next();
        return rs.getLong(1);
      }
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
