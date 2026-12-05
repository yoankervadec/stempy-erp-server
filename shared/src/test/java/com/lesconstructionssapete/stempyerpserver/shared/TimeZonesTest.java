package com.lesconstructionssapete.stempyerpserver.shared;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** The time zones a company or a user may choose (docs/ARCHITECTURE.md §23.15 C13). */
class TimeZonesTest {

  @Test
  void regionsAndUtcAreAccepted() {
    assertTrue(TimeZones.isRegion(TimeZones.DEFAULT));
    assertTrue(TimeZones.isRegion("America/Vancouver"));
    assertTrue(TimeZones.isRegion("Europe/Paris"));
    assertTrue(TimeZones.isRegion("UTC"));
  }

  @Test
  void offsetsLegacyIdsAndMisspellingsAreNot() {
    for (String id : new String[] { null, "", "-05:00", "UTC-5", "GMT-5", "Etc/GMT+5", "EST", "EST5EDT",
        "SystemV/EST5", "america/toronto", "America/Nowhere", " America/Toronto" }) {
      assertFalse(TimeZones.isRegion(id), id);
    }
  }
}
