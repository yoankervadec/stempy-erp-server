package com.lesconstructionssapete.stempyerpserver.modules.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * Customer orders taken at the till (docs/ARCHITECTURE.md §33.8, §33.15 step
 * 9d1) against MySQL: a cart switched to an order, a line taken from another
 * sellable location of the store's site, completed without payment into a
 * customer order and one reserved sales order per source location, its
 * receipt, the drawer's sales without it, the sales orders closed only with
 * it; a delivery taxed where it goes; the refusals (no customer, a quote too,
 * a return, a location not sellable or of another site, a delivery without
 * its address, order fields on a sale). Planks at 10.00, taxed in Quebec.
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
  private static long till;
  private static long cash;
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
    assertCode(409, "CART_IS_ORDER", pos("POST", CARTS + "/" + id + "/payments", t, pay(cash, "80.48")));

    // completed, nothing paid: the customer order and a sales order per source
    JsonNode done = ok(200, pos("POST", CARTS + "/" + id + "/complete", t, "{}")).get("cart");
    assertEquals("COMPLETED", done.get("status").asText());
    assertTrue(done.get("invoiceId").isNull() && done.get("registerEntryId").isNull(), done.toString());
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

  // ---- helpers ----

  private record Till(long workstationId, String key, long registerId, String token, long employeeId,
      String employeeNo, long site, String storeUser) {
  }

  /** A customer order's lines, in order. */
  private static JsonNode orderLines(long orderId) throws Exception {
    return ok(200, send("QUERY", PosModule.CUSTOMER_ORDER_LINES_PATH, """
        {"where": {"field": "orderId", "op": "equals", "value": %d}, "sort": [{"field": "lineNo"}]}"""
        .formatted(orderId), admin)).get("data");
  }

  private static JsonNode cartOf(Till t, long id) throws Exception {
    return ok(200, pos("GET", CARTS + "/" + id, t, null)).get("cart");
  }

  private static long customer(String name) throws Exception {
    return id(ok(201, send("POST", "/masterdata/customers", """
        {"name": "%s", "currencyId": %d, "countryCode": "CA", "provinceCode": "QC", "postalCode": "H2X 1Y4"}"""
        .formatted(name, cad), admin)));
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
