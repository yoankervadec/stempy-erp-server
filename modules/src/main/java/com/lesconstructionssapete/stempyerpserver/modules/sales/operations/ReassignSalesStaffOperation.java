package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PostedSalesInvoice;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CommissionRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CommissionRepository.EntryRow;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Writes a reassignment of a posted invoice (§33.11): the lines' and the
 * header's new sales staff member, the entries that move the commissions, and
 * the audit entry SALES_STAFF_REASSIGNED on the invoice. The caller holds the
 * invoice's lock.
 */
public class ReassignSalesStaffOperation implements Operation<ReassignSalesStaffOperation.Input, Void> {

  public static final String REASSIGNED = "SALES_STAFF_REASSIGNED";

  /**
   * @param lineIds the lines that move
   * @param header  whether the header moves too (every line moved)
   * @param changes what the audit entry shows
   */
  public record Input(long companyId, long invoiceId, long salesStaffId, List<Long> lineIds, boolean header,
      List<EntryRow> entries, Map<String, FieldChange> changes, Instant at, long userId, String requestId) {
  }

  private final CommissionRepository staff;
  private final AuditLog audit;

  public ReassignSalesStaffOperation(CommissionRepository staff, AuditLog audit) {
    this.staff = staff;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    in.lineIds().forEach(line -> staff.setLineSalesStaff(uow, new WriteContext(in.companyId(), in.userId(), in.at()),
        line, in.salesStaffId()));
    staff.touchInvoice(uow, in.invoiceId(), in.header() ? in.salesStaffId() : null, in.at(), in.userId());
    in.entries().forEach(e -> staff.insertEntry(uow, e, in.at(), in.userId()));
    audit.record(uow, new AuditEntry(PostedSalesInvoice.DEF.name(), in.invoiceId(), in.companyId(), REASSIGNED,
        in.userId(), in.requestId(), in.at(), in.changes()));
    return null;
  }
}
