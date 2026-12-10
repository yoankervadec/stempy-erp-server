package com.lesconstructionssapete.stempyerpserver.modules.audit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditRecord;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/**
 * The hand-written security writes are audited: role assignments,
 * memberships and password changes, only when something changes, and never
 * with a password or its hash.
 */
class SecurityAuditMySqlTest {

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static AuditLog audit;
  private static UsersApi users;

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(SecurityAuditMySqlTest.class, AuthSettings.defaults(), SecurityAuditMySqlTest::seed);
    uow = new UnitOfWorkFactory(stack.dataSource());
    audit = stack.services().get(AuditLog.class);
    users = stack.users();
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  /** SYSTEM holds id 1 of both tables. */
  private static final long ACME = 2, OTHER = 3;
  private static final long U1 = 2, U2 = 3, U3 = 4;

  private static void seed(Statement st) throws SQLException {
    TestSeed seed = TestSeed.on(st);
    seed.company(ACME, "ACME").company(OTHER, "OTHER");
    seed.user(U1, "U1", "Member", ACME).user(U2, "U2", "Newcomer", null).user(U3, "U3", "Disabled member", ACME);
    seed.member(U1, ACME).member(U3, ACME, false);
    seed.role(ACME, 10, "EDITOR", List.of(), "name", "Editor").role(ACME, 11, "READER", List.of(), "name", "Reader")
        .role(OTHER, 111, "READER", List.of(), "name", "Reader");
    seed.assign(U1, ACME, 11).assign(U3, ACME, 11);
  }

  /** Newest first. */
  private static List<AuditRecord> history(long userId, long companyId) {
    return uow.executeReadOnly(u -> audit.history(u, "user", userId, companyId, 100, 0));
  }

  private static List<String> actions(long userId, long companyId) {
    return history(userId, companyId).stream().map(AuditRecord::action).toList();
  }

  @Test
  void aNewRoleIsAuditedOnceAndARepeatIsNot() {
    users.assignRole("U1", "ACME", "EDITOR"); // already a member: only the role is new
    AuditRecord role = history(U1, ACME).getFirst();
    assertEquals("ROLE_ASSIGNED", role.action());
    assertEquals(ACME, role.companyId());
    assertEquals(SystemActor.USER_ID, role.userId()); // from the command line: SYSTEM
    assertTrue(role.changes().get("role").get("old").isNull());
    assertEquals("EDITOR", role.changes().get("role").get("new").asText());

    users.assignRole("U1", "ACME", "EDITOR");
    assertEquals(List.of("ROLE_ASSIGNED"), actions(U1, ACME)); // nothing changed, nothing recorded
  }

  @Test
  void aNewMembershipIsAuditedInItsCompany() {
    users.assignRole("U2", "OTHER", "READER");
    assertEquals(List.of("ROLE_ASSIGNED", "MEMBERSHIP_GRANTED"), actions(U2, OTHER));
    AuditRecord membership = history(U2, OTHER).get(1);
    assertTrue(membership.changes().get("enabled").get("old").isNull()); // there was none
    assertTrue(membership.changes().get("enabled").get("new").asBoolean());
    assertEquals(List.of(), actions(U2, ACME)); // nothing in ACME
  }

  @Test
  void reEnablingAMembershipIsAudited() {
    users.assignRole("U3", "ACME", "READER"); // has the role; the membership was disabled
    assertEquals(List.of("MEMBERSHIP_GRANTED"), actions(U3, ACME));
    AuditRecord membership = history(U3, ACME).getFirst();
    assertEquals(false, membership.changes().get("enabled").get("old").asBoolean());
  }

  @Test
  void aPasswordChangeIsAuditedWithoutAnyValue() {
    users.setPassword("U1", "correct horse battery".toCharArray());

    // install-wide: a user's password is not per company, so the SYSTEM company's
    AuditRecord change = history(U1, SystemActor.COMPANY_ID).getFirst();
    assertEquals("PASSWORD_CHANGED", change.action());
    assertEquals(SystemActor.COMPANY_ID, change.companyId());
    assertEquals(0, change.changes().size());
    String hash = uow.executeReadOnly(u -> Jdbc.queryFirst(u,
        "SELECT password_hash FROM user_credentials WHERE user_id = ? AND deleted_at IS NULL", rs -> rs.getString(1), U1))
        .orElseThrow();
    assertEquals(0, (int) uow.executeReadOnly(u -> Jdbc.queryFirst(u,
        "SELECT COUNT(*) FROM audit_log WHERE changes IS NOT NULL AND CAST(changes AS CHAR) LIKE ?",
        rs -> rs.getInt(1), "%" + hash.substring(0, 20) + "%")).orElseThrow());
  }
}
