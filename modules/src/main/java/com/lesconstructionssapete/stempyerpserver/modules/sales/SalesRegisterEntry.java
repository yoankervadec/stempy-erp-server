package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Site;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.Customer;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterSourceType;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A sales register entry (docs/ARCHITECTURE.md §28.12): one completed POS
 * transaction, sales order posted outside the POS, or back-office invoice or
 * credit note, as the customer sees it, with what it posted (its links).
 * Written with what it records, never changed: a correction is a new entry.
 * Amounts in the base currency, converted as the GL entry was, signed as the
 * sale (a credit note's below zero).
 */
public final class SalesRegisterEntry extends StandardEntity {

  public static final EntityDefinition<SalesRegisterEntry> DEF = Entities.defineWithoutDelete(
      "salesRegisterEntry", "sales_register_entries", SalesRegisterEntry::new);

  public static final Field<SalesRegisterEntry, LocalDate> ENTRY_DATE = DEF.date("entryDate", "entry_date",
      e -> e.entryDate, (e, v) -> e.entryDate = v).readOnly();
  public static final Field<SalesRegisterEntry, RegisterSourceType> SOURCE_TYPE = DEF.enumeration("sourceType",
      "source_type", RegisterSourceType.class, e -> e.sourceType, (e, v) -> e.sourceType = v).readOnly();
  /** The POS transaction's, sales order's or invoice's id: no foreign key, it may live in another module. */
  public static final Field<SalesRegisterEntry, Long> SOURCE_ID = DEF.integer("sourceId", "source_id",
      e -> e.sourceId, (e, v) -> e.sourceId = v).readOnly();
  /** The receipt number, the order's or the invoice's. */
  public static final Field<SalesRegisterEntry, String> SOURCE_NO = DEF.string("sourceNo", "source_no",
      e -> e.sourceNo, (e, v) -> e.sourceNo = v).readOnly().maxLength(50);
  public static final Field<SalesRegisterEntry, Long> CUSTOMER_ID = DEF.integer("customerId", "customer_id",
      e -> e.customerId, (e, v) -> e.customerId = v).readOnly();
  /** The customer order it belongs to, when there is one (§33.8): its id and number, no foreign key. */
  public static final Field<SalesRegisterEntry, Long> CUSTOMER_ORDER_ID = DEF.integer("customerOrderId",
      "customer_order_id", e -> e.customerOrderId, (e, v) -> e.customerOrderId = v).readOnly();
  public static final Field<SalesRegisterEntry, String> CUSTOMER_ORDER_NO = DEF.string("customerOrderNo",
      "customer_order_no", e -> e.customerOrderNo, (e, v) -> e.customerOrderNo = v).readOnly().maxLength(50);
  /** Where the sale was made: the store's site, else the location's; none for a sale that moved no stock. */
  public static final Field<SalesRegisterEntry, Long> SITE_ID = DEF.integer("siteId", "site_id", e -> e.siteId,
      (e, v) -> e.siteId = v).readOnly();
  /** Who made the sale: the user who posted it. */
  public static final Field<SalesRegisterEntry, Long> STAFF_ID = DEF.integer("staffId", "staff_id",
      e -> e.staffId, (e, v) -> e.staffId = v).readOnly();
  /** The lines before discounts. */
  public static final Field<SalesRegisterEntry, BigDecimal> GROSS_AMOUNT = DEF.amount("grossAmount", "gross_amount",
      e -> e.grossAmount, (e, v) -> e.grossAmount = v).readOnly();
  /** The lines' and the document's discounts. */
  public static final Field<SalesRegisterEntry, BigDecimal> DISCOUNT_AMOUNT = DEF.amount("discountAmount",
      "discount_amount", e -> e.discountAmount, (e, v) -> e.discountAmount = v).readOnly();
  /** Before tax: the revenue. */
  public static final Field<SalesRegisterEntry, BigDecimal> NET_AMOUNT = DEF.amount("netAmount", "net_amount",
      e -> e.netAmount, (e, v) -> e.netAmount = v).readOnly();
  public static final Field<SalesRegisterEntry, BigDecimal> TAX_AMOUNT = DEF.amount("taxAmount", "tax_amount",
      e -> e.taxAmount, (e, v) -> e.taxAmount = v).readOnly();
  public static final Field<SalesRegisterEntry, BigDecimal> TOTAL = DEF.amount("total", "total", e -> e.total,
      (e, v) -> e.total = v).readOnly();
  public static final Field<SalesRegisterEntry, BigDecimal> DEPOSIT_TAKEN = DEF.amount("depositTaken",
      "deposit_taken", e -> e.depositTaken, (e, v) -> e.depositTaken = v).readOnly();
  public static final Field<SalesRegisterEntry, BigDecimal> DEPOSIT_APPLIED = DEF.amount("depositApplied",
      "deposit_applied", e -> e.depositApplied, (e, v) -> e.depositApplied = v).readOnly();
  /** The tenders taken less those refunded. */
  public static final Field<SalesRegisterEntry, BigDecimal> PAID_AMOUNT = DEF.amount("paidAmount", "paid_amount",
      e -> e.paidAmount, (e, v) -> e.paidAmount = v).readOnly();
  public static final Field<SalesRegisterEntry, BigDecimal> CHANGE_GIVEN = DEF.amount("changeGiven",
      "change_given", e -> e.changeGiven, (e, v) -> e.changeGiven = v).readOnly();
  public static final Field<SalesRegisterEntry, BigDecimal> CASH_ROUNDING = DEF.amount("cashRounding",
      "cash_rounding", e -> e.cashRounding, (e, v) -> e.cashRounding = v).readOnly();
  /** Left owing (§33.6): a back-office invoice's whole total. */
  public static final Field<SalesRegisterEntry, BigDecimal> ON_ACCOUNT = DEF.amount("onAccount", "on_account",
      e -> e.onAccount, (e, v) -> e.onAccount = v).readOnly();

  public static final Relation<SalesRegisterEntry, Customer> CUSTOMER_REL = DEF.manyToOne("customer",
      () -> Customer.DEF, "customer_id");
  public static final Relation<SalesRegisterEntry, Site> SITE_REL = DEF.manyToOne("site", () -> Site.DEF,
      "site_id");
  public static final Relation<SalesRegisterEntry, SalesRegisterLink> LINKS_REL = DEF.oneToMany("links",
      () -> SalesRegisterLink.DEF, "entry_id");

  /** UI hints (§23.4): newest first; amounts in the base currency. */
  static {
    for (Field<SalesRegisterEntry, BigDecimal> f : List.of(GROSS_AMOUNT, DISCOUNT_AMOUNT, NET_AMOUNT, TAX_AMOUNT,
        TOTAL, DEPOSIT_TAKEN, DEPOSIT_APPLIED, PAID_AMOUNT, CHANGE_GIVEN, CASH_ROUNDING, ON_ACCOUNT)) {
      f.money().rounded();
    }
    STAFF_ID.references(() -> User.DEF);
    DEF.titleField(SOURCE_NO)
        .listColumns(ENTRY_DATE, SOURCE_TYPE, SOURCE_NO, CUSTOMER_ID, SITE_ID, NET_AMOUNT, TAX_AMOUNT, TOTAL,
            PAID_AMOUNT, ON_ACCOUNT)
        .defaultSort(SortKey.desc(ENTRY_DATE));
  }

  private LocalDate entryDate;
  private RegisterSourceType sourceType;
  private Long sourceId;
  private String sourceNo;
  private Long customerId;
  private Long customerOrderId;
  private String customerOrderNo;
  private Long siteId;
  private Long staffId;
  private BigDecimal grossAmount;
  private BigDecimal discountAmount;
  private BigDecimal netAmount;
  private BigDecimal taxAmount;
  private BigDecimal total;
  private BigDecimal depositTaken;
  private BigDecimal depositApplied;
  private BigDecimal paidAmount;
  private BigDecimal changeGiven;
  private BigDecimal cashRounding;
  private BigDecimal onAccount;
}
