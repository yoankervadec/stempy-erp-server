package com.lesconstructionssapete.stempyerpserver.modules.sales;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.gl.Account;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * How a customer pays in the back office (docs/ARCHITECTURE.md §33.15 step
 * 7): a cheque, a transfer... A payment debits its method's account
 * (undeposited cheques, the bank) and credits receivables. The till's tenders
 * are the POS's own (§33.5).
 */
public final class PaymentMethod extends StandardEntity {

  public static final EntityDefinition<PaymentMethod> DEF = Entities.define("paymentMethod", "payment_methods",
      PaymentMethod::new);

  public static final Field<PaymentMethod, String> CODE = DEF.string("code", "code", m -> m.code,
      (m, v) -> m.code = v).required().unique().maxLength(20).pattern("[A-Z][A-Z0-9_-]{0,19}");
  public static final Field<PaymentMethod, String> NAME = DEF.string("name", "name", m -> m.name,
      (m, v) -> m.name = v).required().maxLength(100);
  /** What a payment by this method debits: undeposited cheques, the bank. */
  public static final Field<PaymentMethod, Long> GL_ACCOUNT_ID = DEF.integer("glAccountId", "gl_account_id",
      m -> m.glAccountId, (m, v) -> m.glAccountId = v).required();
  /** Its place in the pickers, lowest first. */
  public static final Field<PaymentMethod, Long> SORT_ORDER = DEF.integer("sortOrder", "sort_order",
      m -> m.sortOrder, (m, v) -> m.sortOrder = v);
  public static final Field<PaymentMethod, Boolean> IS_ENABLED = DEF.enabled(m -> m.isEnabled,
      (m, v) -> m.isEnabled = v);

  public static final Relation<PaymentMethod, Account> GL_ACCOUNT_REL = DEF.manyToOne("glAccount",
      () -> Account.DEF, "gl_account_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    SORT_ORDER.defaultValue(0L);
    DEF.subtitleField(NAME).listColumns(CODE, NAME, GL_ACCOUNT_ID, SORT_ORDER, IS_ENABLED)
        .defaultSort(SortKey.asc(SORT_ORDER), SortKey.asc(CODE));
  }

  private String code;
  private String name;
  private Long glAccountId;
  private Long sortOrder;
  private Boolean isEnabled;
}
