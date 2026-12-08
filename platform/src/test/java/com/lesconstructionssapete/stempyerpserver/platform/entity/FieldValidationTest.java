package com.lesconstructionssapete.stempyerpserver.platform.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestWidget;

class FieldValidationTest {

  @Test
  void nameLongerThanMaxLengthIsRejected() {
    List<FieldError> errors = new ArrayList<>();

    TestWidget.NAME.validate("toolong", errors); // max is 5

    assertEquals(1, errors.size());
    assertEquals("TOO_LONG", errors.get(0).code());
  }

  @Test
  void missingRequiredValueIsRejected() {
    List<FieldError> errors = new ArrayList<>();
    TestWidget.NAME.validate(null, errors);
    assertEquals("REQUIRED", errors.get(0).code());
  }

  @Test
  void validValuePasses() {
    List<FieldError> errors = new ArrayList<>();
    TestWidget.NAME.validate("ok", errors);
    assertTrue(errors.isEmpty());
  }

  /** A field whose values are known at startup only (document types): its own entity, not the shared widget. */
  private static final class Typed {
    static final EntityDefinition<Typed> DEF = EntityDefinition.of("typed", "typed", Typed::new);
    static final Field<Typed, String> KIND = DEF.string("kind", "kind", t -> t.kind, (t, v) -> t.kind = v)
        .oneOf(List.of("a.one", "b.two"));
    static final Field<Typed, Long> COUNT = DEF.integer("count", "count", t -> t.count, (t, v) -> t.count = v);
    private String kind;
    private Long count;
  }

  @Test
  void oneOfAcceptsOnlyItsValues() {
    List<FieldError> errors = new ArrayList<>();
    Typed.KIND.validate("b.two", errors);
    assertTrue(errors.isEmpty());
    Typed.KIND.validate("c.three", errors);
    assertEquals("INVALID_VALUE", errors.get(0).code());
    assertEquals(List.of("a.one", "b.two"), Typed.KIND.values());
    assertTrue(Typed.COUNT.values().isEmpty());
  }

  @Test
  void oneOfIsForStringFieldsWithValues() {
    assertThrows(IllegalStateException.class, () -> Typed.COUNT.oneOf(List.of("1")));
    assertThrows(IllegalArgumentException.class, () -> Typed.KIND.oneOf(List.of()));
  }
}
