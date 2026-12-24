package com.lesconstructionssapete.stempyerpserver.modules.devices;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesApi.PairedWorkstation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesApi.StoreAccountInfo;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.security.WorkstationKeys;

/**
 * A workstation's store and store accounts (docs/ARCHITECTURE.md §36.6)
 * against MySQL: a store is a STORE site of the company, a store account's
 * user may work in the company and has one store account there, and the
 * lookups the POS sign-in uses (DevicesApi, WorkstationKeys).
 */
class StoreAccountsMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final long ACME = 2, OTHER = 3;
  /** U1 admin; U2 reader; U3..U5 store accounts to be; U6 no member of ACME; U7 disabled membership; U8 disabled user. */
  private static final long U1 = 2, U2 = 3, U3 = 4, U4 = 5, U5 = 6, U6 = 7, U7 = 8, U8 = 9;
  /** Works in ACME and OTHER; a store account only while its own test makes it one. */
  private static final long U9 = 10;
  private static final String ACCOUNTS = DevicesModule.STORE_ACCOUNTS_PATH;
  private static final String WORKSTATIONS = WorkstationController.PATH;

  private static MySqlTestStack stack;
  private static String admin; // U1: ADMINISTRATOR in ACME and OTHER
  private static String reader; // U2: devices.storeAccount.read only
  private static long store, store2, warehouse, otherStore;
  private static int codes;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(StoreAccountsMySqlTest.class, AuthSettings.defaults(), StoreAccountsMySqlTest::seed);
    for (String u : List.of("U1", "U2")) {
      stack.users().setPassword(u, PASSWORD.toCharArray());
    }
    admin = stack.login("U1", PASSWORD);
    reader = stack.login("U2", PASSWORD);
    store = stack.idOf("sites", ACME, "STORE");
    store2 = stack.idOf("sites", ACME, "STORE2");
    warehouse = stack.idOf("sites", ACME, "WH");
    otherStore = stack.idOf("sites", OTHER, "STORE");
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
    seed.user(U1, "U1", "Admin", ACME).user(U2, "U2", "Reader", ACME);
    for (long u : List.of(U3, U4, U5, U6, U7)) {
      seed.user(u, "S" + u, "Store " + u, ACME);
    }
    seed.user(U9, "S10", "Store 10", ACME);
    seed.user(U8, "S9", "Disabled", ACME, "is_enabled", false);
    seed.member(U1, ACME).member(U1, OTHER).member(U2, ACME).member(U3, ACME).member(U4, ACME).member(U5, ACME)
        .member(U5, OTHER).member(U7, ACME, false).member(U8, ACME).member(U6, OTHER)
        .member(U9, ACME).member(U9, OTHER);
    seed.role(ACME, 11, "DEVICE_READER", List.of("devices.storeAccount.read"));
    seed.administrator(U1, ACME).administrator(U1, OTHER).assign(U2, ACME, 11);
    seed.store(ACME);
    seed.store(OTHER);
    seed.insert("sites", "company_id", ACME, "code", "STORE2", "name", "Second store", "kind", "STORE",
        "country_code", "CA");
    seed.insert("sites", "company_id", ACME, "code", "WH", "name", "Warehouse", "kind", "WAREHOUSE",
        "country_code", "CA");
  }

  // ---- a workstation's store ----

  @Test
  void aWorkstationStandsInAStoreOfItsCompany() throws Exception {
    JsonNode w = ok(201, send("POST", WORKSTATIONS, """
        {"code": "%s", "siteId": %d}""".formatted(code(), store), admin));
    assertEquals(store, w.get("siteId").asLong());
    assertEquals(List.of("siteId:NOT_A_STORE"), errors(send("PATCH", WORKSTATIONS + "/" + w.get("id").asLong(), """
        {"version": %d, "siteId": %d}""".formatted(w.get("version").asLong(), warehouse), admin)));
    assertEquals(List.of("siteId:INVALID_REFERENCE"), errors(send("POST", WORKSTATIONS, """
        {"code": "%s", "siteId": %d}""".formatted(code(), otherStore), admin)));
    // optional: a workstation of the head office has none
    assertTrue(ok(201, send("POST", WORKSTATIONS, "{\"code\": \"" + code() + "\"}", admin)).get("siteId").isNull());
  }

  @Test
  void aPairedWorkstationIsFoundByItsKeyWithItsStore() throws Exception {
    JsonNode w = ok(201, send("POST", WORKSTATIONS, """
        {"code": "%s", "siteId": %d}""".formatted(code(), store2), admin));
    long id = w.get("id").asLong();
    String key = ok(200, send("POST", WORKSTATIONS + "/" + id + "/pair", """
        {"version": %d, "installId": "%s", "host": "TILL-1", "platform": "win", "clientVersion": "1.0"}"""
        .formatted(w.get("version").asLong(), UUID.randomUUID()), admin)).get("deviceKey").asText();

    DevicesApi devices = stack.services().get(DevicesApi.class);
    PairedWorkstation found = stack.uowFactory().execute(uow -> devices.workstation(uow, ACME, key)).orElseThrow();
    assertEquals(store2, found.siteId());

    WorkstationKeys keys = stack.services().get(WorkstationKeys.class);
    assertEquals(Optional.of(id), keys.workstationId(ACME, key));
    assertEquals(Optional.empty(), keys.workstationId(OTHER, key), "another company's key finds nothing");
    assertEquals(Optional.empty(), keys.workstationId(ACME, "not-a-key"));
    assertEquals(Optional.empty(), keys.workstationId(ACME, null));
    JsonNode paired = ok(200, send("GET", WORKSTATIONS + "/" + id, null, admin));
    ok(200, send("PATCH", WORKSTATIONS + "/" + id, """
        {"version": %d, "isEnabled": false}""".formatted(paired.get("version").asLong()), admin));
    assertEquals(Optional.empty(), keys.workstationId(ACME, key), "a disabled workstation");
  }

  // ---- store accounts ----

  @Test
  void aStoreAccountIsAMembersAccountAtOneStore() throws Exception {
    JsonNode created = ok(201, send("POST", ACCOUNTS, """
        {"userId": %d, "siteId": %d}""".formatted(U3, store), admin));
    assertTrue(created.get("isEnabled").asBoolean());
    long id = created.get("id").asLong();

    DevicesApi devices = stack.services().get(DevicesApi.class);
    StoreAccountInfo info = stack.uowFactory().execute(uow -> devices.storeAccount(uow, ACME, U3)).orElseThrow();
    assertEquals(id, info.id());
    assertEquals(store, info.siteId());
    assertTrue(info.isEnabled());
    assertFalse(stack.uowFactory().execute(uow -> devices.storeAccount(uow, ACME, U1)).isPresent(),
        "a head office account is no store's");

    assertEquals(List.of("userId:ALREADY_EXISTS"), errors(send("POST", ACCOUNTS, """
        {"userId": %d, "siteId": %d}""".formatted(U3, store2), admin)));
    assertEquals(List.of("siteId:NOT_A_STORE"), errors(send("POST", ACCOUNTS, """
        {"userId": %d, "siteId": %d}""".formatted(U4, warehouse), admin)));
    assertEquals(List.of("siteId:REQUIRED"), errors(send("POST", ACCOUNTS, """
        {"userId": %d}""".formatted(U4), admin)));
    for (long notActive : List.of(U6, U7, U8)) {
      assertEquals(List.of("userId:NOT_AN_ACTIVE_MEMBER"), errors(send("POST", ACCOUNTS, """
          {"userId": %d, "siteId": %d}""".formatted(notActive, store), admin)), "U" + notActive);
    }
    // a disabled one isn't checked: it opens nothing
    ok(201, send("POST", ACCOUNTS, """
        {"userId": %d, "siteId": %d, "isEnabled": false}""".formatted(U7, store), admin));

    // moved to another store
    JsonNode moved = ok(200, send("PATCH", ACCOUNTS + "/" + id, """
        {"version": %d, "siteId": %d}""".formatted(created.get("version").asLong(), store2), admin));
    assertEquals(store2, moved.get("siteId").asLong());
  }

  @Test
  void oneStoreAccountPerUserInEachCompany() throws Exception {
    ok(201, send("POST", ACCOUNTS, """
        {"userId": %d, "siteId": %d}""".formatted(U5, store), admin));
    ok(201, stack.send("POST", ACCOUNTS, """
        {"userId": %d, "siteId": %d}""".formatted(U5, otherStore), admin, OTHER));
    // a deleted one frees the user
    long u4 = ok(201, send("POST", ACCOUNTS, """
        {"userId": %d, "siteId": %d}""".formatted(U4, store), admin)).get("id").asLong();
    HttpResponse<String> deleted = send("DELETE", ACCOUNTS + "/" + u4 + "?version=0", null, admin);
    assertEquals(204, deleted.statusCode(), deleted.body());
    ok(201, send("POST", ACCOUNTS, """
        {"userId": %d, "siteId": %d}""".formatted(U4, store2), admin));
  }

  @Test
  void theSignInSaysWhereTheUserIsAStoreAccount() throws Exception {
    stack.users().setPassword("S10", PASSWORD.toCharArray());
    String user = "{\"userNo\": \"S10\", \"password\": \"%s\"}".formatted(PASSWORD);
    JsonNode login = MySqlTestStack.json(stack.send("POST", "/auth/login", user, null, null));
    String token = login.get("token").asText();
    login.get("companies").forEach(c -> assertFalse(c.has("storeAccount"), "no store account yet: " + c));

    JsonNode account = ok(201, send("POST", ACCOUNTS, "{\"userId\": %d, \"siteId\": %d}".formatted(U9, store2),
        admin));
    for (JsonNode answer : List.of(MySqlTestStack.json(stack.send("POST", "/auth/login", user, null, null)),
        ok(200, send("GET", "/auth/session", null, token)))) {
      for (JsonNode c : answer.get("companies")) {
        if (c.get("id").asLong() == ACME) {
          assertEquals(store2, c.at("/storeAccount/siteId").asLong(), c.toString());
        } else {
          assertFalse(c.has("storeAccount"), "in ACME only: " + c);
        }
      }
    }
    assertEquals(store2, ok(200, send("GET", "/auth/me", null, token)).at("/company/storeAccount/siteId").asLong());
    // titled by its user and store
    JsonNode meta = ok(200, send("GET", "/meta", null, admin));
    List<String> titles = new ArrayList<>();
    for (JsonNode r : meta.get("resources")) {
      if (ACCOUNTS.equals(r.path("path").asText())) {
        titles.add(r.path("title").asText() + "/" + r.path("subtitle").asText());
      }
    }
    assertEquals(List.of("userId/siteId"), titles);
    // a disabled one is no store account
    ok(200, send("PATCH", ACCOUNTS + "/" + account.get("id").asLong(), "{\"version\": %d, \"isEnabled\": false}"
        .formatted(account.get("version").asLong()), admin));
    ok(200, send("GET", "/auth/session", null, token)).get("companies")
        .forEach(c -> assertFalse(c.has("storeAccount"), c.toString()));
    assertEquals(204, send("DELETE", ACCOUNTS + "/" + account.get("id").asLong() + "?version="
        + (account.get("version").asLong() + 1), null, admin).statusCode());
  }

  @Test
  void storeAccountsNeedTheirPermissions() throws Exception {
    ok(200, send("QUERY", ACCOUNTS, "{}", reader));
    assertEquals(403, send("POST", ACCOUNTS, """
        {"userId": %d, "siteId": %d}""".formatted(U3, store), reader).statusCode());
  }

  // ---- helpers ----

  private static String code() {
    return "SA-WS-" + (++codes);
  }

  private static HttpResponse<String> send(String method, String path, String body, String token) throws Exception {
    return stack.send(method, path, body, token, ACME);
  }

  private static JsonNode ok(int status, HttpResponse<String> r) throws Exception {
    assertEquals(status, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  /** A 422's errors as "field:CODE". */
  private static List<String> errors(HttpResponse<String> r) throws Exception {
    assertEquals(422, r.statusCode(), r.body());
    List<String> out = new ArrayList<>();
    MySqlTestStack.json(r).get("errors").forEach(e -> out.add(e.get("field").asText() + ":" + e.get("code").asText()));
    return out;
  }
}
