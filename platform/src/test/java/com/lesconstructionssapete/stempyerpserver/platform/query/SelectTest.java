package com.lesconstructionssapete.stempyerpserver.platform.query;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.platform.entity.Condition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Operator;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestStock;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestWidget;

class SelectTest {

  private static List<Object> values(Statement s) {
    return s.binds().stream().map(Bind::value).toList();
  }

  @Test
  void wholeEntityReadsEveryDeclaredFieldOfLiveRowsOfTheCompany() {
    List<Field<TestStock, ?>> all = List.copyOf(TestStock.DEF.fields());
    Statement s = Select.from(TestStock.DEF).where(TestStock.PART_ID.eq(7L)).statement(42L, all, null);

    String columns = String.join(", ", all.stream().map(Field::column).toList());
    assertEquals("SELECT " + columns + " FROM stock WHERE company_id = ? AND deleted_at IS NULL AND part_id = ?",
        s.sql());
    assertEquals(List.of(42L, 7L), values(s));
  }

  @Test
  void conditionsOrderLimitAndLockKeepTheBindOrder() {
    Statement s = Select.from(TestStock.DEF)
        .where(TestStock.PART_ID.in(List.of(1L, 2L)))
        .where(Condition.or(TestStock.STATUS.eq(TestStock.Status.RESERVED), TestStock.REPLACEMENT_ID.isNotNull()))
        .orderByDesc(TestStock.QUANTITY)
        .orderBy(TestStock.DEF.id())
        .forUpdate()
        .statement(42L, List.of(TestStock.DEF.id()), 10);

    assertEquals("SELECT id FROM stock WHERE company_id = ? AND deleted_at IS NULL AND part_id IN (?, ?)"
        + " AND (status = ? OR replacement_id IS NOT NULL) ORDER BY quantity DESC, id ASC LIMIT ? FOR UPDATE",
        s.sql());
    assertEquals(List.of(42L, 1L, 2L, TestStock.Status.RESERVED, 10L), values(s));
  }

  @Test
  void anOffsetPagesAfterTheLimit() {
    Statement s = Select.from(TestWidget.DEF).orderByDesc(TestWidget.ID).offset(20).statement(42L, List.of(), 10);

    assertEquals("SELECT 1 FROM widget WHERE company_id = ? ORDER BY id DESC LIMIT ? OFFSET ?", s.sql());
    assertEquals(List.of(42L, 10L, 20L), values(s));
    assertThrows(IllegalStateException.class,
        () -> Select.from(TestWidget.DEF).offset(5).statement(42L, List.of(), null));
  }

  @Test
  void forShareTakesASharedLock() {
    Statement s = Select.from(TestWidget.DEF).forShare().statement(42L, List.of(), null);

    assertEquals("SELECT 1 FROM widget WHERE company_id = ? FOR SHARE", s.sql());
  }

  @Test
  void notEqualsIsNullSafe() {
    Statement s = Select.from(TestWidget.DEF).where(TestWidget.NAME.ne("a")).statement(42L, List.of(), 1);

    assertEquals("SELECT 1 FROM widget WHERE company_id = ? AND NOT (name <=> ?) LIMIT ?", s.sql());
  }

  @Test
  void emptyInMatchesNothing() {
    Statement s = Select.from(TestWidget.DEF).where(TestWidget.ID.in(List.of())).statement(42L, List.of(), null);

    assertEquals("SELECT 1 FROM widget WHERE company_id = ? AND 1 = 0", s.sql());
    assertEquals(List.of(42L), values(s));
  }

  @Test
  void includeDeletedDropsTheLiveCondition() {
    Statement s = Select.from(TestStock.DEF).includeDeleted().where(TestStock.DEF.id().eq(5L))
        .statement(42L, List.of(), null);

    assertFalse(s.sql().contains("deleted_at"));
    assertThrows(IllegalStateException.class, () -> Select.from(TestWidget.DEF).includeDeleted());
  }

  @Test
  void hostileValueIsBoundNeverConcatenated() {
    String hostile = "x'; DROP TABLE widget; --";
    Statement s = Select.from(TestWidget.DEF).where(TestWidget.NAME.eq(hostile)).statement(42L, List.of(), null);

    assertFalse(s.sql().contains("DROP"));
    assertEquals(List.of(42L, hostile), values(s));
  }

  @Test
  void containsAndStartsWithMatchTheTextLiterally() {
    Statement s = Select.from(TestWidget.DEF)
        .where(TestWidget.NAME.contains("50%_off"))
        .where(TestWidget.NAME.startsWith("a!"))
        .statement(42L, List.of(), null);

    assertEquals("SELECT 1 FROM widget WHERE company_id = ? AND name LIKE ? ESCAPE '!' AND name LIKE ? ESCAPE '!'",
        s.sql());
    assertEquals(List.of(42L, "%50!%!_off%", "a!!%"), values(s));
  }

  @Test
  void anOperatorTheFieldTypeRefusesIsRefusedAsForClients() {
    // text operators on numbers and enums
    assertThrows(IllegalArgumentException.class, () -> TestWidget.ID.contains(5L));
    assertThrows(IllegalArgumentException.class, () -> TestStock.QUANTITY.startsWith(BigDecimal.ONE));
    assertThrows(IllegalArgumentException.class, () -> TestStock.STATUS.gt(TestStock.Status.AVAILABLE));
    // LIKE patterns are the clients'
    assertThrows(IllegalArgumentException.class, () -> new Condition.Compare<>(TestWidget.NAME, Operator.LIKE, "a*"));
  }

  @Test
  void comparingWithNullMustSayIsNull() {
    assertThrows(NullPointerException.class, () -> TestWidget.NAME.eq(null));
  }
}
