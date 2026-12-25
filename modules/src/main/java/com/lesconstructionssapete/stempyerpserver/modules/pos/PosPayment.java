package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A payment of a finished transaction (docs/ARCHITECTURE.md §33.5): a split
 * payment is several. While its cart is live it is a PAYMENT line of it
 * (PosCartLine); it comes here under that line's id when the cart completes
 * or is voided (PosCartMoveRepository). Read in the back office (/pos/payments).
 * Never changed or deleted: one taken back at the till is VOIDED. The
 * amount is what the customer handed over in that tender; the change and the
 * cash rounding are the cart's. Amounts in the company's base currency.
 */
public final class PosPayment extends StandardEntity {

  public static final EntityDefinition<PosPayment> DEF = Entities.defineWithoutDelete("posPayment",
      "pos_payments", PosPayment::new);

  public static final Field<PosPayment, Long> TRANSACTION_ID = DEF.integer("transactionId", "transaction_id",
      p -> p.transactionId, (p, v) -> p.transactionId = v).readOnly();
  /** 1, 2, 3... per transaction. */
  public static final Field<PosPayment, Long> PAYMENT_NO = DEF.integer("paymentNo", "payment_no",
      p -> p.paymentNo, (p, v) -> p.paymentNo = v).readOnly();
  public static final Field<PosPayment, Long> TENDER_TYPE_ID = DEF.integer("tenderTypeId", "tender_type_id",
      p -> p.tenderTypeId, (p, v) -> p.tenderTypeId = v).readOnly();
  /** Below zero: a refund (§33.10). */
  public static final Field<PosPayment, BigDecimal> AMOUNT = DEF.amount("amount", "amount", p -> p.amount,
      (p, v) -> p.amount = v).readOnly();
  /** A cheque's number; a card's approval code. */
  public static final Field<PosPayment, String> REFERENCE = DEF.string("reference", "reference",
      p -> p.reference, (p, v) -> p.reference = v).readOnly().maxLength(50);
  /** The bank a cheque is drawn on. */
  public static final Field<PosPayment, String> BANK = DEF.string("bank", "bank", p -> p.bank,
      (p, v) -> p.bank = v).readOnly().maxLength(100);
  /** A card's last 4 digits, as the terminal shows them. */
  public static final Field<PosPayment, String> CARD_LAST4 = DEF.string("cardLast4", "card_last4",
      p -> p.cardLast4, (p, v) -> p.cardLast4 = v).readOnly().maxLength(4);
  public static final Field<PosPayment, PaymentStatus> STATUS = DEF.enumeration("status", "status",
      PaymentStatus.class, p -> p.status, (p, v) -> p.status = v).readOnly();
  /** Why the card terminal didn't take it, in its own words. */
  public static final Field<PosPayment, String> TERMINAL_MESSAGE = DEF.string("terminalMessage",
      "terminal_message", p -> p.terminalMessage, (p, v) -> p.terminalMessage = v).readOnly().maxLength(100);
  /** Who took it. */
  public static final Field<PosPayment, Long> EMPLOYEE_ID = DEF.integer("employeeId", "employee_id",
      p -> p.employeeId, (p, v) -> p.employeeId = v).readOnly();
  /** Who approved a refund on a tender the original receipts weren't paid with (§33.10); none: not needed. */
  public static final Field<PosPayment, Long> APPROVED_BY_EMPLOYEE_ID = DEF.integer("approvedByEmployeeId",
      "approved_by_employee_id", p -> p.approvedByEmployeeId, (p, v) -> p.approvedByEmployeeId = v).readOnly();
  public static final Field<PosPayment, Instant> VOIDED_AT = DEF.instant("voidedAt", "voided_at",
      p -> p.voidedAt, (p, v) -> p.voidedAt = v).readOnly();
  public static final Field<PosPayment, Long> VOIDED_BY_EMPLOYEE_ID = DEF.integer("voidedByEmployeeId",
      "voided_by_employee_id", p -> p.voidedByEmployeeId, (p, v) -> p.voidedByEmployeeId = v).readOnly();

  public static final Relation<PosPayment, PosTransaction> TRANSACTION_REL = DEF.manyToOne("transaction",
      () -> PosTransaction.DEF, "transaction_id");
  public static final Relation<PosPayment, TenderType> TENDER_TYPE_REL = DEF.manyToOne("tenderType",
      () -> TenderType.DEF, "tender_type_id");
  public static final Relation<PosPayment, Employee> EMPLOYEE_REL = DEF.manyToOne("employee",
      () -> Employee.DEF, "employee_id");
  public static final Relation<PosPayment, Employee> APPROVED_BY_REL = DEF.manyToOne("approvedByEmployee",
      () -> Employee.DEF, "approved_by_employee_id");
  public static final Relation<PosPayment, Employee> VOIDED_BY_REL = DEF.manyToOne("voidedByEmployee",
      () -> Employee.DEF, "voided_by_employee_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4): newest first. */
  static {
    AMOUNT.money().rounded();
    DEF.listColumns(TRANSACTION_ID, PAYMENT_NO, TENDER_TYPE_ID, AMOUNT, REFERENCE, STATUS, EMPLOYEE_ID)
        .defaultSort(SortKey.desc(TRANSACTION_ID), SortKey.asc(PAYMENT_NO));
  }

  private Long transactionId;
  private Long paymentNo;
  private Long tenderTypeId;
  private BigDecimal amount;
  private String reference;
  private String bank;
  private String cardLast4;
  private PaymentStatus status;
  private String terminalMessage;
  private Long employeeId;
  private Long approvedByEmployeeId;
  private Instant voidedAt;
  private Long voidedByEmployeeId;
}
