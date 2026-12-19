package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemRepository;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemRepository.BarcodeUnit;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** The live barcodes of a product that name the unit they scan in (docs/ARCHITECTURE.md §33.17). */
public class FindBarcodeUnitsOperation implements Operation<FindBarcodeUnitsOperation.Input, List<BarcodeUnit>> {

  public record Input(long companyId, long productId) {
  }

  private final ItemRepository items;

  public FindBarcodeUnitsOperation(ItemRepository items) {
    this.items = items;
  }

  @Override
  public List<BarcodeUnit> execute(UnitOfWork uow, Input in) {
    return items.findBarcodeUnits(uow, in.companyId(), in.productId());
  }
}
