package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;
import com.lesconstructionssapete.stempyerpserver.platform.write.FieldChanges;

/**
 * The columns of a POS role an administrator may set (PosRole.DEF field
 * names); its permissions are rows. The limits' percentages are kept to 2
 * decimals, so a value read back compares equal to the one written.
 */
public record PosRoleFields(String code, String name, boolean allPermissions, BigDecimal maxLineDiscountPercent,
    BigDecimal maxDocumentDiscountPercent, boolean mayOverridePrice, BigDecimal maxPriceOverridePercent,
    boolean maySellBelowCost, boolean isEnabled) {

  public PosRoleFields {
    maxLineDiscountPercent = percent(maxLineDiscountPercent);
    maxDocumentDiscountPercent = percent(maxDocumentDiscountPercent);
    maxPriceOverridePercent = percent(maxPriceOverridePercent);
  }

  private static BigDecimal percent(BigDecimal p) {
    return (p == null ? BigDecimal.ZERO : p).setScale(2, RoundingMode.HALF_UP);
  }

  /** The changes between two versions, for the audit log. {@code before} null: a creation. */
  public static Map<String, FieldChange> changes(PosRoleFields before, PosRoleFields after) {
    return FieldChanges.records(before, after);
  }
}
