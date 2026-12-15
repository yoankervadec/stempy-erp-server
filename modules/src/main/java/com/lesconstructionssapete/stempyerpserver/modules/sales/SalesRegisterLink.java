package com.lesconstructionssapete.stempyerpserver.modules.sales;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterLinkKind;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * What a sales register entry posted (docs/ARCHITECTURE.md §28.12): an
 * invoice or credit note, a GL entry, a customer ledger entry, a stored value
 * entry, by its id and number. No foreign key: the target may live in another
 * module.
 */
public final class SalesRegisterLink extends StandardEntity {

  public static final EntityDefinition<SalesRegisterLink> DEF = Entities.defineWithoutDelete("salesRegisterLink",
      "sales_register_links", SalesRegisterLink::new);

  public static final Field<SalesRegisterLink, Long> ENTRY_ID = DEF.integer("entryId", "entry_id", l -> l.entryId,
      (l, v) -> l.entryId = v).readOnly();
  public static final Field<SalesRegisterLink, Long> LINE_NO = DEF.integer("lineNo", "line_no", l -> l.lineNo,
      (l, v) -> l.lineNo = v).readOnly();
  public static final Field<SalesRegisterLink, RegisterLinkKind> KIND = DEF.enumeration("kind", "kind",
      RegisterLinkKind.class, l -> l.kind, (l, v) -> l.kind = v).readOnly();
  public static final Field<SalesRegisterLink, Long> TARGET_ID = DEF.integer("targetId", "target_id",
      l -> l.targetId, (l, v) -> l.targetId = v).readOnly();
  public static final Field<SalesRegisterLink, String> TARGET_NO = DEF.string("targetNo", "target_no",
      l -> l.targetNo, (l, v) -> l.targetNo = v).readOnly().maxLength(50);

  public static final Relation<SalesRegisterLink, SalesRegisterEntry> ENTRY_REL = DEF.manyToOne("entry",
      () -> SalesRegisterEntry.DEF, "entry_id");

  static {
    DEF.titleField(TARGET_NO).listColumns(LINE_NO, KIND, TARGET_NO).defaultSort(SortKey.asc(LINE_NO));
  }

  private Long entryId;
  private Long lineNo;
  private RegisterLinkKind kind;
  private Long targetId;
  private String targetNo;
}
