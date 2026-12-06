package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.time.Instant;
import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A price change's header (docs/ARCHITECTURE.md §32.4): new regular prices
 * that take effect on one date. A draft until approved; the number, the
 * approval, the application and a cancellation are set by their actions.
 */
public final class PriceChange extends StandardEntity {

  public static final EntityDefinition<PriceChange> DEF = Entities.define("priceChange", "price_changes",
      PriceChange::new);

  public static final Field<PriceChange, String> CHANGE_NO = DEF.string("changeNo", "change_no",
      c -> c.changeNo, (c, v) -> c.changeNo = v).readOnly().unique().maxLength(50);
  public static final Field<PriceChange, PriceChangeStatus> STATUS = DEF.enumeration("status", "status",
      PriceChangeStatus.class, c -> c.status, (c, v) -> c.status = v).readOnly();
  public static final Field<PriceChange, LocalDate> EFFECTIVE_DATE = DEF.date("effectiveDate", "effective_date",
      c -> c.effectiveDate, (c, v) -> c.effectiveDate = v).required();
  public static final Field<PriceChange, String> DESCRIPTION = DEF.string("description", "description",
      c -> c.description, (c, v) -> c.description = v).maxLength(255);
  public static final Field<PriceChange, Instant> APPROVED_AT = DEF.instant("approvedAt", "approved_at",
      c -> c.approvedAt, (c, v) -> c.approvedAt = v).readOnly();
  public static final Field<PriceChange, Long> APPROVED_BY = DEF.integer("approvedBy", "approved_by",
      c -> c.approvedBy, (c, v) -> c.approvedBy = v).readOnly();
  public static final Field<PriceChange, Instant> APPLIED_AT = DEF.instant("appliedAt", "applied_at",
      c -> c.appliedAt, (c, v) -> c.appliedAt = v).readOnly();
  public static final Field<PriceChange, Instant> CANCELLED_AT = DEF.instant("cancelledAt", "cancelled_at",
      c -> c.cancelledAt, (c, v) -> c.cancelledAt = v).readOnly();
  public static final Field<PriceChange, Long> CANCELLED_BY = DEF.integer("cancelledBy", "cancelled_by",
      c -> c.cancelledBy, (c, v) -> c.cancelledBy = v).readOnly();

  public static final Relation<PriceChange, PriceChangeLine> LINES_REL = DEF.oneToMany("lines",
      () -> PriceChangeLine.DEF, "change_id");

  static {
    STATUS.defaultValue(PriceChangeStatus.DRAFT);
    APPROVED_BY.references(() -> User.DEF);
    CANCELLED_BY.references(() -> User.DEF);
    DEF.subtitleField(DESCRIPTION)
        .listColumns(CHANGE_NO, STATUS, EFFECTIVE_DATE, DESCRIPTION)
        .defaultSort(SortKey.desc(EFFECTIVE_DATE), SortKey.desc(DEF.id()));
  }

  private String changeNo;
  private PriceChangeStatus status;
  private LocalDate effectiveDate;
  private String description;
  private Instant approvedAt;
  private Long approvedBy;
  private Instant appliedAt;
  private Instant cancelledAt;
  private Long cancelledBy;
}
