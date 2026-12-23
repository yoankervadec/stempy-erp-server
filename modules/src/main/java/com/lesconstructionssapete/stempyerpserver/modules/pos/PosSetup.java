package com.lesconstructionssapete.stempyerpserver.modules.pos;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.gl.Account;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A company's POS setup (docs/ARCHITECTURE.md §33.2, §33.13): the accounts
 * the POS posts to beyond the tenders' (tender types) and the tills'
 * (registers). One live row per company (PosSetupRules). Every account may
 * stay empty while the books are set up: what posts names what is missing.
 */
public final class PosSetup extends StandardEntity {

  public static final EntityDefinition<PosSetup> DEF = Entities.define("posSetup", "pos_setup", PosSetup::new);

  /** Where counted cash goes at a session's close (§33.3). */
  public static final Field<PosSetup, Long> SAFE_ACCOUNT_ID = DEF.integer("safeAccountId", "safe_account_id",
      s -> s.safeAccountId, (s, v) -> s.safeAccountId = v);
  /** A session's counted less expected (§33.3). */
  public static final Field<PosSetup, Long> OVER_SHORT_ACCOUNT_ID = DEF.integer("overShortAccountId",
      "over_short_account_id", s -> s.overShortAccountId, (s, v) -> s.overShortAccountId = v);
  /** Cash rounded to $0.05 (§33.1). */
  public static final Field<PosSetup, Long> ROUNDING_ACCOUNT_ID = DEF.integer("roundingAccountId",
      "rounding_account_id", s -> s.roundingAccountId, (s, v) -> s.roundingAccountId = v);
  /** Payments on orders and layaways, a liability until invoiced (§33.6). */
  public static final Field<PosSetup, Long> DEPOSITS_ACCOUNT_ID = DEF.integer("depositsAccountId",
      "deposits_account_id", s -> s.depositsAccountId, (s, v) -> s.depositsAccountId = v);

  /**
   * A customer order changed (cancelled, its deposits given back) at any
   * store: true, the default; false, only at the store that took it
   * (§33.15 step 9f1).
   */
  public static final Field<PosSetup, Boolean> ORDER_CHANGES_ANY_STORE = DEF.bool("orderChangesAnyStore",
      "order_changes_any_store", s -> s.orderChangesAnyStore, (s, v) -> s.orderChangesAnyStore = v);

  static {
    ORDER_CHANGES_ANY_STORE.defaultValue(Boolean.TRUE);
  }

  public static final Relation<PosSetup, Account> SAFE_ACCOUNT_REL = DEF.manyToOne("safeAccount",
      () -> Account.DEF, "safe_account_id");
  public static final Relation<PosSetup, Account> OVER_SHORT_ACCOUNT_REL = DEF.manyToOne("overShortAccount",
      () -> Account.DEF, "over_short_account_id");
  public static final Relation<PosSetup, Account> ROUNDING_ACCOUNT_REL = DEF.manyToOne("roundingAccount",
      () -> Account.DEF, "rounding_account_id");
  public static final Relation<PosSetup, Account> DEPOSITS_ACCOUNT_REL = DEF.manyToOne("depositsAccount",
      () -> Account.DEF, "deposits_account_id");

  private Long safeAccountId;
  private Long overShortAccountId;
  private Long roundingAccountId;
  private Long depositsAccountId;
  private Boolean orderChangesAnyStore;
}
