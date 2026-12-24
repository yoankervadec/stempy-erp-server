package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.gl.Account;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.ReasonKind;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * Why a discount was given, a price changed at the counter, a return taken...
 * (reason_codes, docs/ARCHITECTURE.md §32.5). Documents keep the code, as
 * they keep a tax category's: a code is never renamed, and a disabled one is
 * refused on new values but stays on what was saved with it.
 */
public final class ReasonCode extends StandardEntity {

  /** Upper-case letters, digits and '_', starting with a letter or digit: DAMAGED, PRICE_MATCH. */
  static final String CODE_PATTERN = "[A-Z0-9][A-Z0-9_]{0,19}";

  public static final EntityDefinition<ReasonCode> DEF = Entities.define("reasonCode", "reason_codes",
      ReasonCode::new);

  public static final Field<ReasonCode, String> CODE = DEF.string("code", "code", r -> r.code,
      (r, v) -> r.code = v).required().unique().immutable().maxLength(20).pattern(CODE_PATTERN);
  public static final Field<ReasonCode, String> NAME = DEF.string("name", "name", r -> r.name,
      (r, v) -> r.name = v).required().maxLength(255);
  public static final Field<ReasonCode, ReasonKind> KIND = DEF.enumeration("kind", "kind", ReasonKind.class,
      r -> r.kind, (r, v) -> r.kind = v).required();
  /** What a PAID_IN or PAID_OUT movement posts to (§33.15 step 9h); null: the till refuses the reason until it is set. */
  public static final Field<ReasonCode, Long> GL_ACCOUNT_ID = DEF.integer("glAccountId", "gl_account_id",
      r -> r.glAccountId, (r, v) -> r.glAccountId = v);
  public static final Field<ReasonCode, Boolean> IS_ENABLED = DEF.enabled(r -> r.isEnabled, (r, v) -> r.isEnabled = v);

  public static final Relation<ReasonCode, Account> GL_ACCOUNT_REL = DEF.manyToOne("glAccount", () -> Account.DEF,
      "gl_account_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    DEF.subtitleField(NAME).listColumns(CODE, NAME, KIND, GL_ACCOUNT_ID, IS_ENABLED)
        .defaultSort(SortKey.asc(KIND), SortKey.asc(CODE));
  }

  private String code;
  private String name;
  private ReasonKind kind;
  private Long glAccountId;
  private Boolean isEnabled;
}
