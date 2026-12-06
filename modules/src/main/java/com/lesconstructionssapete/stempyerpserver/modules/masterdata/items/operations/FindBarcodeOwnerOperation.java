package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The number of the product that already has a live barcode with this lookup key (another row than excludeId). */
public class FindBarcodeOwnerOperation implements Operation<FindBarcodeOwnerOperation.Input, Optional<String>> {

  public record Input(long companyId, String lookupKey, Long excludeId) {
  }

  private final ItemRepository items;

  public FindBarcodeOwnerOperation(ItemRepository items) {
    this.items = items;
  }

  @Override
  public Optional<String> execute(UnitOfWork uow, Input in) {
    return items.findBarcodeOwner(uow, in.companyId(), in.lookupKey(), in.excludeId());
  }
}
