package com.lesconstructionssapete.stempyerpserver.platform.query;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldAccess;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestJob;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestJobRun;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestPart;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestWidget;

class QueryTranslatorTest {

  private final QuerySpecParser parser = new QuerySpecParser(QueryLimits.defaults());
  private final QueryTranslator translator = new QueryTranslator(QueryLimits.defaults());

  @Test
  void simpleFilterIsScopedToCompanyAndUsesPlaceholders() {
    QuerySpec spec = parser.parse(Map.of(
        "where", Map.of("field", "name", "op", "equals", "value", "abc")));

    SQLQuery<TestWidget> q = translator.translate(TestWidget.DEF, spec, 42L, FieldAccess.ALLOW_ALL);

    assertEquals(
        "SELECT t0.id, t0.name, t0.unit_cost FROM widget t0 "
            + "WHERE t0.company_id = ? AND t0.name = ? "
            + "ORDER BY t0.id ASC LIMIT ? OFFSET ?",
        q.sql());
    // order matters: company, filter value, limit, offset (50 is the default page
    // size)
    assertEquals(List.of(42L, "abc", 50L, 0L), q.binds().stream().map(Bind::value).toList());
  }

  @Test
  void hostileValueIsBoundNeverConcatenated() {
    QuerySpec spec = parser.parse(Map.of(
        "where", Map.of("field", "name", "op", "equals", "value", "x'; DROP TABLE widget; --")));

    SQLQuery<TestWidget> q = translator.translate(TestWidget.DEF, spec, 42L, FieldAccess.ALLOW_ALL);

    assertFalse(q.sql().contains("DROP")); // not in the SQL text
    assertTrue(q.binds().stream().anyMatch(b -> b.value().equals("x'; DROP TABLE widget; --")));
  }

  @Test
  void unknownFieldIsRejected() {
    QuerySpec spec = parser.parse(Map.of(
        "where", Map.of("field", "password", "op", "equals", "value", "x")));

    ValidationFailedException e = assertThrows(ValidationFailedException.class,
        () -> translator.translate(TestWidget.DEF, spec, 42L, FieldAccess.ALLOW_ALL));

    assertEquals("UNKNOWN_FIELD", e.fieldErrors().get(0).code());
  }

  @Test
  void userWithoutPermissionCannotFilterOnProtectedField() {
    QuerySpec spec = parser.parse(Map.of(
        "where", Map.of("field", "cost", "op", "greaterThan", "value", 1)));

    FieldAccess noPermissions = FieldAccess.forPermissions(p -> false);

    ValidationFailedException e = assertThrows(ValidationFailedException.class,
        () -> translator.translate(TestWidget.DEF, spec, 42L, noPermissions));
    assertEquals("UNKNOWN_FIELD", e.fieldErrors().get(0).code()); // looks the same as a field that doesn't exist
  }

  @Test
  void userWithPermissionCanFilterOnProtectedField() {
    QuerySpec spec = parser.parse(Map.of(
        "where", Map.of("field", "cost", "op", "greaterThan", "value", 1)));

    FieldAccess hasCost = FieldAccess.forPermissions("widget.cost.read"::equals);

    SQLQuery<TestWidget> q = translator.translate(TestWidget.DEF, spec, 42L, hasCost);
    assertTrue(q.sql().contains("t0.unit_cost > ?"));
  }

  @Test
  void parserRejectsUnknownOperator() {
    ValidationFailedException e = assertThrows(ValidationFailedException.class,
        () -> parser.parse(Map.of("where", Map.of("field", "name", "op", "nope", "value", "x"))));

    assertEquals("UNKNOWN_OPERATOR", e.fieldErrors().get(0).code());
  }

  @Test
  void containsUsesMySqlLikeWithEscapedWildcards() {
    QuerySpec spec = parser.parse(Map.of(
        "where", Map.of("field", "name", "op", "contains", "value", "50%_!")));

    SQLQuery<TestWidget> q = translator.translate(TestWidget.DEF, spec, 42L, FieldAccess.ALLOW_ALL);

    assertTrue(q.sql().contains("t0.name LIKE ? ESCAPE '!'"), q.sql());
    assertFalse(q.sql().contains("ILIKE"));
    assertEquals("%50!%!_!!%", q.binds().get(1).value());
  }

  @Test
  void likeTurnsStarsAndQuestionMarksIntoWildcardsAndKeepsTheRestLiteral() {
    QuerySpec spec = parser.parse(Map.of(
        "where", Map.of("field", "name", "op", "like", "value", "w*o?d%_!\\*\\?\\\\")));

    SQLQuery<TestWidget> q = translator.translate(TestWidget.DEF, spec, 42L, FieldAccess.ALLOW_ALL);

    assertTrue(q.sql().contains("t0.name LIKE ? ESCAPE '!'"), q.sql());
    assertEquals("w%o_d!%!_!!*?\\", q.binds().get(1).value());
  }

  @Test
  void likeRefusesANonStringATrailingBackslashAndNonTextFields() {
    for (Object value : List.of(5, "", "ab\\")) {
      ValidationFailedException e = assertThrows(ValidationFailedException.class,
          () -> parser.parse(Map.of("where", Map.of("field", "name", "op", "like", "value", value))));
      assertEquals("INVALID_VALUE", e.fieldErrors().get(0).code(), String.valueOf(value));
    }

    QuerySpec onNumber = parser.parse(Map.of(
        "where", Map.of("field", "id", "op", "like", "value", "1*")));
    ValidationFailedException e = assertThrows(ValidationFailedException.class,
        () -> translator.translate(TestWidget.DEF, onNumber, 42L, FieldAccess.ALLOW_ALL));
    assertEquals("operator_not_allowed", e.fieldErrors().get(0).code());
  }

  @Test
  void notEqualsIsNullSafeInMySql() {
    QuerySpec spec = parser.parse(Map.of(
        "where", Map.of("field", "name", "op", "notEquals", "value", "abc")));

    SQLQuery<TestWidget> q = translator.translate(TestWidget.DEF, spec, 42L, FieldAccess.ALLOW_ALL);

    assertTrue(q.sql().contains("NOT (t0.name <=> ?)"), q.sql());
    assertFalse(q.sql().contains("DISTINCT"));
  }

  // ---- quick search and look-ahead (docs/ARCHITECTURE.md §23.10) ----

  @Test
  void searchLooksAtTheTitleStartAndAnywhereInTheSubtitle() {
    QuerySpec spec = parser.parse(Map.of("search", "  bo%  "));

    SQLQuery<TestPart> q = translator.translate(TestPart.DEF, spec, 42L, FieldAccess.ALLOW_ALL);

    assertTrue(q.sql().contains("AND (t0.code LIKE ? ESCAPE '!' OR t0.name LIKE ? ESCAPE '!')"), q.sql());
    // trimmed, wildcards escaped
    assertEquals(List.of(42L, "bo!%%", "%bo!%%", 50L, 0L), q.binds().stream().map(Bind::value).toList());
  }

  @Test
  void searchIsCombinedWithTheFilter() {
    QuerySpec spec = parser.parse(Map.of("search", "bo",
        "where", Map.of("field", "name", "op", "equals", "value", "Bolt")));

    SQLQuery<TestPart> q = translator.translate(TestPart.DEF, spec, 42L, FieldAccess.ALLOW_ALL);

    assertTrue(q.sql().contains("AND t0.name = ? AND (t0.code LIKE"), q.sql());
  }

  @Test
  void searchSkipsUnreadableFieldsAndFailsWithoutATextTitle() {
    // TestWidget is named by its id: nothing to search in
    assertEquals(List.of(), QueryTranslator.searchFields(TestWidget.DEF, FieldAccess.ALLOW_ALL));
    var e = assertThrows(ValidationFailedException.class, () -> translator.translate(TestWidget.DEF,
        parser.parse(Map.of("search", "x")), 42L, FieldAccess.ALLOW_ALL));
    assertEquals("NOT_SEARCHABLE", e.fieldErrors().get(0).code());
    assertEquals(2, QueryTranslator.searchFields(TestPart.DEF, FieldAccess.ALLOW_ALL).size());
  }

  @Test
  void aBlankSearchIsNoSearchAndALongOneIsRefused() {
    assertEquals(null, parser.parse(Map.of("search", "   ")).search());
    var e = assertThrows(ValidationFailedException.class,
        () -> parser.parse(Map.of("search", "x".repeat(QuerySpecParser.MAX_SEARCH_LENGTH + 1))));
    assertEquals("TOO_LONG", e.fieldErrors().get(0).code());
    assertEquals("INVALID_TYPE", assertThrows(ValidationFailedException.class,
        () -> parser.parse(Map.of("search", 5))).fieldErrors().get(0).code());
  }

  @Test
  void lookAheadReadsOneRowMore() {
    QuerySpec spec = parser.parse(Map.of("page", Map.of("limit", 10)));

    SQLQuery<TestWidget> q = translator.translate(TestWidget.DEF, spec, 42L, FieldAccess.ALLOW_ALL, true);

    assertEquals(List.of(42L, 11L, 0L), q.binds().stream().map(Bind::value).toList());
  }

  // ---- counts (§23.15 D15) ----

  @Test
  void aCountUsesTheListsWhereIgnoresItsSortAndPageAndStopsPastItsCap() {
    QuerySpec spec = parser.parse(Map.of(
        "where", Map.of("field", "name", "op", "equals", "value", "abc"),
        "sort", List.of(Map.of("field", "name", "dir", "desc")),
        "page", Map.of("limit", 5, "offset", 10)));

    SQLQuery<TestWidget> q = translator.count(TestWidget.DEF, spec, 42L, FieldAccess.ALLOW_ALL, 100);

    assertEquals("SELECT COUNT(*) FROM (SELECT 1 FROM widget t0 WHERE t0.company_id = ? AND t0.name = ?"
        + " LIMIT ?) counted", q.sql());
    assertEquals(List.of(42L, "abc", 101L), q.binds().stream().map(Bind::value).toList());
  }

  @Test
  void aCountThroughAToManyRelationIsAnExistsSoNoRowCountsTwice() {
    QuerySpec spec = parser.parse(Map.of("where", Map.of("field", "stock.status", "op", "equals",
        "value", "AVAILABLE"), "search", "bo"));

    SQLQuery<TestPart> q = translator.count(TestPart.DEF, spec, 42L, FieldAccess.ALLOW_ALL, 10);

    // the filter on stock is an EXISTS, not a JOIN: a part with two stock rows counts once; no ORDER BY
    assertEquals("SELECT COUNT(*) FROM (SELECT 1 FROM parts t0 WHERE t0.company_id = ? AND t0.deleted_at IS NULL"
        + " AND EXISTS (SELECT 1 FROM stock t1 WHERE t1.part_id = t0.id AND t1.company_id = ?"
        + " AND t1.deleted_at IS NULL AND t1.status = ?)"
        + " AND (t0.code LIKE ? ESCAPE '!' OR t0.name LIKE ? ESCAPE '!') LIMIT ?) counted", q.sql());
    assertEquals(11L, q.binds().get(q.binds().size() - 1).value());
  }

  @Test
  void aCountRefusesWhatTheListRefuses() {
    QuerySpec spec = parser.parse(Map.of("where", Map.of("field", "nope", "op", "equals", "value", 1)));

    assertThrows(ValidationFailedException.class,
        () -> translator.count(TestWidget.DEF, spec, 42L, FieldAccess.ALLOW_ALL, 10));
  }

  @Test
  void aSystemScopedDefinitionSeesTheSystemCompanysRows() {
    SQLQuery<TestJob> q = translator.count(TestJob.DEF, parser.parse(Map.of()), 42L, FieldAccess.ALLOW_ALL, 10);

    // never the caller's company: the definition sees the install-wide rows only
    assertEquals("SELECT COUNT(*) FROM (SELECT 1 FROM jobs t0 WHERE t0.company_id = ?"
        + " AND t0.deleted_at IS NULL LIMIT ?) counted", q.sql());
    assertEquals(List.of(1L, 11L), q.binds().stream().map(Bind::value).toList());
  }

  @Test
  void theSystemScopeAlsoHoldsThroughAJoin() {
    QuerySpec spec = parser.parse(Map.of("where", Map.of("field", "job.name", "op", "equals", "value", "x")));

    SQLQuery<TestJobRun> q = translator.count(TestJobRun.DEF, spec, 42L, FieldAccess.ALLOW_ALL, 10);

    assertEquals("SELECT COUNT(*) FROM (SELECT 1 FROM job_runs t0 LEFT JOIN jobs t1 ON t1.id = t0.job_id"
        + " AND t1.company_id = ? AND t1.deleted_at IS NULL WHERE t0.company_id = ?"
        + " AND t1.name = ? LIMIT ?) counted", q.sql());
    assertEquals(List.of(1L, 1L, "x", 11L), q.binds().stream().map(Bind::value).toList());
  }

  @Test
  void aJsonFieldIsFilteredOnlyByIsNullAndNeverSorted() {
    QuerySpec isNull = parser.parse(Map.of("where", Map.of("field", "parameters", "op", "isNull", "value", true)));
    assertTrue(translator.count(TestJob.DEF, isNull, 42L, FieldAccess.ALLOW_ALL, 10).sql()
        .contains("t0.parameters IS NULL"));

    QuerySpec equals = parser.parse(Map.of("where", Map.of("field", "parameters", "op", "equals", "value", "x")));
    assertThrows(ValidationFailedException.class,
        () -> translator.count(TestJob.DEF, equals, 42L, FieldAccess.ALLOW_ALL, 10));
    QuerySpec sorted = parser.parse(Map.of("sort", List.of(Map.of("field", "parameters", "dir", "asc"))));
    assertThrows(ValidationFailedException.class,
        () -> translator.translate(TestJob.DEF, sorted, 42L, FieldAccess.ALLOW_ALL));
  }
}
