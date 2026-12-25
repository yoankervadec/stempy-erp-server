package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCart;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptPrint;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReceiptRepository.NewPrint;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosTransaction;
import com.lesconstructionssapete.stempyerpserver.modules.pos.ReceiptKind;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Writes a receipt printed for a transaction the caller locked and checked
 * (docs/ARCHITECTURE.md §33.14), audited RECEIPT_PRINTED on the transaction
 * (a quote's on its cart), so its history shows each print and reprint.
 * Returns its id.
 */
public class RecordReceiptPrintOperation implements Operation<RecordReceiptPrintOperation.Input, Long> {

  public record Input(NewPrint print, String requestId) {
  }

  private final PosReceiptRepository receipts;
  private final AuditLog audit;

  public RecordReceiptPrintOperation(PosReceiptRepository receipts, AuditLog audit) {
    this.receipts = receipts;
    this.audit = audit;
  }

  @Override
  public Long execute(UnitOfWork uow, Input in) {
    NewPrint p = in.print();
    long id = receipts.insertPrint(uow, p);
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(PosReceiptPrint.PRINT_NO.name(), new FieldChange(null, String.valueOf(p.printNo())));
    changes.put(PosReceiptPrint.KIND.name(), new FieldChange(null, p.kind().name()));
    changes.put(PosReceiptPrint.IS_COPY.name(), new FieldChange(null, String.valueOf(p.isCopy())));
    if (p.approvedByEmployeeId() != null) {
      changes.put(PosReceiptPrint.APPROVED_BY_EMPLOYEE_ID.name(), new FieldChange(null,
          String.valueOf(p.approvedByEmployeeId())));
    }
    audit.record(uow, new AuditEntry(p.kind() == ReceiptKind.QUOTE ? PosCart.DEF.name() : PosTransaction.DEF.name(),
        p.transactionId(), p.companyId(), "RECEIPT_PRINTED", p.userId(), in.requestId(), p.now(), changes));
    return id;
  }
}
