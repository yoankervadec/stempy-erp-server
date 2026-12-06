package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.math.BigDecimal;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.Product;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.WriteInitialPriceOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Gives a new product its first dated price (docs/ARCHITECTURE.md §32.2), in
 * the creating transaction: subscribed to EntityChanged by PricingModule.
 */
public class InitialPriceService {

  private final WriteInitialPriceOperation writeInitial;

  InitialPriceService(WriteInitialPriceOperation writeInitial) {
    this.writeInitial = writeInitial;
  }

  void onChange(UnitOfWork uow, EntityChanged event) {
    if (!(event instanceof EntityChanged.Created created) || !created.entity().equals(Product.DEF.name())) {
      return;
    }
    FieldChange price = created.changes().get(Product.UNIT_AMOUNT.name());
    if (price == null || price.newValue() == null) {
      return; // required: a create without it is refused before it is written
    }
    BigDecimal unitPrice = price.newValue() instanceof BigDecimal d ? d : new BigDecimal(price.newValue().toString());
    writeInitial.execute(uow, new WriteInitialPriceOperation.Input(created.companyId(), created.id(), unitPrice,
        created.occurredAt(), created.userId()));
  }
}
