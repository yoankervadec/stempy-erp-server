package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemRepository;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CodeMatch;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** What a scanned or typed code is: a live product's barcode, else its number. */
public class FindByCodeOperation implements Operation<FindByCodeOperation.Input, Optional<CodeMatch>> {

  public record Input(long companyId, String code) {
  }

  private final ItemRepository items;

  public FindByCodeOperation(ItemRepository items) {
    this.items = items;
  }

  @Override
  public Optional<CodeMatch> execute(UnitOfWork uow, Input in) {
    return items.findByCode(uow, in.companyId(), in.code());
  }
}
