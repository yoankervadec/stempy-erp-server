package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.Customer;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * One customer ledger entry applied to another (docs/ARCHITECTURE.md §33.6,
 * §33.15 step 7): a payment to the invoice it pays, a credit note to its
 * invoice, a refund to its credit note. {@code amount} is what it settled of
 * each, above zero. Undone (unapplied), the row stays, with when and by whom,
 * and both entries have their open amounts back. Read-only: written by
 * postings and by the apply and unapply actions.
 */
public final class CustomerLedgerApplication extends StandardEntity {

  public static final EntityDefinition<CustomerLedgerApplication> DEF = Entities.defineWithoutDelete(
      "customerLedgerApplication", "customer_ledger_applications", CustomerLedgerApplication::new);

  public static final Field<CustomerLedgerApplication, Long> CUSTOMER_ID = DEF.integer("customerId", "customer_id",
      a -> a.customerId, (a, v) -> a.customerId = v).readOnly();
  /** The entry applied: a payment, a credit. */
  public static final Field<CustomerLedgerApplication, Long> ENTRY_ID = DEF.integer("entryId", "entry_id",
      a -> a.entryId, (a, v) -> a.entryId = v).readOnly();
  /** The entry it settles. */
  public static final Field<CustomerLedgerApplication, Long> APPLIED_TO_ENTRY_ID = DEF.integer("appliedToEntryId",
      "applied_to_entry_id", a -> a.appliedToEntryId, (a, v) -> a.appliedToEntryId = v).readOnly();
  /** What it settled of each entry, above zero, in the base currency. */
  public static final Field<CustomerLedgerApplication, BigDecimal> AMOUNT = DEF.amount("amount", "amount",
      a -> a.amount, (a, v) -> a.amount = v).readOnly();
  public static final Field<CustomerLedgerApplication, LocalDate> APPLICATION_DATE = DEF.date("applicationDate",
      "application_date", a -> a.applicationDate, (a, v) -> a.applicationDate = v).readOnly();
  /** Null while it holds. */
  public static final Field<CustomerLedgerApplication, Instant> UNAPPLIED_AT = DEF.instant("unappliedAt",
      "unapplied_at", a -> a.unappliedAt, (a, v) -> a.unappliedAt = v).readOnly();
  public static final Field<CustomerLedgerApplication, Long> UNAPPLIED_BY = DEF.integer("unappliedBy",
      "unapplied_by", a -> a.unappliedBy, (a, v) -> a.unappliedBy = v).readOnly();

  public static final Relation<CustomerLedgerApplication, Customer> CUSTOMER_REL = DEF.manyToOne("customer",
      () -> Customer.DEF, "customer_id");
  public static final Relation<CustomerLedgerApplication, CustomerLedgerEntry> ENTRY_REL = DEF.manyToOne("entry",
      () -> CustomerLedgerEntry.DEF, "entry_id");
  public static final Relation<CustomerLedgerApplication, CustomerLedgerEntry> APPLIED_TO_REL = DEF.manyToOne(
      "appliedToEntry", () -> CustomerLedgerEntry.DEF, "applied_to_entry_id");

  /** UI hints (§23.4): newest first; amounts in the base currency. */
  static {
    AMOUNT.money().rounded();
    UNAPPLIED_BY.references(() -> User.DEF);
    DEF.listColumns(APPLICATION_DATE, CUSTOMER_ID, ENTRY_ID, APPLIED_TO_ENTRY_ID, AMOUNT, UNAPPLIED_AT)
        .defaultSort(SortKey.desc(APPLICATION_DATE), SortKey.desc(DEF.id()));
  }

  private Long customerId;
  private Long entryId;
  private Long appliedToEntryId;
  private BigDecimal amount;
  private LocalDate applicationDate;
  private Instant unappliedAt;
  private Long unappliedBy;
}
