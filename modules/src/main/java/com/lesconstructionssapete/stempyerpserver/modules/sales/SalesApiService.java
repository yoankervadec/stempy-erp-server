package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.time.Clock;

import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordRegisterEntryOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/** SalesApi: the sales register's writes (docs/ARCHITECTURE.md §28.12), for posting here and for the POS. */
public class SalesApiService implements SalesApi {

  private final RecordRegisterEntryOperation recordEntry;
  private final Clock clock;

  public SalesApiService(RecordRegisterEntryOperation recordEntry, Clock clock) {
    this.recordEntry = recordEntry;
    this.clock = clock;
  }

  @Override
  public long register(UnitOfWork uow, RequestContext rc, RegisterEntry entry) {
    return recordEntry.execute(uow, new RecordRegisterEntryOperation.Input(rc.companyId(), entry, clock.instant(),
        rc.userId()));
  }
}
