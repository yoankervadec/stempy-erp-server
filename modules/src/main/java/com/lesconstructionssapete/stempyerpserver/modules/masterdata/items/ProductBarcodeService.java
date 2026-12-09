package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindBarcodeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindBarcodeOwnerOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The product barcodes' RecordRules (docs/ARCHITECTURE.md §32.8):
 * <ul>
 * <li>a barcode is printable ASCII without spaces at either end
 * (INVALID_FORMAT); 8, 12, 13 or 14 digits are a GTIN, whose check digit must
 * hold (INVALID_CHECK_DIGIT);</li>
 * <li>it belongs to one live product of the company, its 12- and 13-digit
 * forms being the same barcode (BARCODE_IN_USE, with the productNo);</li>
 * <li>the primary barcode stays primary until another one is made primary
 * (PRIMARY_REQUIRED).</li>
 * </ul>
 * A new barcode's lookup key (Gtin.lookupKey) is written with it; the barcode
 * never changes afterwards.
 */
public class ProductBarcodeService implements RecordRules {

  private final FindBarcodeOwnerOperation findOwner;
  private final FindBarcodeOperation findBarcode;

  ProductBarcodeService(FindBarcodeOwnerOperation findOwner, FindBarcodeOperation findBarcode) {
    this.findOwner = findOwner;
    this.findBarcode = findBarcode;
  }

  @Override
  public Map<String, Object> assignOnCreate(UnitOfWork uow, RequestContext rc, Map<String, Object> record) {
    return record.get(ProductBarcode.BARCODE.name()) instanceof String barcode
        ? Map.of(ProductBarcode.LOOKUP_KEY.name(), Gtin.lookupKey(barcode))
        : Map.of();
  }

  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    Long id = record.get(ProductBarcode.DEF.id().name()) instanceof Number n ? n.longValue() : null;
    String field = ProductBarcode.BARCODE.name();
    if (record.get(field) instanceof String barcode) {
      if (!barcode.matches("[\\x21-\\x7e]([\\x20-\\x7e]*[\\x21-\\x7e])?")) {
        v.add(field, "INVALID_FORMAT", "letters, digits and symbols a scanner sends, without spaces at the ends");
      } else if (Gtin.isGtin(barcode) && !Gtin.checkDigitValid(barcode)) {
        v.add(field, "INVALID_CHECK_DIGIT", "the last digit isn't the check digit of this GTIN (UPC, EAN)");
      } else {
        findOwner.execute(uow, new FindBarcodeOwnerOperation.Input(rc.companyId(), Gtin.lookupKey(barcode), id))
            .ifPresent(productNo -> v.add(field, "BARCODE_IN_USE", "product " + productNo + " has this barcode",
                Validation.params("productNo", productNo)));
      }
    }
    if (id != null && Boolean.FALSE.equals(record.get(ProductBarcode.IS_PRIMARY.name()))
        && findBarcode.execute(uow, new FindBarcodeOperation.Input(rc.companyId(), id))
            .map(ItemRepository.BarcodeRow::isPrimary).orElse(false)) {
      v.add(ProductBarcode.IS_PRIMARY.name(), "PRIMARY_REQUIRED",
          "make another barcode of the product primary instead");
    }
  }
}
