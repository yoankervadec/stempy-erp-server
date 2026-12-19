package com.lesconstructionssapete.stempyerpserver.platform.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

class PermissionPatternsTest {

  private static final List<String> DECLARED = List.of(
      "gl.account.read", "gl.account.manage", "gl.journal.read", "gl.journal.post",
      "masterdata.product.read", "masterdata.product.update", "masterdata.product.field.cost.read",
      "inventory.setup.read", "inventory.setup.update", "inventory.journal.read", "inventory.journal.post");

  @Test
  void oneStarIsOneSegment() {
    assertTrue(PermissionPatterns.matches("gl.*.read", "gl.account.read"));
    assertFalse(PermissionPatterns.matches("gl.*.read", "gl.account.manage"));
    assertFalse(PermissionPatterns.matches("*.*.read", "masterdata.product.field.cost.read"));
    assertFalse(PermissionPatterns.matches("gl.*", "gl.account.read"));
  }

  @Test
  void twoStarsAtTheEndAreOneSegmentOrMore() {
    assertTrue(PermissionPatterns.matches("masterdata.**", "masterdata.product.field.cost.read"));
    assertTrue(PermissionPatterns.matches("masterdata.product.**", "masterdata.product.read"));
    assertFalse(PermissionPatterns.matches("masterdata.product.read.**", "masterdata.product.read"));
    assertThrows(IllegalArgumentException.class, () -> PermissionPatterns.matches("**.read", "gl.account.read"));
  }

  @Test
  void aPlainNameMatchesOnlyItself() {
    assertTrue(PermissionPatterns.matches("gl.account.read", "gl.account.read"));
    assertFalse(PermissionPatterns.matches("gl.account", "gl.account.read"));
    assertFalse(PermissionPatterns.isPattern("gl.account.read"));
    assertTrue(PermissionPatterns.isPattern("gl.*.read"));
    assertTrue(PermissionPatterns.isPattern("!gl.account.read"));
  }

  @Test
  void exclusionsWinWhateverTheirPlaceAndTheOrderIsTheDeclarations() {
    var e = PermissionPatterns.expand(List.of("!inventory.setup.*", "inventory.**", "gl.account.read"), DECLARED);
    assertEquals(List.of("gl.account.read", "inventory.journal.read", "inventory.journal.post"),
        List.copyOf(e.names()));
    assertEquals(List.of(), e.unmatched());
  }

  @Test
  void entriesMatchingNothingAreReported() {
    var e = PermissionPatterns.expand(List.of("*.*.read", "nope.*.read", "gl.acount.read", "!sales.**"), DECLARED);
    assertEquals(Set.of("gl.account.read", "gl.journal.read", "masterdata.product.read", "inventory.setup.read",
        "inventory.journal.read"), e.names());
    assertEquals(List.of("nope.*.read", "gl.acount.read", "!sales.**"), e.unmatched());
  }
}
