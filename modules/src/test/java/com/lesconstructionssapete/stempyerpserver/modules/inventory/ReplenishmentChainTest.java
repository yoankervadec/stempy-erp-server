package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

/** ReplenishmentChain (docs/ARCHITECTURE.md §30.13): transfers between sites never loop. */
class ReplenishmentChainTest {

  private static final long WH = 1, MTL = 2, QC = 3, LAVAL = 4;

  @Test
  void aChainEndingAtASiteThatBuysIsFine() {
    // MTL from WH, WH buys; QC from MTL
    assertFalse(ReplenishmentChain.loops(Map.of(MTL, WH), QC, MTL));
    assertFalse(ReplenishmentChain.loops(Map.of(), MTL, WH));
  }

  @Test
  void twoSitesReplenishingEachOtherLoop() {
    assertTrue(ReplenishmentChain.loops(Map.of(MTL, WH), WH, MTL));
  }

  @Test
  void aLongerLoopIsFoundToo() {
    // WH from LAVAL would close WH <- LAVAL <- QC <- MTL <- WH
    assertTrue(ReplenishmentChain.loops(Map.of(MTL, WH, QC, MTL, LAVAL, QC), WH, LAVAL));
  }

  @Test
  void theRowBeingSavedReplacesItsStoredVersion() {
    // QC was from MTL, MTL from QC can't be stored; changing QC to come from WH breaks the old link
    assertFalse(ReplenishmentChain.loops(Map.of(QC, MTL, MTL, WH), QC, WH));
    // MTL changed from WH to QC, while QC comes from MTL: a loop
    assertTrue(ReplenishmentChain.loops(Map.of(QC, MTL, MTL, WH), MTL, QC));
  }

  @Test
  void aStoredLoopNotThroughThisSiteEndsTheWalk() {
    // bad data (MTL and QC loop) must not hang the check of another site
    assertFalse(ReplenishmentChain.loops(Map.of(MTL, QC, QC, MTL), LAVAL, MTL));
  }
}
