package com.lesconstructionssapete.stempyerpserver.modules.sales;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.gl.Account;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Location;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A company's sales posting setup (docs/ARCHITECTURE.md §28.6): the GL
 * accounts its invoices post to, with revenue overrides per product category
 * as its lines (categoryAccounts). One live row per company. Every account may
 * stay empty while the books are set up: posting names what is missing.
 */
public final class SalesSetup extends StandardEntity {

  /** The default payment terms without a setup, and a new setup's. */
  public static final int DEFAULT_DAYS = 30;

  public static final EntityDefinition<SalesSetup> DEF = Entities.define("salesSetup", "sales_setup",
      SalesSetup::new);

  public static final Field<SalesSetup, Long> RECEIVABLES_ACCOUNT_ID = DEF.integer("receivablesAccountId",
      "receivables_account_id", s -> s.receivablesAccountId, (s, v) -> s.receivablesAccountId = v);
  public static final Field<SalesSetup, Long> REVENUE_ACCOUNT_ID = DEF.integer("revenueAccountId",
      "revenue_account_id", s -> s.revenueAccountId, (s, v) -> s.revenueAccountId = v);
  public static final Field<SalesSetup, Long> GST_ACCOUNT_ID = DEF.integer("gstAccountId", "gst_account_id",
      s -> s.gstAccountId, (s, v) -> s.gstAccountId = v);
  public static final Field<SalesSetup, Long> HST_ACCOUNT_ID = DEF.integer("hstAccountId", "hst_account_id",
      s -> s.hstAccountId, (s, v) -> s.hstAccountId = v);
  public static final Field<SalesSetup, Long> QST_ACCOUNT_ID = DEF.integer("qstAccountId", "qst_account_id",
      s -> s.qstAccountId, (s, v) -> s.qstAccountId = v);
  public static final Field<SalesSetup, Long> PST_ACCOUNT_ID = DEF.integer("pstAccountId", "pst_account_id",
      s -> s.pstAccountId, (s, v) -> s.pstAccountId = v);

  /** Where a new invoice's stock leaves from (§30.8): an enabled, sellable location. Optional. */
  public static final Field<SalesSetup, Long> DEFAULT_LOCATION_ID = DEF.integer("defaultLocationId",
      "default_location_id", s -> s.defaultLocationId, (s, v) -> s.defaultLocationId = v);

  /** A customer's payment terms when they have none of their own (§33.15 step 7): net days. */
  public static final Field<SalesSetup, Long> DEFAULT_PAYMENT_DAYS = DEF.integer("defaultPaymentDays",
      "default_payment_days", s -> s.defaultPaymentDays, (s, v) -> s.defaultPaymentDays = v)
      .min("0").max("365");

  static {
    DEFAULT_PAYMENT_DAYS.defaultValue((long) DEFAULT_DAYS);
  }

  public static final Relation<SalesSetup, Account> RECEIVABLES_ACCOUNT_REL = DEF.manyToOne("receivablesAccount",
      () -> Account.DEF, "receivables_account_id");
  public static final Relation<SalesSetup, Account> REVENUE_ACCOUNT_REL = DEF.manyToOne("revenueAccount",
      () -> Account.DEF, "revenue_account_id");
  public static final Relation<SalesSetup, Account> GST_ACCOUNT_REL = DEF.manyToOne("gstAccount", () -> Account.DEF,
      "gst_account_id");
  public static final Relation<SalesSetup, Account> HST_ACCOUNT_REL = DEF.manyToOne("hstAccount", () -> Account.DEF,
      "hst_account_id");
  public static final Relation<SalesSetup, Account> QST_ACCOUNT_REL = DEF.manyToOne("qstAccount", () -> Account.DEF,
      "qst_account_id");
  public static final Relation<SalesSetup, Account> PST_ACCOUNT_REL = DEF.manyToOne("pstAccount", () -> Account.DEF,
      "pst_account_id");

  public static final Relation<SalesSetup, Location> DEFAULT_LOCATION_REL = DEF.manyToOne("defaultLocation",
      () -> Location.DEF, "default_location_id");

  /** Revenue accounts per product category. */
  public static final Relation<SalesSetup, SalesCategoryAccount> CATEGORY_ACCOUNTS_REL = DEF.oneToMany(
      "categoryAccounts", () -> SalesCategoryAccount.DEF, "setup_id");

  private Long receivablesAccountId;
  private Long revenueAccountId;
  private Long gstAccountId;
  private Long hstAccountId;
  private Long qstAccountId;
  private Long pstAccountId;
  private Long defaultLocationId;
  private Long defaultPaymentDays;
}
