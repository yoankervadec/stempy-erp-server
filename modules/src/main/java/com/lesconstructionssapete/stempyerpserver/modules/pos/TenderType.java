package com.lesconstructionssapete.stempyerpserver.modules.pos;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.gl.Account;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * How a customer pays (docs/ARCHITECTURE.md §33.5). A card brand is a CARD
 * tender type of its own. Left out on create, the flags follow the kind
 * (TenderTypeRules); a cash tender type posts to the register's till, any
 * other to its own account.
 */
public final class TenderType extends StandardEntity {

  public static final EntityDefinition<TenderType> DEF = Entities.define("tenderType", "tender_types",
      TenderType::new);

  public static final Field<TenderType, String> CODE = DEF.string("code", "code", t -> t.code,
      (t, v) -> t.code = v).required().unique().maxLength(20).pattern("[A-Z][A-Z0-9_-]{0,19}");
  public static final Field<TenderType, String> NAME = DEF.string("name", "name", t -> t.name,
      (t, v) -> t.name = v).required().maxLength(100);
  public static final Field<TenderType, TenderKind> KIND = DEF.enumeration("kind", "kind", TenderKind.class,
      t -> t.kind, (t, v) -> t.kind = v).required().immutable();
  /** A card's clearing account, undeposited cheques, a liability for gift cards and store credit; none for cash. */
  public static final Field<TenderType, Long> GL_ACCOUNT_ID = DEF.integer("glAccountId", "gl_account_id",
      t -> t.glAccountId, (t, v) -> t.glAccountId = v);
  /** Counted at a session's close, blind (§33.3). */
  public static final Field<TenderType, Boolean> IS_COUNTED = DEF.bool("isCounted", "is_counted",
      t -> t.isCounted, (t, v) -> t.isCounted = v);
  public static final Field<TenderType, Boolean> OPENS_DRAWER = DEF.bool("opensDrawer", "opens_drawer",
      t -> t.opensDrawer, (t, v) -> t.opensDrawer = v);
  /** Cash only. */
  public static final Field<TenderType, Boolean> GIVES_CHANGE = DEF.bool("givesChange", "gives_change",
      t -> t.givesChange, (t, v) -> t.givesChange = v);
  /** A refund may go back on it. */
  public static final Field<TenderType, Boolean> MAY_REFUND = DEF.bool("mayRefund", "may_refund",
      t -> t.mayRefund, (t, v) -> t.mayRefund = v);
  /** Its place among the payment buttons, lowest first. */
  public static final Field<TenderType, Long> SORT_ORDER = DEF.integer("sortOrder", "sort_order",
      t -> t.sortOrder, (t, v) -> t.sortOrder = v);
  public static final Field<TenderType, Boolean> IS_ENABLED = DEF.enabled(t -> t.isEnabled,
      (t, v) -> t.isEnabled = v);

  public static final Relation<TenderType, Account> GL_ACCOUNT_REL = DEF.manyToOne("glAccount", () -> Account.DEF,
      "gl_account_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    SORT_ORDER.defaultValue(0L);
    DEF.subtitleField(NAME).listColumns(CODE, NAME, KIND, GL_ACCOUNT_ID, IS_COUNTED, SORT_ORDER, IS_ENABLED)
        .defaultSort(SortKey.asc(SORT_ORDER), SortKey.asc(CODE));
  }

  private String code;
  private String name;
  private TenderKind kind;
  private Long glAccountId;
  private Boolean isCounted;
  private Boolean opensDrawer;
  private Boolean givesChange;
  private Boolean mayRefund;
  private Long sortOrder;
  private Boolean isEnabled;
}
