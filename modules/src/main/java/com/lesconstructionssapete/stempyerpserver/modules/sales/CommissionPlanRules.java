package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.util.HashSet;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.Draft;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * A commission plan's rules (docs/ARCHITECTURE.md §33.11): each rate names a
 * product category or a product, not both (RATE_TARGET_REQUIRED), and each
 * category and product once (DUPLICATE_RATE).
 */
public class CommissionPlanRules implements DocumentRules {

  static final String RATES = CommissionPlan.RATES_REL.name();

  @Override
  public void validate(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    String category = CommissionPlanRate.PRODUCT_CATEGORY_ID.name();
    String product = CommissionPlanRate.PRODUCT_ID.name();
    Set<Object> categories = new HashSet<>();
    Set<Object> products = new HashSet<>();
    for (int i = 0; i < draft.size(RATES); i++) {
      String at = RATES + "[" + i + "].";
      Object categoryId = draft.get(RATES, i, category);
      Object productId = draft.get(RATES, i, product);
      if ((categoryId == null) == (productId == null)) {
        v.add(at + category, "RATE_TARGET_REQUIRED", "a rate is for a product category or a product, one of them");
      } else if (categoryId != null && !categories.add(categoryId)) {
        v.add(at + category, "DUPLICATE_RATE", "the category already has a rate in this plan");
      } else if (productId != null && !products.add(productId)) {
        v.add(at + product, "DUPLICATE_RATE", "the product already has a rate in this plan");
      }
    }
  }
}
