package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.DeleteProductBarcodesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindBarcodeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.KeepOnePrimaryOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Keeps one primary barcode per product that has any (docs/ARCHITECTURE.md
 * §32.8), in the writing transaction (EntityChanged): a barcode created or
 * made primary takes the flag from the others; a product's first barcode is
 * primary whatever was sent; deleting the primary passes it to the oldest
 * one left. A deleted product's barcodes are deleted with it.
 */
public class PrimaryBarcodeService {

  private final KeepOnePrimaryOperation keepOne;
  private final FindBarcodeOperation findBarcode;
  private final DeleteProductBarcodesOperation deleteAll;

  PrimaryBarcodeService(KeepOnePrimaryOperation keepOne, FindBarcodeOperation findBarcode,
      DeleteProductBarcodesOperation deleteAll) {
    this.keepOne = keepOne;
    this.findBarcode = findBarcode;
    this.deleteAll = deleteAll;
  }

  void onChange(UnitOfWork uow, EntityChanged event) {
    if (event.entity().equals(Product.DEF.name())) {
      if (event instanceof EntityChanged.Deleted d) {
        deleteAll.execute(uow, new DeleteProductBarcodesOperation.Input(d.companyId(), d.id(), d.userId(),
            d.requestId(), d.occurredAt()));
      }
      return;
    }
    if (!event.entity().equals(ProductBarcode.DEF.name())) {
      return;
    }
    switch (event) {
      case EntityChanged.Created c -> {
        FieldChange product = c.changes().get(ProductBarcode.PRODUCT_ID.name());
        if (product != null && product.newValue() != null) {
          keep(uow, c, c.companyId(), Long.parseLong(product.newValue().toString()), primary(c) ? c.id() : null);
        }
      }
      case EntityChanged.Updated u -> {
        if (primary(u)) {
          findBarcode.execute(uow, new FindBarcodeOperation.Input(u.companyId(), u.id()))
              .ifPresent(b -> keep(uow, u, u.companyId(), b.productId(), u.id()));
        }
      }
      case EntityChanged.Deleted d -> findBarcode.execute(uow, new FindBarcodeOperation.Input(d.companyId(), d.id()))
          .filter(ItemRepository.BarcodeRow::isPrimary)
          .ifPresent(b -> keep(uow, d, d.companyId(), b.productId(), null));
    }
  }

  /** Whether the write set isPrimary to true. */
  private static boolean primary(EntityChanged e) {
    FieldChange f = e.changes().get(ProductBarcode.IS_PRIMARY.name());
    return f != null && Boolean.parseBoolean(String.valueOf(f.newValue()));
  }

  private void keep(UnitOfWork uow, EntityChanged e, long companyId, long productId, Long primaryId) {
    keepOne.execute(uow, new KeepOnePrimaryOperation.Input(companyId, productId, primaryId, e.userId(),
        e.requestId(), e.occurredAt()));
  }
}
