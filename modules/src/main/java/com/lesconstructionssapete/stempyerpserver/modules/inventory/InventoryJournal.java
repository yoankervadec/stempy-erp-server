package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.gl.JournalEntry;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * An inventory journal's header (docs/ARCHITECTURE.md §30.8): opening
 * balances and corrections, a draft until posted. The posting fields are set
 * by the post action.
 */
public final class InventoryJournal extends StandardEntity {

  public static final EntityDefinition<InventoryJournal> DEF = Entities.define("inventoryJournal",
      "inventory_journals", InventoryJournal::new);

  public static final Field<InventoryJournal, String> JOURNAL_NO = DEF.string("journalNo", "journal_no",
      j -> j.journalNo, (j, v) -> j.journalNo = v).readOnly().unique().maxLength(50);
  public static final Field<InventoryJournal, JournalStatus> STATUS = DEF.enumeration("status", "status",
      JournalStatus.class, j -> j.status, (j, v) -> j.status = v).readOnly();
  public static final Field<InventoryJournal, LocalDate> POSTING_DATE = DEF.date("postingDate", "posting_date",
      j -> j.postingDate, (j, v) -> j.postingDate = v).required();
  public static final Field<InventoryJournal, String> DESCRIPTION = DEF.string("description", "description",
      j -> j.description, (j, v) -> j.description = v).maxLength(255);
  public static final Field<InventoryJournal, BigDecimal> TOTAL_VALUE = DEF.decimal("totalValue", "total_value",
      j -> j.totalValue, (j, v) -> j.totalValue = v).readOnly();
  public static final Field<InventoryJournal, Instant> POSTED_AT = DEF.instant("postedAt", "posted_at",
      j -> j.postedAt, (j, v) -> j.postedAt = v).readOnly();
  public static final Field<InventoryJournal, Long> POSTED_BY = DEF.integer("postedBy", "posted_by",
      j -> j.postedBy, (j, v) -> j.postedBy = v).readOnly();
  public static final Field<InventoryJournal, Long> JOURNAL_ENTRY_ID = DEF.integer("journalEntryId",
      "journal_entry_id", j -> j.journalEntryId, (j, v) -> j.journalEntryId = v).readOnly();

  public static final Relation<InventoryJournal, InventoryJournalLine> LINES_REL = DEF.oneToMany("lines",
      () -> InventoryJournalLine.DEF, "journal_id");

  static {
    TOTAL_VALUE.money().rounded();
    STATUS.defaultValue(JournalStatus.DRAFT);
    POSTED_BY.references(() -> User.DEF);
    JOURNAL_ENTRY_ID.references(() -> JournalEntry.DEF);
    DEF.subtitleField(DESCRIPTION)
        .listColumns(JOURNAL_NO, STATUS, POSTING_DATE, DESCRIPTION, TOTAL_VALUE)
        .defaultSort(SortKey.desc(POSTING_DATE));
  }

  private String journalNo;
  private JournalStatus status;
  private LocalDate postingDate;
  private String description;
  private BigDecimal totalValue;
  private Instant postedAt;
  private Long postedBy;
  private Long journalEntryId;
}
