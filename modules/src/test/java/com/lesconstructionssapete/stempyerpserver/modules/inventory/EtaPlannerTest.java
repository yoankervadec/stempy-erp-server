package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.EtaPlanner.Answer;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.EtaPlanner.Rule;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.EtaSource;

/** The ETA of a product short at a site (docs/ARCHITECTURE.md §30.6), without a database. */
class EtaPlannerTest {

  private static final LocalDate WORK = LocalDate.of(2026, 12, 5);
  private static final long STORE = 1, WAREHOUSE = 2, CENTRAL = 3;
  private static final BigDecimal TWO = new BigDecimal("2");

  private static Rule purchase(Integer days) {
    return new Rule(Replenishment.PURCHASE, null, days, null);
  }

  private static Rule transfer(long from, Integer days) {
    return new Rule(Replenishment.TRANSFER, from, days, null);
  }

  private static Rule restock(Rule r, LocalDate date) {
    return new Rule(r.replenishment(), r.fromSiteId(), r.leadTimeDays(), date);
  }

  private static Optional<Answer> eta(Map<Long, BigDecimal> available, Map<Long, Rule> rules) {
    return EtaPlanner.of(STORE, TWO, WORK, available, rules);
  }

  @Test
  void noProductSiteNoLeadTimeNoDate() {
    assertTrue(eta(Map.of(), Map.of()).isEmpty());
    assertTrue(eta(Map.of(), Map.of(STORE, purchase(null))).isEmpty());
  }

  @Test
  void aPurchaseArrivesAfterItsLeadTime() {
    assertEquals(new Answer(WORK.plusDays(21), EtaSource.LEAD_TIME, null),
        eta(Map.of(), Map.of(STORE, purchase(21))).orElseThrow());
    assertEquals(new Answer(WORK, EtaSource.LEAD_TIME, null), eta(Map.of(), Map.of(STORE, purchase(0))).orElseThrow());
  }

  @Test
  void theExpectedRestockDateComesFirstUntilItIsPast() {
    LocalDate told = WORK.plusDays(40);
    assertEquals(new Answer(told, EtaSource.MANUAL, null),
        eta(Map.of(), Map.of(STORE, restock(purchase(21), told))).orElseThrow());
    // today still counts
    assertEquals(new Answer(WORK, EtaSource.MANUAL, null),
        eta(Map.of(), Map.of(STORE, restock(purchase(null), WORK))).orElseThrow());
    // past: ignored, the lead time answers, or nothing does
    assertEquals(EtaSource.LEAD_TIME,
        eta(Map.of(), Map.of(STORE, restock(purchase(21), WORK.minusDays(1)))).orElseThrow().source());
    assertTrue(eta(Map.of(), Map.of(STORE, restock(purchase(null), WORK.minusDays(1)))).isEmpty());
  }

  @Test
  void aTransferFromASiteThatHasItTakesTheTrip() {
    Map<Long, Rule> rules = Map.of(STORE, transfer(WAREHOUSE, 2), WAREHOUSE, purchase(21));
    assertEquals(new Answer(WORK.plusDays(2), EtaSource.TRANSFER, WAREHOUSE),
        eta(Map.of(WAREHOUSE, TWO), rules).orElseThrow());
  }

  @Test
  void aTransferFromASiteShortToo() {
    Map<Long, Rule> rules = Map.of(STORE, transfer(WAREHOUSE, 2), WAREHOUSE, purchase(21));
    // the warehouse has 1 of the 2: it buys (21 days), then the trip (2)
    assertEquals(new Answer(WORK.plusDays(23), EtaSource.TRANSFER, WAREHOUSE),
        eta(Map.of(WAREHOUSE, BigDecimal.ONE), rules).orElseThrow());
    // the warehouse was told a date: that date, then the trip
    Map<Long, Rule> told = Map.of(STORE, transfer(WAREHOUSE, 2), WAREHOUSE, restock(purchase(21), WORK.plusDays(10)));
    assertEquals(new Answer(WORK.plusDays(12), EtaSource.TRANSFER, WAREHOUSE), eta(Map.of(), told).orElseThrow());
    // the warehouse doesn't know: nobody does
    assertTrue(eta(Map.of(), Map.of(STORE, transfer(WAREHOUSE, 2))).isEmpty());
    // no trip time: no date
    assertTrue(eta(Map.of(WAREHOUSE, TWO), Map.of(STORE, transfer(WAREHOUSE, null))).isEmpty());
  }

  @Test
  void aChainOfSitesAddsEachTrip() {
    Map<Long, Rule> rules = Map.of(STORE, transfer(WAREHOUSE, 2), WAREHOUSE, transfer(CENTRAL, 5),
        CENTRAL, purchase(30));
    assertEquals(new Answer(WORK.plusDays(7), EtaSource.TRANSFER, WAREHOUSE),
        eta(Map.of(CENTRAL, TWO), rules).orElseThrow());
    assertEquals(new Answer(WORK.plusDays(37), EtaSource.TRANSFER, WAREHOUSE), eta(Map.of(), rules).orElseThrow());
  }

  @Test
  void aStoredLoopEndsTheWalk() {
    Map<Long, Rule> rules = Map.of(STORE, transfer(WAREHOUSE, 2), WAREHOUSE, transfer(CENTRAL, 5),
        CENTRAL, transfer(STORE, 1));
    assertTrue(eta(Map.of(), rules).isEmpty());
  }
}
