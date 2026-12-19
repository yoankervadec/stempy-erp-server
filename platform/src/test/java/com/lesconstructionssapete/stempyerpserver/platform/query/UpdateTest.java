package com.lesconstructionssapete.stempyerpserver.platform.query;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestStock;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestWidget;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

class UpdateTest {

  private static final Instant NOW = Instant.parse("2026-12-18T15:00:00Z");
  private static final WriteContext CTX = new WriteContext(42L, 9L, NOW);

  private static List<Object> values(Statement s) {
    return s.binds().stream().map(Bind::value).toList();
  }

  @Test
  void updateMovesTheVersionAndAuditOnLiveRowsOfTheCompany() {
    Statement s = Update.of(TestStock.DEF)
        .set(TestStock.QUANTITY, new BigDecimal("3"))
        .set(TestStock.REPLACEMENT_ID, null)
        .where(TestStock.DEF.id().eq(5L))
        .statement(CTX);

    assertEquals("UPDATE stock SET quantity = ?, replacement_id = ?, updated_at = ?, updated_by = ?,"
        + " version = version + 1 WHERE company_id = ? AND deleted_at IS NULL AND id = ?", s.sql());
    assertEquals(Arrays.asList(new BigDecimal("3"), null, NOW, 9L, 42L, 5L), values(s));
  }

  @Test
  void softDeleteSetsDeletedAtAndClearsTheLiveKey() {
    Statement s = Update.softDelete(TestStock.DEF).where(TestStock.PART_ID.eq(7L)).statement(CTX);

    assertEquals("UPDATE stock SET deleted_at = ?, live_key = NULL, updated_at = ?, updated_by = ?,"
        + " version = version + 1 WHERE company_id = ? AND deleted_at IS NULL AND part_id = ?", s.sql());
    assertEquals(List.of(NOW, NOW, 9L, 42L, 7L), values(s));
  }

  @Test
  void touchMovesOnlyTheVersionAndUpdateStamps() {
    Statement s = Update.touch(TestStock.DEF).where(TestStock.DEF.id().eq(5L)).statement(CTX);

    assertEquals("UPDATE stock SET updated_at = ?, updated_by = ?, version = version + 1"
        + " WHERE company_id = ? AND deleted_at IS NULL AND id = ?", s.sql());
    assertThrows(IllegalStateException.class, () -> Update.touch(TestWidget.DEF));
  }

  @Test
  void aPlainTableGetsNoBookkeeping() {
    Statement s = Update.of(TestWidget.DEF).set(TestWidget.NAME, "b").where(TestWidget.ID.eq(1L)).statement(CTX);

    assertEquals("UPDATE widget SET name = ? WHERE company_id = ? AND id = ?", s.sql());
  }

  @Test
  void aBatchSharesTheBuildersSetsAndConditions() {
    List<Statement> rows = Update.of(TestStock.DEF)
        .set(TestStock.STATUS, TestStock.Status.RESERVED)
        .where(TestStock.PART_ID.eq(7L))
        .statements(CTX, List.of(5L, 6L), (u, id) -> u
            .set(TestStock.QUANTITY, BigDecimal.ZERO)
            .where(TestStock.DEF.id().eq(id)));

    assertEquals("UPDATE stock SET status = ?, quantity = ?, updated_at = ?, updated_by = ?, version = version + 1"
        + " WHERE company_id = ? AND deleted_at IS NULL AND part_id = ? AND id = ?", rows.get(1).sql());
    assertEquals(List.of(TestStock.Status.RESERVED, BigDecimal.ZERO, NOW, 9L, 42L, 7L, 6L), values(rows.get(1)));
    // each row is checked as a single update: no condition is refused
    assertThrows(IllegalStateException.class,
        () -> Update.of(TestStock.DEF).statements(CTX, List.of(1L), (u, id) -> { }));
  }

  @Test
  void aBatchWhoseConditionsDifferInShapeIsRefused() {
    List<Statement> rows = Update.of(TestWidget.DEF).set(TestWidget.NAME, "x")
        .statements(CTX, List.of(List.of(1L), List.of(1L, 2L)), (u, ids) -> u.where(TestWidget.ID.in(ids)));

    assertThrows(IllegalArgumentException.class, () -> Statement.updateAll(null, rows));
  }

  @Test
  void refusesWhatWouldBeAMistake() {
    // no condition: would change every row of the company
    assertThrows(IllegalStateException.class,
        () -> Update.of(TestWidget.DEF).set(TestWidget.NAME, "b").statement(CTX));
    // nothing to set
    assertThrows(IllegalStateException.class,
        () -> Update.of(TestWidget.DEF).where(TestWidget.ID.eq(1L)).statement(CTX));
    // server-kept columns
    assertThrows(IllegalArgumentException.class, () -> Update.of(TestStock.DEF).set(TestStock.DEF.id(), 1L));
    assertThrows(IllegalArgumentException.class,
        () -> Update.of(TestStock.DEF).set(TestStock.DEF.versionField(), 1L));
    assertThrows(IllegalStateException.class, () -> Update.softDelete(TestWidget.DEF));
  }
}
