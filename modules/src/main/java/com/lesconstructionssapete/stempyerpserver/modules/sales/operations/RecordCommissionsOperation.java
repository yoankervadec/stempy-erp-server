package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CommissionRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CommissionRepository.EntryRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * At posting (§33.11): writes on each line the sales staff member it went to
 * (its own, else the invoice's), and the commission entries. The caller holds
 * the invoice's lock.
 */
public class RecordCommissionsOperation implements Operation<RecordCommissionsOperation.Input, Void> {

  /** @param lineStaff line id -> the sales staff member it is allocated to */
  public record Input(long companyId, Map<Long, Long> lineStaff, List<EntryRow> entries, Instant at, long userId) {
  }

  private final CommissionRepository staff;

  public RecordCommissionsOperation(CommissionRepository staff) {
    this.staff = staff;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    WriteContext ctx = new WriteContext(in.companyId(), in.userId(), in.at());
    in.lineStaff().forEach((line, salesStaff) -> staff.setLineSalesStaff(uow, ctx, line, salesStaff));
    in.entries().forEach(e -> staff.insertEntry(uow, e, in.at(), in.userId()));
    return null;
  }
}
