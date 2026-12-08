package com.lesconstructionssapete.stempyerpserver.modules.system.numbering;

import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;

/**
 * A counter of a number series (number_series_counters, docs/ARCHITECTURE.md
 * §21.7), read only: created and moved by the numbering engine
 * (platform.numbering) and by the series' setNext action. Listed on its
 * series' page, and on its own with the generic QUERY.
 */
public final class NumberSeriesCounter {

  public static final EntityDefinition<NumberSeriesCounter> DEF = EntityDefinition.of("numberSeriesCounter",
      "number_series_counters", NumberSeriesCounter::new);

  public static final Field<NumberSeriesCounter, Long> ID = DEF.id("id", c -> c.id, (c, v) -> c.id = v);
  public static final Field<NumberSeriesCounter, Long> COMPANY_ID = DEF.companyId(c -> c.companyId,
      (c, v) -> c.companyId = v);
  public static final Field<NumberSeriesCounter, Long> SERIES_ID = DEF.integer("seriesId", "series_id",
      c -> c.seriesId, (c, v) -> c.seriesId = v).readOnly().references(() -> NumberSeries.DEF);
  /** {@code STORE_NO=012;TERMINAL_NO=03}, or "" for a pattern without parameters. */
  public static final Field<NumberSeriesCounter, String> SCOPE = DEF.string("scope", "scope", c -> c.scope,
      (c, v) -> c.scope = v).readOnly();
  /** The last number issued; the series' start value - 1 before the first. */
  public static final Field<NumberSeriesCounter, Long> LAST_NUMBER = DEF.integer("lastNumber", "last_number",
      c -> c.lastNumber, (c, v) -> c.lastNumber = v).readOnly();
  public static final Field<NumberSeriesCounter, Instant> UPDATED_AT = DEF.instant("updatedAt", "updated_at",
      c -> c.updatedAt, (c, v) -> c.updatedAt = v).readOnly();

  public static final Relation<NumberSeriesCounter, NumberSeries> SERIES_REL = DEF.manyToOne("series",
      () -> NumberSeries.DEF, "series_id");

  static {
    DEF.titleField(SCOPE).listColumns(SERIES_ID, SCOPE, LAST_NUMBER, UPDATED_AT)
        .defaultSort(SortKey.asc(SERIES_ID), SortKey.asc(SCOPE));
  }

  private Long id;
  private Long companyId;
  private Long seriesId;
  private String scope;
  private Long lastNumber;
  private Instant updatedAt;
}
