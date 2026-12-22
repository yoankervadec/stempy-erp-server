package com.lesconstructionssapete.stempyerpserver.modules.devices;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.security.AuthFilter;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionTokens;

/**
 * Workstations (docs/ARCHITECTURE.md §36) against MySQL: the generic routes
 * with their defaults and rules, pairing and its key, GET current, unpairing,
 * one row per install, and DevicesApi. Each test works on rows it creates.
 */
class WorkstationsMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final long ACME = 2, OTHER = 3;
  private static final long U1 = 2, U2 = 3, U3 = 4;
  private static final String PATH = "/devices/workstations";
  private static final HttpClient HTTP = HttpClient.newHttpClient();

  private static MySqlTestStack stack;
  private static String admin; // U1: ADMINISTRATOR in ACME and OTHER
  private static String reader; // U2: devices.workstation.read only
  private static String clerk; // U3: no devices permission
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(WorkstationsMySqlTest.class, AuthSettings.defaults(), WorkstationsMySqlTest::seed);
    for (String u : List.of("U1", "U2", "U3")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    reader = stack.login("U2", PASSWORD);
    clerk = stack.login("U3", PASSWORD);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME").company(OTHER, "OTHER");
    seed.user(U1, "U1", "Admin", ACME).user(U2, "U2", "Reader", ACME).user(U3, "U3", "Clerk", ACME);
    seed.member(U1, ACME).member(U1, OTHER).member(U2, ACME).member(U3, ACME);
    seed.role(ACME, 11, "DEVICE_READER", List.of("devices.workstation.read"));
    seed.role(ACME, 12, "CLERK", List.of("masterdata.product.read"));
    seed.administrator(U1, ACME).administrator(U1, OTHER).assign(U2, ACME, 11).assign(U3, ACME, 12);
  }

  // ---- the generic routes ----

  @Test
  void aNewWorkstationStartsUnpairedWithNoPeripherals() throws Exception {
    JsonNode w = ok(201, send("POST", PATH, "{\"code\": \"" + code() + "\"}", admin));
    assertEquals("NONE", w.get("cashDrawer").asText());
    assertFalse(w.get("customerDisplay").asBoolean());
    assertFalse(w.get("paired").asBoolean());
    assertTrue(w.get("isEnabled").asBoolean());
    assertTrue(w.get("pairedHost").isNull());

    assertEquals(List.of("paired:READ_ONLY"),
        errors(send("POST", PATH, "{\"code\": \"" + code() + "\", \"paired\": true}", admin)));
    assertEquals(List.of("pairedHost:READ_ONLY"), errors(send("PATCH", PATH + "/" + id(w),
        "{\"version\": 0, \"pairedHost\": \"x\"}", admin)));
  }

  @Test
  void peripheralsAreChecked() throws Exception {
    assertEquals(List.of("receiptPrinterAddress:REQUIRED"), errors(send("POST", PATH,
        "{\"code\": \"" + code() + "\", \"cashDrawer\": \"RECEIPT_PRINTER\"}", admin)));
    assertEquals(List.of("receiptPrinterAddress:INVALID_PORT"), errors(send("POST", PATH,
        "{\"code\": \"" + code() + "\", \"receiptPrinterAddress\": \"10.0.0.5:70000\"}", admin)));
    assertEquals(List.of("labelPrinterAddress:INVALID_FORMAT"), errors(send("POST", PATH,
        "{\"code\": \"" + code() + "\", \"labelPrinterAddress\": \"http://printer\"}", admin)));
    JsonNode w = ok(201, send("POST", PATH, "{\"code\": \"" + code() + "\", \"cashDrawer\": \"RECEIPT_PRINTER\","
        + " \"receiptPrinterAddress\": \"printer-1.local:9100\", \"receiptPrinterWidth\": \"MM_80\","
        + " \"customerDisplay\": true}", admin));
    assertEquals("MM_80", w.get("receiptPrinterWidth").asText());

    // a printer on the computer itself: its queue there, never with an address
    assertEquals(List.of("receiptPrinterQueue:NOT_APPLICABLE"), errors(send("POST", PATH, "{\"code\": \"" + code()
        + "\", \"receiptPrinterQueue\": \"EPSON_TM_T88V\", \"receiptPrinterAddress\": \"printer-1.local\"}",
        admin)));
    assertEquals(List.of("receiptPrinterQueue:INVALID_FORMAT"), errors(send("POST", PATH, "{\"code\": \"" + code()
        + "\", \"receiptPrinterQueue\": \"EPSON TM-T88V; rm -rf\"}", admin)));
    JsonNode usb = ok(201, send("POST", PATH, "{\"code\": \"" + code() + "\", \"cashDrawer\": \"RECEIPT_PRINTER\","
        + " \"receiptPrinterQueue\": \"EPSON_TM_T88V\", \"receiptPrinterWidth\": \"MM_80_512\"}", admin));
    assertEquals("EPSON_TM_T88V", usb.get("receiptPrinterQueue").asText());
    assertEquals("MM_80_512", usb.get("receiptPrinterWidth").asText());
  }

  @Test
  void theTestPageGoesToThisComputersPrinter() throws Exception {
    JsonNode w = create();
    String key = ok(200, pair(w, UUID.randomUUID().toString(), admin)).get("deviceKey").asText();
    refused(404, "DEVICE_NOT_PAIRED", testPrint(null, clerk));

    // nothing set: a preview in 48 columns, nowhere to send it
    JsonNode page = ok(200, testPrint(key, clerk)); // no devices permission needed: its own computer
    assertTrue(page.get("printer").isNull());
    assertEquals(48, page.get("columns").asInt());
    assertTrue(page.get("plain").asText().contains("\n" + "1234567890".repeat(4) + "12345678\n"));

    ok(200, send("PATCH", PATH + "/" + id(w), """
        {"version": 1, "receiptPrinterQueue": "EPSON_TM_T88V", "receiptPrinterWidth": "MM_80_512"}""", admin));
    page = ok(200, testPrint(key, clerk));
    assertEquals("EPSON_TM_T88V", page.get("printer").get("queue").asText());
    assertTrue(page.get("printer").get("address").isNull());
    assertEquals(42, page.get("columns").asInt());
    String plain = page.get("plain").asText();
    assertTrue(plain.contains("\nPoste : " + w.get("code").asText() + "\n"), plain); // the company's language
    assertTrue(plain.contains("\nImprimante : file EPSON_TM_T88V\n"), plain);
    assertTrue(plain.contains("\n" + "1234567890".repeat(4) + "12\n"), plain);
    byte[] job = java.util.Base64.getDecoder().decode(page.get("escpos").asText());
    assertEquals(0x1B, job[0]);
    assertEquals('@', job[1]);
  }

  // ---- pairing ----

  @Test
  void pairingGivesAKeyOnceAndCurrentFindsTheRow() throws Exception {
    JsonNode w = create();
    HttpResponse<String> r = pair(w, UUID.randomUUID().toString(), admin);
    JsonNode answer = ok(200, r);
    assertEquals("no-store", r.headers().firstValue("Cache-Control").orElseThrow());
    String key = answer.get("deviceKey").asText();
    assertEquals(43, key.length());
    JsonNode paired = answer.get("workstation");
    assertTrue(paired.get("paired").asBoolean());
    assertEquals("FRONT-PC", paired.get("pairedHost").asText());
    assertEquals("win", paired.get("pairedPlatform").asText());
    assertEquals("1.2.3", paired.get("clientVersion").asText());
    assertFalse(paired.get("pairedAt").isNull());
    assertEquals(1, paired.get("version").asLong());
    // only the hash is stored
    assertArrayEquals(SessionTokens.hash(key), keyHash(id(w)));

    JsonNode current = ok(200, current(key, clerk, ACME)); // no devices permission needed: its own computer
    assertEquals(id(w), id(current));
    assertTrue(current.has("_meta"));
    assertFalse(current.get("lastSeenAt").isNull());

    refused(404, "DEVICE_NOT_PAIRED", current(null, clerk, ACME));
    refused(404, "DEVICE_NOT_PAIRED", current(SessionTokens.newToken(), clerk, ACME));
    refused(404, "DEVICE_NOT_PAIRED", current(key, admin, OTHER)); // another company's key
  }

  @Test
  void pairingAgainReplacesTheKey() throws Exception {
    JsonNode w = create();
    String first = ok(200, pair(w, UUID.randomUUID().toString(), admin)).get("deviceKey").asText();
    JsonNode again = ok(200, pair(1, id(w), UUID.randomUUID().toString(), admin));
    String second = again.get("deviceKey").asText();

    refused(404, "DEVICE_NOT_PAIRED", current(first, admin, ACME));
    assertEquals(id(w), id(ok(200, current(second, admin, ACME))));
  }

  @Test
  void oneRowPerInstallAndCompany() throws Exception {
    String install = UUID.randomUUID().toString();
    JsonNode a = create();
    JsonNode b = create();
    String keyA = ok(200, pair(a, install, admin)).get("deviceKey").asText();
    String keyB = ok(200, pair(b, install, admin)).get("deviceKey").asText();

    JsonNode aNow = ok(200, send("GET", PATH + "/" + id(a), null, admin));
    assertFalse(aNow.get("paired").asBoolean());
    assertTrue(aNow.get("pairedHost").isNull());
    refused(404, "DEVICE_NOT_PAIRED", current(keyA, admin, ACME));
    assertEquals(id(b), id(ok(200, current(keyB, admin, ACME))));
    assertEquals(List.of("CREATED", "PAIRED", "UNPAIRED"), history(id(a)));
  }

  @Test
  void unpairingDropsTheKey() throws Exception {
    JsonNode w = create();
    assertFalse(actions(ok(200, send("GET", PATH + "/" + id(w), null, admin))).contains("unpair"));
    String key = ok(200, pair(w, UUID.randomUUID().toString(), admin)).get("deviceKey").asText();
    JsonNode paired = ok(200, send("GET", PATH + "/" + id(w), null, admin));
    assertEquals(List.of("pair", "unpair"), actions(paired));

    JsonNode after = ok(200, send("POST", PATH + "/" + id(w) + "/unpair", null, admin));
    assertFalse(after.get("paired").asBoolean());
    refused(404, "DEVICE_NOT_PAIRED", current(key, admin, ACME));
    refused(409, "NOT_PAIRED", send("POST", PATH + "/" + id(w) + "/unpair", null, admin));
    assertEquals(List.of("CREATED", "PAIRED", "UNPAIRED"), history(id(w)));
  }

  @Test
  void aDeletedWorkstationsKeyFindsNothing() throws Exception {
    JsonNode w = create();
    String key = ok(200, pair(w, UUID.randomUUID().toString(), admin)).get("deviceKey").asText();
    assertEquals(204, send("DELETE", PATH + "/" + id(w) + "?version=1", null, admin).statusCode());
    refused(404, "DEVICE_NOT_PAIRED", current(key, admin, ACME));
  }

  @Test
  void aDisabledWorkstationIsStillFoundButSaysSo() throws Exception {
    JsonNode w = create();
    String key = ok(200, pair(w, UUID.randomUUID().toString(), admin)).get("deviceKey").asText();
    ok(200, send("PATCH", PATH + "/" + id(w), "{\"version\": 1, \"isEnabled\": false}", admin));

    assertFalse(ok(200, current(key, admin, ACME)).get("isEnabled").asBoolean());
    DevicesApi devices = stack.services().get(DevicesApi.class);
    var found = stack.uowFactory().execute(uow -> devices.workstation(uow, ACME, key)).orElseThrow();
    assertEquals(id(w), found.id());
    assertFalse(found.isEnabled());
    assertTrue(stack.uowFactory().execute(uow -> devices.workstation(uow, OTHER, key)).isEmpty());
    assertTrue(stack.uowFactory().execute(uow -> devices.workstation(uow, ACME, null)).isEmpty());
  }

  @Test
  void pairingChecksItsBodyVersionAndPermission() throws Exception {
    JsonNode w = create();
    refused(409, "VERSION_CONFLICT", pair(5, id(w), UUID.randomUUID().toString(), admin));
    refused(403, "PERMISSION_DENIED", pair(w, UUID.randomUUID().toString(), reader));
    refused(404, "NOT_FOUND", pair(0, 999_999, UUID.randomUUID().toString(), admin));

    assertEquals(List.of("installId:REQUIRED", "host:REQUIRED", "platform:REQUIRED", "clientVersion:REQUIRED"),
        errors(send("POST", PATH + "/" + id(w) + "/pair", "{\"version\": 0}", admin)));
    assertEquals(List.of("extra:UNKNOWN_FIELD", "installId:INVALID_FORMAT", "platform:INVALID_VALUE"),
        errors(send("POST", PATH + "/" + id(w) + "/pair", "{\"version\": 0, \"installId\": \"a b\","
            + " \"host\": \"PC\", \"platform\": \"linux\", \"clientVersion\": \"1\", \"extra\": 1}", admin)));
    assertFalse(ok(200, send("GET", PATH + "/" + id(w), null, admin)).get("paired").asBoolean());
  }

  // ---- helpers ----

  private static String code() {
    return "WS-" + (++codes);
  }

  private static JsonNode create() throws Exception {
    return ok(201, send("POST", PATH, "{\"code\": \"" + code() + "\"}", admin));
  }

  private static HttpResponse<String> pair(JsonNode w, String installId, String token) throws Exception {
    return pair(w.get("version").asLong(), id(w), installId, token);
  }

  private static HttpResponse<String> pair(long version, long id, String installId, String token)
      throws Exception {
    return send("POST", PATH + "/" + id + "/pair", "{\"version\": " + version + ", \"installId\": \"" + installId
        + "\", \"host\": \"FRONT-PC\", \"platform\": \"win\", \"clientVersion\": \"1.2.3\"}", token);
  }

  private static HttpResponse<String> current(String key, String token, long companyId) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(stack.uri(PATH + "/current")).GET()
        .header(AuthFilter.HEADER, "Bearer " + token)
        .header(AuthFilter.COMPANY_HEADER, Long.toString(companyId));
    if (key != null) {
      b.header(DeviceKeys.HEADER, key);
    }
    return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  private static HttpResponse<String> testPrint(String key, String token) throws Exception {
    return stack.send("POST", PATH + "/current/test-print", null, token, ACME,
        key == null ? java.util.Map.of() : java.util.Map.of(DeviceKeys.HEADER, key));
  }

  private static HttpResponse<String> send(String method, String path, String body, String token)
      throws Exception {
    return stack.send(method, path, body, token, ACME);
  }

  private static List<String> history(long id) throws Exception {
    List<String> out = new ArrayList<>();
    ok(200, send("GET", PATH + "/" + id + "/history", null, admin)).get("data")
        .forEach(e -> out.add(0, e.get("action").asText()));
    return out;
  }

  private static List<String> actions(JsonNode row) {
    List<String> out = new ArrayList<>();
    row.get("_meta").get("actions").forEach(a -> out.add(a.get("name").asText()));
    return out;
  }

  private static byte[] keyHash(long id) throws SQLException {
    try (Connection c = stack.dataSource().getConnection();
        PreparedStatement ps = c.prepareStatement("SELECT device_key_hash FROM workstations WHERE id = ?")) {
      ps.setLong(1, id);
      try (ResultSet rs = ps.executeQuery()) {
        assertTrue(rs.next());
        return rs.getBytes(1);
      }
    }
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  private static void refused(int status, String code, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    assertEquals(code, MySqlTestStack.json(r).get("code").asText(), r.body());
  }

  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out;
  }

  private static long id(JsonNode row) {
    return row.get("id").asLong();
  }
}
