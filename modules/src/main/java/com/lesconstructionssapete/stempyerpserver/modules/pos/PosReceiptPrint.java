package com.lesconstructionssapete.stempyerpserver.modules.pos;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A receipt the till printed for a completed transaction
 * (docs/ARCHITECTURE.md §33.14): the original, a copy (a reprint, marked
 * "COPY"), or a gift receipt. Written by the till
 * (POST /pos/carts/{id}/receipts), read in the back office
 * (/pos/receipt-prints). Never changed or deleted.
 */
public final class PosReceiptPrint extends StandardEntity {

  public static final EntityDefinition<PosReceiptPrint> DEF = Entities.defineWithoutDelete("posReceiptPrint",
      "pos_receipt_prints", PosReceiptPrint::new);

  public static final Field<PosReceiptPrint, Long> TRANSACTION_ID = DEF.integer("transactionId", "transaction_id",
      p -> p.transactionId, (p, v) -> p.transactionId = v).readOnly();
  /** 1, 2, 3... per transaction, every kind together. */
  public static final Field<PosReceiptPrint, Long> PRINT_NO = DEF.integer("printNo", "print_no",
      p -> p.printNo, (p, v) -> p.printNo = v).readOnly();
  public static final Field<PosReceiptPrint, ReceiptKind> KIND = DEF.enumeration("kind", "kind",
      ReceiptKind.class, p -> p.kind, (p, v) -> p.kind = v).readOnly();
  /** An earlier print of the same kind exists: the paper says "COPY". */
  public static final Field<PosReceiptPrint, Boolean> IS_COPY = DEF.bool("isCopy", "is_copy",
      p -> p.isCopy, (p, v) -> p.isCopy = v).readOnly();
  /** "fr" or "en". */
  public static final Field<PosReceiptPrint, String> LANGUAGE = DEF.string("language", "language",
      p -> p.language, (p, v) -> p.language = v).readOnly().maxLength(2);
  /** Where it was printed. */
  public static final Field<PosReceiptPrint, Long> REGISTER_ID = DEF.integer("registerId", "register_id",
      p -> p.registerId, (p, v) -> p.registerId = v).readOnly();
  /** Who printed it. */
  public static final Field<PosReceiptPrint, Long> EMPLOYEE_ID = DEF.integer("employeeId", "employee_id",
      p -> p.employeeId, (p, v) -> p.employeeId = v).readOnly();

  /** Who approved a copy the cashier's POS role doesn't allow (pos.receipt.reprint, §33.15 step 4f). */
  public static final Field<PosReceiptPrint, Long> APPROVED_BY_EMPLOYEE_ID = DEF.integer("approvedByEmployeeId",
      "approved_by_employee_id", p -> p.approvedByEmployeeId, (p, v) -> p.approvedByEmployeeId = v).readOnly();

  public static final Relation<PosReceiptPrint, PosTransaction> TRANSACTION_REL = DEF.manyToOne("transaction",
      () -> PosTransaction.DEF, "transaction_id");
  public static final Relation<PosReceiptPrint, PosRegister> REGISTER_REL = DEF.manyToOne("register",
      () -> PosRegister.DEF, "register_id");
  public static final Relation<PosReceiptPrint, Employee> EMPLOYEE_REL = DEF.manyToOne("employee",
      () -> Employee.DEF, "employee_id");
  public static final Relation<PosReceiptPrint, Employee> APPROVED_BY_REL = DEF.manyToOne("approvedByEmployee",
      () -> Employee.DEF, "approved_by_employee_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4): newest first. */
  static {
    DEF.listColumns(TRANSACTION_ID, PRINT_NO, KIND, IS_COPY, REGISTER_ID, EMPLOYEE_ID)
        .defaultSort(SortKey.desc(TRANSACTION_ID), SortKey.desc(PRINT_NO));
  }

  private Long transactionId;
  private Long printNo;
  private ReceiptKind kind;
  private Boolean isCopy;
  private String language;
  private Long registerId;
  private Long employeeId;
  private Long approvedByEmployeeId;
}
