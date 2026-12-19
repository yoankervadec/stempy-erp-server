package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindBarcodeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductUnits;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.UnitInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindBarcodeOwnerOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindProductUnitsOperation;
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
 * (PRIMARY_REQUIRED);</li>
 * <li>its unit, when it names one, is the product's stock unit or a sellable
 * unit of it (NOT_A_PRODUCT_UNIT, NOT_SELLABLE, docs/ARCHITECTURE.md
 * §33.17).</li>
 * </ul>
 * A new barcode's lookup key (Gtin.lookupKey) is written with it; the barcode
 * never changes afterwards.
 */
public class ProductBarcodeService implements RecordRules {

  private final FindBarcodeOwnerOperation findOwner;
  private final FindBarcodeOperation findBarcode;
  private final FindProductUnitsOperation findUnits;

  ProductBarcodeService(FindBarcodeOwnerOperation findOwner, FindBarcodeOperation findBarcode,
      FindProductUnitsOperation findUnits) {
    this.findOwner = findOwner;
    this.findBarcode = findBarcode;
    this.findUnits = findUnits;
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
    String unitField = ProductBarcode.UNIT_OF_MEASURE_ID.name();
    if (record.get(unitField) instanceof Number unit
        && record.get(ProductBarcode.PRODUCT_ID.name()) instanceof Number product) {
      ProductUnits units = findUnits.execute(uow, new FindProductUnitsOperation.Input(rc.companyId(),
          List.of(product.longValue()))).get(product.longValue());
      UnitInfo info = units == null ? null : units.unit(unit.longValue()).orElse(null);
      if (units != null && info == null) {
        v.add(unitField, "NOT_A_PRODUCT_UNIT", "neither the stock unit nor one of the product's units");
      } else if (info != null && !info.isSellable()) {
        v.add(unitField, "NOT_SELLABLE", "this unit of the product isn't sellable");
      }
    }
    if (id != null && Boolean.FALSE.equals(record.get(ProductBarcode.IS_PRIMARY.name()))
        && findBarcode.execute(uow, new FindBarcodeOperation.Input(rc.companyId(), id))
            .map(ProductBarcode::isPrimary).orElse(false)) {
      v.add(ProductBarcode.IS_PRIMARY.name(), "PRIMARY_REQUIRED",
          "make another barcode of the product primary instead");
    }
  }
}
