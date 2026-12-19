package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CodeMatch;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindByCodeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations.FindProductsOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * GET /masterdata/products/lookup?code=... (docs/ARCHITECTURE.md §32.8): the
 * product a scanned or typed code stands for, a barcode first, then a product
 * number, with how many of which unit the scan is (§33.17: the barcode's
 * unit, else the product's sales unit) (orchestrator). Needs
 * masterdata.product.read; 404 NOT_FOUND when nothing matches.
 */
public class ProductLookupService {

  static final String READ = "masterdata.product.read";

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final FindByCodeOperation findByCode;
  private final FindProductsOperation findProducts;

  ProductLookupService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, FindByCodeOperation findByCode,
      FindProductsOperation findProducts) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.findByCode = findByCode;
    this.findProducts = findProducts;
  }

  /**
   * {"productId", "productNo", "name", "isEnabled", "quantity", "unitOfMeasureId", "barcode" (null for a product
   * number)}.
   */
  public Map<String, Object> lookup(RequestContext rc, String code) {
    permissions.require(rc, READ);
    if (code == null || code.isBlank()) {
      throw ValidationFailedException.field("code", "REQUIRED", "the scanned or typed code");
    }
    String trimmed = code.strip();
    return uowFactory.executeReadOnly(uow -> {
      CodeMatch match = findByCode.execute(uow, new FindByCodeOperation.Input(rc.companyId(), trimmed))
          .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "No product has the code " + trimmed));
      ProductInfo p = findProducts.execute(uow, new FindProductsOperation.Input(rc.companyId(),
          List.of(match.productId()))).get(match.productId());
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("productId", p.id());
      out.put("productNo", p.productNo());
      out.put("name", p.name());
      out.put("isEnabled", p.isEnabled());
      out.put("quantity", match.quantity());
      out.put("unitOfMeasureId", match.unitOfMeasureId());
      out.put("barcode", match.barcode());
      return out;
    });
  }
}
