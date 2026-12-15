package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.RegisterRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterEntry;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** Writes a sales register entry and its links, in their order; returns the entry's id. */
public class RecordRegisterEntryOperation implements Operation<RecordRegisterEntryOperation.Input, Long> {

  public record Input(long companyId, RegisterEntry entry, Instant at, long userId) {
  }

  private final RegisterRepository register;

  public RecordRegisterEntryOperation(RegisterRepository register) {
    this.register = register;
  }

  @Override
  public Long execute(UnitOfWork uow, Input in) {
    long id = register.insertEntry(uow, in.companyId(), in.entry(), in.at(), in.userId());
    for (int i = 0; i < in.entry().links().size(); i++) {
      register.insertLink(uow, in.companyId(), id, i + 1, in.entry().links().get(i), in.at(), in.userId());
    }
    return id;
  }
}
