package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemRepository;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemRepository.BarcodeRow;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** A barcode row of the company, live or deleted. */
public class FindBarcodeOperation implements Operation<FindBarcodeOperation.Input, Optional<BarcodeRow>> {

  public record Input(long companyId, long id) {
  }

  private final ItemRepository items;

  public FindBarcodeOperation(ItemRepository items) {
    this.items = items;
  }

  @Override
  public Optional<BarcodeRow> execute(UnitOfWork uow, Input in) {
    return items.findBarcode(uow, in.companyId(), in.id());
  }
}
