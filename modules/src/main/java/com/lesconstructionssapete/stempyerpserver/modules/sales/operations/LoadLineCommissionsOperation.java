package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesStaffRepository.LineCommission;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** What a posted invoice's lines earned, per line and sales staff member, net of reversals. Input: the invoice id. */
public class LoadLineCommissionsOperation implements Operation<Long, List<LineCommission>> {

  private final SalesStaffRepository staff;

  public LoadLineCommissionsOperation(SalesStaffRepository staff) {
    this.staff = staff;
  }

  @Override
  public List<LineCommission> execute(UnitOfWork uow, Long invoiceId) {
    return staff.lineCommissions(uow, invoiceId);
  }
}
