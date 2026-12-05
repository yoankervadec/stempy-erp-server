package com.lesconstructionssapete.stempyerpserver.shared;

import java.time.ZoneId;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Time zones a company or a user may choose (docs/ARCHITECTURE.md §23.15
 * C13): IANA region ids the JDK knows ("America/Toronto", "Europe/Paris"),
 * so daylight saving time follows the region, plus "UTC". Not a fixed offset
 * ("-05:00", "Etc/GMT+5") or a legacy id ("EST5EDT", "SystemV/EST5"), which
 * don't follow a region's rules.
 */
public final class TimeZones {

  /** The zone of a company created before it chose one: Quebec's. */
  public static final String DEFAULT = "America/Toronto";

  private static final Set<String> REGIONS = ZoneId.getAvailableZoneIds().stream()
      .filter(id -> id.equals("UTC") || id.contains("/") && !id.startsWith("Etc/") && !id.startsWith("SystemV/"))
      .collect(Collectors.toUnmodifiableSet());

  private TimeZones() {
  }

  /** Whether {@code id} is a region id, spelled exactly as the JDK knows it. */
  public static boolean isRegion(String id) {
    return id != null && REGIONS.contains(id);
  }
}
