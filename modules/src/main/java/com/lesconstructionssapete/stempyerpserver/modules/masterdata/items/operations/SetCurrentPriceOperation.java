package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemRepository;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.PriceUpdate;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.Product;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Sets a product's current regular price for pricing (docs/ARCHITECTURE.md
 * §32.4), under the product's row lock, and audits it on the product
 * (UPDATED: unitAmount, and the source in "source"). Nothing is written or
 * audited when the price is already that one.
 */
public class SetCurrentPriceOperation implements Operation<PriceUpdate, Boolean> {

  private final ItemRepository items;
  private final AuditLog audit;

  public SetCurrentPriceOperation(ItemRepository items, AuditLog audit) {
    this.items = items;
    this.audit = audit;
  }

  @Override
  public Boolean execute(UnitOfWork uow, PriceUpdate in) {
    Optional<BigDecimal> current = items.lockUnitAmount(uow, in.companyId(), in.productId());
    if (current.isEmpty()) {
      return false;
    }
    if (current.get().compareTo(in.unitAmount()) == 0) {
      return true;
    }
    items.setUnitAmount(uow, new WriteContext(in.companyId(), in.userId(), in.at()), in.productId(), in.unitAmount());
    audit.record(uow, new AuditEntry(Product.DEF.name(), in.productId(), in.companyId(), "UPDATED", in.userId(),
        in.requestId(), in.at(), Map.of(
            Product.UNIT_AMOUNT.name(), new FieldChange(current.get().toPlainString(),
                in.unitAmount().toPlainString()),
            "source", new FieldChange(null, in.source()))));
    return true;
  }
}
