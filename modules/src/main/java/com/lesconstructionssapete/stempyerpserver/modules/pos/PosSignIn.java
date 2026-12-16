package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi;

/**
 * POST /pos/sign-in's answer (docs/ARCHITECTURE.md §37.6): the POS session's
 * token, who signed in, where, and in which company.
 */
public record PosSignIn(String token, Instant expiresAt, long idleTimeoutSeconds, SignedInEmployee employee,
    Till workstation, Store store, long companyId) {

  @Override
  public String toString() {
    return "PosSignIn[employee=" + employee + ", workstation=" + workstation + ", expiresAt=" + expiresAt + "]";
  }

  /** @param limits what the role may take off a price without an approval (§32.7, §33.15 step 4f) */
  public record SignedInEmployee(long id, String employeeNo, String name, PosRole posRole, Limits limits) {
  }

  public record PosRole(long id, String code, String name) {
  }

  /**
   * A POS role's limits as the till shows them, so it can ask for an
   * approval before sending. {@code unlimited}: every limit (allPermissions).
   */
  public record Limits(boolean unlimited, BigDecimal maxLineDiscountPercent, BigDecimal maxDocumentDiscountPercent,
      boolean mayOverridePrice, BigDecimal maxPriceOverridePercent, boolean maySellBelowCost) {

    static Limits of(PricingApi.Limits l) {
      return new Limits(l.unlimited(), l.maxLineDiscountPercent().setScale(2, RoundingMode.HALF_UP),
          l.maxDocumentDiscountPercent().setScale(2, RoundingMode.HALF_UP), l.mayOverridePrice(),
          l.maxPriceOverridePercent().setScale(2, RoundingMode.HALF_UP), l.maySellBelowCost());
    }
  }

  public record Till(long id, String code) {
  }

  public record Store(long id, String code, String name) {
  }
}
