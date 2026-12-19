package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.Customer;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterSourceType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A customer ledger entry (docs/ARCHITECTURE.md §33.6), the minimal
 * receivables: what a customer owes, entry by entry. Every sales posting
 * writes its invoice or credit note; a POS payment its payment, applied to
 * the invoice it paid. Amounts in the company's base currency, as the GL
 * entry has them, signed: owed above zero. Read-only; only the open amount
 * changes, when another entry is applied to it.
 */
public final class CustomerLedgerEntry extends StandardEntity {

  public static final EntityDefinition<CustomerLedgerEntry> DEF = Entities.defineWithoutDelete(
      "customerLedgerEntry", "customer_ledger_entries", CustomerLedgerEntry::new);

  public static final Field<CustomerLedgerEntry, Long> CUSTOMER_ID = DEF.integer("customerId", "customer_id",
      e -> e.customerId, (e, v) -> e.customerId = v).readOnly();
  public static final Field<CustomerLedgerEntry, LocalDate> ENTRY_DATE = DEF.date("entryDate", "entry_date",
      e -> e.entryDate, (e, v) -> e.entryDate = v).readOnly();
  /** When it falls due, for the ageing: an invoice's due date; any other entry's own date (§33.15 step 7). */
  public static final Field<CustomerLedgerEntry, LocalDate> DUE_DATE = DEF.date("dueDate", "due_date",
      e -> e.dueDate, (e, v) -> e.dueDate = v).readOnly();
  public static final Field<CustomerLedgerEntry, LedgerEntryType> ENTRY_TYPE = DEF.enumeration("entryType",
      "entry_type", LedgerEntryType.class, e -> e.entryType, (e, v) -> e.entryType = v).readOnly();
  /** Signed: what the customer owes is above zero, what they paid or were credited below. */
  public static final Field<CustomerLedgerEntry, BigDecimal> AMOUNT = DEF.amount("amount", "amount",
      e -> e.amount, (e, v) -> e.amount = v).readOnly();
  /** What is left of it once applied: 0 when settled. */
  public static final Field<CustomerLedgerEntry, BigDecimal> OPEN_AMOUNT = DEF.amount("openAmount", "open_amount",
      e -> e.openAmount, (e, v) -> e.openAmount = v).readOnly();
  public static final Field<CustomerLedgerEntry, RegisterSourceType> SOURCE_TYPE = DEF.enumeration("sourceType",
      "source_type", RegisterSourceType.class, e -> e.sourceType, (e, v) -> e.sourceType = v).readOnly();
  /** The invoice's or the POS transaction's id: no foreign key, it may live in another module. */
  public static final Field<CustomerLedgerEntry, Long> SOURCE_ID = DEF.integer("sourceId", "source_id",
      e -> e.sourceId, (e, v) -> e.sourceId = v).readOnly();
  /** The invoice's number, or the receipt's. */
  public static final Field<CustomerLedgerEntry, String> SOURCE_NO = DEF.string("sourceNo", "source_no",
      e -> e.sourceNo, (e, v) -> e.sourceNo = v).readOnly().maxLength(50);
  public static final Field<CustomerLedgerEntry, Long> CUSTOMER_ORDER_ID = DEF.integer("customerOrderId",
      "customer_order_id", e -> e.customerOrderId, (e, v) -> e.customerOrderId = v).readOnly();
  /** The entry this one was applied to when written: a payment's invoice, a credit note's. */
  public static final Field<CustomerLedgerEntry, Long> APPLIED_TO_ENTRY_ID = DEF.integer("appliedToEntryId",
      "applied_to_entry_id", e -> e.appliedToEntryId, (e, v) -> e.appliedToEntryId = v).readOnly();

  public static final Relation<CustomerLedgerEntry, Customer> CUSTOMER_REL = DEF.manyToOne("customer",
      () -> Customer.DEF, "customer_id");
  public static final Relation<CustomerLedgerEntry, CustomerLedgerEntry> APPLIED_TO_REL = DEF.manyToOne(
      "appliedToEntry", () -> CustomerLedgerEntry.DEF, "applied_to_entry_id");

  /** UI hints (§23.4): newest first; amounts in the base currency. */
  static {
    AMOUNT.money().rounded();
    OPEN_AMOUNT.money().rounded();
    DEF.titleField(SOURCE_NO)
        .listColumns(ENTRY_DATE, CUSTOMER_ID, ENTRY_TYPE, SOURCE_NO, DUE_DATE, AMOUNT, OPEN_AMOUNT)
        .defaultSort(SortKey.desc(ENTRY_DATE), SortKey.desc(DEF.id()));
  }

  private Long customerId;
  private LocalDate entryDate;
  private LocalDate dueDate;
  private LedgerEntryType entryType;
  private BigDecimal amount;
  private BigDecimal openAmount;
  private RegisterSourceType sourceType;
  private Long sourceId;
  private String sourceNo;
  private Long customerOrderId;
  private Long appliedToEntryId;
}
