package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.gl.JournalEntry;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.Customer;
import com.lesconstructionssapete.stempyerpserver.modules.users.User;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A payment received in the back office (docs/ARCHITECTURE.md §33.15 step 7):
 * posted as it is created (POST /sales/payments), never a draft and never
 * deleted; a mistake or a bounced cheque is reversed. In the company's base
 * currency, as the customer ledger is. Its ledger entry is applied to what it
 * pays (customerLedgerApplication); what it doesn't settle stays open as a
 * credit on the account. createdAt / createdBy are its posting.
 */
public final class SalesPayment extends StandardEntity {

  public static final EntityDefinition<SalesPayment> DEF = Entities.defineWithoutDelete("salesPayment",
      "sales_payments", SalesPayment::new);

  public static final Field<SalesPayment, String> PAYMENT_NO = DEF.string("paymentNo", "payment_no",
      p -> p.paymentNo, (p, v) -> p.paymentNo = v).readOnly().unique().maxLength(50);
  public static final Field<SalesPayment, SalesPaymentStatus> STATUS = DEF.enumeration("status", "status",
      SalesPaymentStatus.class, p -> p.status, (p, v) -> p.status = v).readOnly();
  public static final Field<SalesPayment, Long> CUSTOMER_ID = DEF.integer("customerId", "customer_id",
      p -> p.customerId, (p, v) -> p.customerId = v).required().immutable();
  public static final Field<SalesPayment, LocalDate> PAYMENT_DATE = DEF.date("paymentDate", "payment_date",
      p -> p.paymentDate, (p, v) -> p.paymentDate = v).required().immutable();
  public static final Field<SalesPayment, Long> PAYMENT_METHOD_ID = DEF.integer("paymentMethodId",
      "payment_method_id", p -> p.paymentMethodId, (p, v) -> p.paymentMethodId = v).required().immutable();
  /** Above zero, in the base currency. */
  public static final Field<SalesPayment, BigDecimal> AMOUNT = DEF.amount("amount", "amount", p -> p.amount,
      (p, v) -> p.amount = v).required().immutable().min("0.01");
  /** The cheque's number, the transfer's confirmation. */
  public static final Field<SalesPayment, String> REFERENCE = DEF.string("reference", "reference",
      p -> p.reference, (p, v) -> p.reference = v).immutable().maxLength(50);
  public static final Field<SalesPayment, String> NOTES = DEF.string("notes", "notes", p -> p.notes,
      (p, v) -> p.notes = v).immutable().maxLength(255);
  public static final Field<SalesPayment, Long> JOURNAL_ENTRY_ID = DEF.integer("journalEntryId",
      "journal_entry_id", p -> p.journalEntryId, (p, v) -> p.journalEntryId = v).readOnly();
  /** Its PAYMENT entry in the customer ledger: what it has left open is a credit on the account. */
  public static final Field<SalesPayment, Long> LEDGER_ENTRY_ID = DEF.integer("ledgerEntryId", "ledger_entry_id",
      p -> p.ledgerEntryId, (p, v) -> p.ledgerEntryId = v).readOnly();
  public static final Field<SalesPayment, LocalDate> REVERSAL_DATE = DEF.date("reversalDate", "reversal_date",
      p -> p.reversalDate, (p, v) -> p.reversalDate = v).readOnly();
  public static final Field<SalesPayment, String> REVERSAL_REASON = DEF.string("reversalReason",
      "reversal_reason", p -> p.reversalReason, (p, v) -> p.reversalReason = v).readOnly().maxLength(255);
  public static final Field<SalesPayment, Long> REVERSAL_JOURNAL_ENTRY_ID = DEF.integer("reversalJournalEntryId",
      "reversal_journal_entry_id", p -> p.reversalJournalEntryId, (p, v) -> p.reversalJournalEntryId = v)
      .readOnly();
  public static final Field<SalesPayment, Instant> REVERSED_AT = DEF.instant("reversedAt", "reversed_at",
      p -> p.reversedAt, (p, v) -> p.reversedAt = v).readOnly();
  public static final Field<SalesPayment, Long> REVERSED_BY = DEF.integer("reversedBy", "reversed_by",
      p -> p.reversedBy, (p, v) -> p.reversedBy = v).readOnly();

  public static final Relation<SalesPayment, Customer> CUSTOMER_REL = DEF.manyToOne("customer",
      () -> Customer.DEF, "customer_id");
  public static final Relation<SalesPayment, PaymentMethod> PAYMENT_METHOD_REL = DEF.manyToOne("paymentMethod",
      () -> PaymentMethod.DEF, "payment_method_id");
  public static final Relation<SalesPayment, CustomerLedgerEntry> LEDGER_ENTRY_REL = DEF.manyToOne("ledgerEntry",
      () -> CustomerLedgerEntry.DEF, "ledger_entry_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4): newest first; amounts in the base currency. */
  static {
    AMOUNT.money().rounded();
    NOTES.multiline();
    JOURNAL_ENTRY_ID.references(() -> JournalEntry.DEF);
    REVERSAL_JOURNAL_ENTRY_ID.references(() -> JournalEntry.DEF);
    REVERSED_BY.references(() -> User.DEF);
    DEF.titleField(PAYMENT_NO).subtitleField(REFERENCE)
        .listColumns(PAYMENT_NO, STATUS, CUSTOMER_ID, PAYMENT_DATE, PAYMENT_METHOD_ID, REFERENCE, AMOUNT)
        .defaultSort(SortKey.desc(PAYMENT_DATE), SortKey.desc(DEF.id()));
  }

  private String paymentNo;
  private SalesPaymentStatus status;
  private Long customerId;
  private LocalDate paymentDate;
  private Long paymentMethodId;
  private BigDecimal amount;
  private String reference;
  private String notes;
  private Long journalEntryId;
  private Long ledgerEntryId;
  private LocalDate reversalDate;
  private String reversalReason;
  private Long reversalJournalEntryId;
  private Instant reversedAt;
  private Long reversedBy;
}
