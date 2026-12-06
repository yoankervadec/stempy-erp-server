package com.lesconstructionssapete.stempyerpserver.platform.db;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Objects;

/**
 * JDBC TIMESTAMP <-> Instant, always through UTC, so values never depend on
 * the JVM or MySQL session time zone. The one place this conversion lives:
 * FieldType.INSTANT and Jdbc both use it.
 *
 * Also the clock everything that writes a DATETIME reads: whole seconds, what
 * the column stores (MySQL rounds otherwise), so a time computed equals the
 * time read back.
 */
public final class Timestamps {

  private Timestamps() {
  }

  /** {@code clock} ticking in whole seconds, what a DATETIME column stores. */
  public static Clock wholeSeconds(Clock clock) {
    return Clock.tick(Objects.requireNonNull(clock, "clock"), Duration.ofSeconds(1));
  }

  public static void bind(PreparedStatement ps, int index, Instant value) throws SQLException {
    ps.setObject(index, value == null ? null : OffsetDateTime.ofInstant(value, ZoneOffset.UTC));
  }

  public static Instant read(ResultSet rs, String column) throws SQLException {
    OffsetDateTime v = rs.getObject(column, OffsetDateTime.class);
    return v == null ? null : v.toInstant();
  }
}
