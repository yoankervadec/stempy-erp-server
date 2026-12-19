package com.lesconstructionssapete.stempyerpserver.platform.query;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestStock;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestWidget;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

class InsertTest {

  private static final Instant NOW = Instant.parse("2026-12-18T15:00:00Z");
  private static final WriteContext CTX = new WriteContext(42L, 9L, NOW);

  private static List<Object> values(Statement s) {
    return s.binds().stream().map(Bind::value).toList();
  }

  /** A table scoped by a company column, with a defaulted field. */
  static final class Note {
    static final EntityDefinition<Note> DEF = EntityDefinition.of("note", "notes", Note::new);
    static final Field<Note, Long> ID = DEF.id("id", n -> n.id, (n, v) -> n.id = v);
    static final Field<Note, String> TEXT = DEF.string("text", "text", n -> n.text, (n, v) -> n.text = v).required();
    static final Field<Note, Boolean> PINNED = DEF.bool("pinned", "is_pinned", n -> n.pinned, (n, v) -> n.pinned = v)
        .defaultValue(false);
    Long id;
    String text;
    Boolean pinned;
  }

  @Test
  void insertFillsTheServerColumnsAsAGenericCreate() {
    Statement s = Insert.into(TestStock.DEF)
        .set(TestStock.PART_ID, 7L)
        .set(TestStock.QUANTITY, new BigDecimal("3"))
        .statement(CTX);

    assertEquals("INSERT INTO stock (part_id, quantity, version, company_id, live_key, created_at, created_by,"
        + " updated_at, updated_by) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)", s.sql());
    assertEquals(List.of(7L, new BigDecimal("3"), 0L, 42L, 1L, NOW, 9L, NOW, 9L), values(s));
  }

  @Test
  void aFieldLeftOutGetsItsDefault() {
    Statement s = Insert.into(Note.DEF).set(Note.TEXT, "hello").statement(CTX);

    assertEquals("INSERT INTO notes (text, is_pinned, company_id) VALUES (?, ?, ?)", s.sql());
    assertEquals(List.of("hello", false, 42L), values(s));
  }

  @Test
  void refusesWhatWouldBeAMistake() {
    // a required field without a value, or set to null
    assertThrows(IllegalStateException.class, () -> Insert.into(Note.DEF).statement(CTX));
    assertThrows(IllegalStateException.class, () -> Insert.into(Note.DEF).set(Note.TEXT, null).statement(CTX));
    // server-kept columns
    assertThrows(IllegalArgumentException.class, () -> Insert.into(TestStock.DEF).set(TestStock.DEF.id(), 1L));
    assertThrows(IllegalArgumentException.class,
        () -> Insert.into(TestStock.DEF).set(TestStock.DEF.versionField(), 1L));
    // a field of the same Java type declared by another definition
    assertThrows(IllegalArgumentException.class, () -> Insert.into(Note.DEF).set(OtherNoteDef.NAME, "x"));
  }

  /** Another definition for Note, so its field type-checks against Note.DEF. */
  static final class OtherNoteDef {
    static final EntityDefinition<Note> DEF = EntityDefinition.of("noteCopy", "note_copies", Note::new);
    static final Field<Note, String> NAME = DEF.string("text", "text", n -> n.text, (n, v) -> n.text = v);
  }

  @Test
  void anEntityScopedByItsOwnIdIsInsertedByHand() {
    EntityDefinition<Note> byId = EntityDefinition.of("tenant", "tenants", Note::new).companyColumn("id");
    byId.id("id", n -> n.id, (n, v) -> n.id = v);

    assertThrows(IllegalStateException.class, () -> Insert.into(byId));
  }

  @Test
  void aBatchSharesTheBuildersValuesAndAddsEachItems() {
    List<Statement> rows = Insert.into(TestStock.DEF)
        .set(TestStock.PART_ID, 7L)
        .statements(CTX, List.of("1", "2"), (row, q) -> row.set(TestStock.QUANTITY, new BigDecimal(q)));

    assertEquals(2, rows.size());
    assertEquals(rows.get(0).sql(), rows.get(1).sql());
    assertEquals(7L, values(rows.get(1)).get(0));
    assertEquals(new BigDecimal("2"), values(rows.get(1)).get(1));
  }

  @Test
  void aBatchWhoseRowsSetDifferentFieldsIsRefused() {
    List<Statement> rows = Insert.into(TestWidget.DEF).statements(CTX, List.of(1, 2), (row, i) -> {
      row.set(TestWidget.NAME, "w" + i);
      if (i == 2) {
        row.set(TestWidget.COST, BigDecimal.ONE);
      }
    });

    IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
        () -> Statement.insertAll(null, rows));
    assertTrue(e.getMessage().startsWith("row 1 of a batch differs from row 0"), e.getMessage());
  }
}
