package com.lesconstructionssapete.stempyerpserver.platform.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestJob;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestPart;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestStock;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestWidget;

/** A layout's mistakes fail when it is built (docs/ARCHITECTURE.md §23.7). */
class RecordLayoutTest {

  @Test
  void aCompleteLayoutBuilds() {
    RecordLayout layout = RecordLayout.of(TestPart.DEF)
        .section("general", 2, TestPart.CODE, TestPart.NAME)
        .collection(TestPart.STOCK_REL, c -> c.columns(TestStock.PART_ID, TestStock.QUANTITY)
            .footerSum(TestStock.QUANTITY).editable().fixedRows());

    assertEquals("stock", layout.collections().get(0).name());
    assertTrue(layout.collections().get(0).editable());
    assertEquals(1, layout.collections().get(0).footerSums().size());
  }

  @Test
  void fieldsMustBeTheEntitysOwn() {
    assertThrows(IllegalArgumentException.class,
        () -> RecordLayout.of(TestPart.DEF).section("general", 2, TestWidget.NAME));
    assertThrows(IllegalArgumentException.class,
        () -> RecordLayout.of(TestPart.DEF).collection(TestPart.STOCK_REL, c -> c.columns(TestPart.CODE)));
    assertThrows(IllegalArgumentException.class,
        () -> RecordLayout.of(TestPart.DEF).summary(TestStock.QUANTITY));
  }

  @Test
  void aCollectionGoesThroughTheEntitysOwnOneToMany() {
    // stock -> part is many-to-one
    assertThrows(IllegalArgumentException.class,
        () -> RecordLayout.of(TestStock.DEF).collection(TestStock.PART_REL, c -> c.columns(TestPart.CODE)));
    assertThrows(IllegalArgumentException.class,
        () -> RecordLayout.of(TestWidget.DEF).collection(TestPart.STOCK_REL, c -> c.columns(TestStock.PART_ID)));
    assertThrows(IllegalArgumentException.class,
        () -> RecordLayout.of(TestPart.DEF).collection(TestPart.STOCK_REL, c -> { }));
  }

  @Test
  void footerSumsAreDecimalColumns() {
    assertThrows(IllegalArgumentException.class, () -> RecordLayout.of(TestPart.DEF)
        .collection(TestPart.STOCK_REL, c -> c.columns(TestStock.PART_ID).footerSum(TestStock.PART_ID)));
    assertThrows(IllegalArgumentException.class, () -> RecordLayout.of(TestPart.DEF)
        .collection(TestPart.STOCK_REL, c -> c.columns(TestStock.PART_ID).footerSum(TestStock.QUANTITY)));
  }

  @Test
  void namesColumnsAndTabsAreChecked() {
    assertThrows(IllegalArgumentException.class,
        () -> RecordLayout.of(TestPart.DEF).section("general", 5, TestPart.CODE));
    assertThrows(IllegalArgumentException.class,
        () -> RecordLayout.of(TestPart.DEF).section("general", 1));
    assertThrows(IllegalArgumentException.class, () -> RecordLayout.of(TestPart.DEF)
        .section("general", 1, TestPart.CODE).section("general", 1, TestPart.NAME));
    assertThrows(IllegalArgumentException.class,
        () -> RecordLayout.of(TestPart.DEF).customTab(RecordLayout.HISTORY));
  }

  @Test
  void historyIsTheLastTabUnlessLeftOut() {
    assertEquals(List.of(RecordLayout.HISTORY), RecordLayout.of(TestPart.DEF).tabs());
    assertEquals(List.of("logo", RecordLayout.HISTORY), RecordLayout.of(TestPart.DEF).customTab("logo").tabs());
    assertEquals(List.of("logo"), RecordLayout.of(TestPart.DEF).customTab("logo").withoutHistory().tabs());
  }

  @Test
  void importanceIsOnSectionFieldsOnceAndStandardByDefault() {
    RecordLayout layout = RecordLayout.of(TestPart.DEF)
        .section("general", 2, TestPart.CODE, TestPart.NAME, TestPart.NOTE)
        .promoted(TestPart.CODE).additional(TestPart.NOTE);

    assertEquals(RecordLayout.Importance.PROMOTED, layout.importance(TestPart.CODE));
    assertEquals(RecordLayout.Importance.STANDARD, layout.importance(TestPart.NAME));
    assertEquals(RecordLayout.Importance.ADDITIONAL, layout.importance(TestPart.NOTE));
    // a field in no section, or marked twice
    assertThrows(IllegalArgumentException.class, () -> RecordLayout.of(TestPart.DEF)
        .section("general", 2, TestPart.CODE).promoted(TestPart.NAME));
    assertThrows(IllegalArgumentException.class, () -> RecordLayout.of(TestPart.DEF)
        .section("general", 2, TestPart.CODE).promoted(TestPart.CODE).additional(TestPart.CODE));
  }

  @Test
  void visibleWhenNamesAnEnumOrOneOfSectionFieldAndValuesItCanHold() {
    RecordLayout layout = RecordLayout.of(TestJob.DEF)
        .section("general", 2, TestJob.NAME, TestJob.JOB_KEY, TestJob.KIND, TestJob.CRON, TestJob.PARAMETERS)
        .visibleWhen(TestJob.CRON, TestJob.KIND, "CRON")
        .visibleWhen(TestJob.PARAMETERS, TestJob.JOB_KEY, "purge", "report");

    assertEquals(new RecordLayout.Visibility(TestJob.KIND, List.of("CRON")),
        layout.visibleWhen(TestJob.CRON).orElseThrow());
    assertEquals(List.of("purge", "report"), layout.visibleWhen(TestJob.PARAMETERS).orElseThrow().values());
    assertTrue(layout.visibleWhen(TestJob.NAME).isEmpty());

    // on a plain string field, a value the field can't hold, no value, itself, twice, outside the sections
    assertThrows(IllegalArgumentException.class, () -> RecordLayout.of(TestJob.DEF)
        .section("general", 2, TestJob.NAME, TestJob.CRON).visibleWhen(TestJob.CRON, TestJob.NAME, "x"));
    assertThrows(IllegalArgumentException.class, () -> RecordLayout.of(TestJob.DEF)
        .section("general", 2, TestJob.KIND, TestJob.CRON).visibleWhen(TestJob.CRON, TestJob.KIND, "HOURLY"));
    assertThrows(IllegalArgumentException.class, () -> RecordLayout.of(TestJob.DEF)
        .section("general", 2, TestJob.JOB_KEY, TestJob.CRON).visibleWhen(TestJob.CRON, TestJob.JOB_KEY, "other"));
    assertThrows(IllegalArgumentException.class, () -> RecordLayout.of(TestJob.DEF)
        .section("general", 2, TestJob.KIND, TestJob.CRON).visibleWhen(TestJob.CRON, TestJob.KIND));
    assertThrows(IllegalArgumentException.class, () -> RecordLayout.of(TestJob.DEF)
        .section("general", 2, TestJob.KIND).visibleWhen(TestJob.KIND, TestJob.KIND, "CRON"));
    assertThrows(IllegalArgumentException.class, () -> RecordLayout.of(TestJob.DEF)
        .section("general", 2, TestJob.KIND, TestJob.CRON).visibleWhen(TestJob.CRON, TestJob.KIND, "CRON")
        .visibleWhen(TestJob.CRON, TestJob.KIND, "INTERVAL"));
    assertThrows(IllegalArgumentException.class, () -> RecordLayout.of(TestJob.DEF)
        .section("general", 2, TestJob.CRON).visibleWhen(TestJob.CRON, TestJob.KIND, "CRON"));
  }
}
