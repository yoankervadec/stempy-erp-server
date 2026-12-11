package com.lesconstructionssapete.stempyerpserver.modules.company;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.events.EventBus;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.CompanyAccess;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged;

/**
 * A change to the company's time zone or language empties the permission
 * cache once it is committed (docs/ARCHITECTURE.md §9, FOUNDATION F9).
 * Emptied inside the transaction, a request arriving before the commit reloads
 * the old value and the cache keeps it until its TTL. The listener below plays
 * that request: it reads the company's zones through the cache in the writing
 * transaction, after the company module's listener. The stack uses the
 * production TTL, so the next request only sees the new zone if the cache was
 * emptied after the commit.
 */
class CompanyCacheMySqlTest {

  private static final String PASSWORD = "test-password";
  private static final long ACME = 2;
  private static final long U1 = 2;

  private static MySqlTestStack stack;
  private static String editor;

  /** Reloads the company's zones mid-transaction, as a concurrent request would. */
  static final class ConcurrentReader implements ERPModule {
    @Override
    public String name() {
      return "test-concurrent-reader";
    }

    @Override
    public void registerEntities(EntityRegistry entityRegistry) {
    }

    @Override
    public void registerEventHandlers(EventBus eventBus, ServiceRegistry services) {
      CompanyAccess access = services.get(CompanyAccess.class);
      eventBus.subscribe(EntityChanged.class, EntityChanged.on(Company.DEF,
          (uow, e) -> access.zones(U1, e.companyId())));
    }
  }

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(CompanyCacheMySqlTest.class, AuthSettings.defaults(), CompanyCacheMySqlTest::seed,
        List.of(new ConcurrentReader()));
    stack.users().setPassword("U1", PASSWORD.toCharArray());
    editor = stack.login("U1", PASSWORD);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME");
    seed.user(U1, "U1", "Editor", ACME).member(U1, ACME);
    seed.role(ACME, 10, "EDITOR", List.of("company.settings.read", "company.settings.update"));
    seed.assign(U1, ACME, 10);
  }

  private static JsonNode ok(HttpResponse<String> r) throws Exception {
    assertEquals(200, r.statusCode(), r.body());
    return MySqlTestStack.json(r);
  }

  @Test
  void theNextRequestSeesTheCompanysNewTimeZone() throws Exception {
    assertEquals("America/Toronto", ok(stack.send("GET", "/auth/me", null, editor)).get("timeZone").asText());
    long version = ok(stack.send("GET", "/company/companies/" + ACME, null, editor)).get("version").asLong();

    ok(stack.send("PATCH", "/company/companies/" + ACME,
        "{\"version\": " + version + ", \"timeZone\": \"America/Vancouver\"}", editor));

    assertEquals("America/Vancouver", ok(stack.send("GET", "/auth/me", null, editor)).get("timeZone").asText());
  }
}
