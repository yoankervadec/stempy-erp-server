package com.lesconstructionssapete.stempyerpserver.modules.sales;


import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.AccountInfo;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.LocationInfo;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindSetupIdOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.Draft;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The sales setup's rules (docs/ARCHITECTURE.md §28.6), on the whole setup as
 * it would be saved:
 * <ul>
 * <li>one live setup per company (409 SALES_SETUP_EXISTS);</li>
 * <li>every account named takes postings: not a heading (HEADING_ACCOUNT),
 * enabled (ACCOUNT_DISABLED); an unknown id is INVALID_REFERENCE, from the
 * generic checks;</li>
 * <li>each product category once (DUPLICATE_CATEGORY);</li>
 * <li>a default location newly named is enabled (LOCATION_DISABLED) and
 * sells (LOCATION_NOT_SELLABLE), §30.8;</li>
 * <li>warnings, which don't stop a save: an account of an unexpected type
 * (receivables an asset, revenue revenue, taxes liabilities:
 * WRONG_ACCOUNT_TYPE), receivables that people may post to by hand
 * (NOT_A_CONTROL_ACCOUNT: the sub-ledger couldn't be reconciled, §13).</li>
 * </ul>
 */
public class SalesSetupService implements DocumentRules {

  static final String LINES = SalesSetup.CATEGORY_ACCOUNTS_REL.name();

  /** Each header account and the type it should have. */
  private static final Map<String, String> HEADER_ACCOUNTS = new LinkedHashMap<>();

  static {
    HEADER_ACCOUNTS.put(SalesSetup.RECEIVABLES_ACCOUNT_ID.name(), "ASSET");
    HEADER_ACCOUNTS.put(SalesSetup.REVENUE_ACCOUNT_ID.name(), "REVENUE");
    HEADER_ACCOUNTS.put(SalesSetup.GST_ACCOUNT_ID.name(), "LIABILITY");
    HEADER_ACCOUNTS.put(SalesSetup.HST_ACCOUNT_ID.name(), "LIABILITY");
    HEADER_ACCOUNTS.put(SalesSetup.QST_ACCOUNT_ID.name(), "LIABILITY");
    HEADER_ACCOUNTS.put(SalesSetup.PST_ACCOUNT_ID.name(), "LIABILITY");
  }

  private final GeneralLedgerApi generalLedger;
  private final FindSetupIdOperation findSetup;
  private final InventoryApi inventory;

  public SalesSetupService(GeneralLedgerApi generalLedger, FindSetupIdOperation findSetup, InventoryApi inventory) {
    this.generalLedger = generalLedger;
    this.findSetup = findSetup;
    this.inventory = inventory;
  }

  /** Warnings only: an unexpected account type, receivables open to manual entries. */
  @Override
  public void calculate(UnitOfWork uow, RequestContext rc, Draft draft) {
    Map<Long, Optional<AccountInfo>> accounts = new HashMap<>();
    HEADER_ACCOUNTS.forEach((field, expected) -> account(uow, rc, accounts, draft.get(field)).ifPresent(a -> {
      warnType(draft, field, a, expected);
      if (field.equals(SalesSetup.RECEIVABLES_ACCOUNT_ID.name()) && a.manualPosting()) {
        draft.warn(field, "NOT_A_CONTROL_ACCOUNT", "account " + a.accountNo()
            + " takes manual entries: the receivables could not be reconciled", Map.of("accountNo", a.accountNo()));
      }
    }));
    String revenue = SalesCategoryAccount.REVENUE_ACCOUNT_ID.name();
    for (int i = 0; i < draft.size(LINES); i++) {
      String at = LINES + "[" + i + "]." + revenue;
      account(uow, rc, accounts, draft.get(LINES, i, revenue))
          .ifPresent(a -> warnType(draft, at, a, "REVENUE"));
    }
  }

  @Override
  public void validate(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    if (draft.id().isEmpty() && findSetup.execute(uow, rc.companyId()).isPresent()) {
      throw new ConflictException("SALES_SETUP_EXISTS", "The company already has a sales setup: change it instead");
    }
    Map<Long, Optional<AccountInfo>> accounts = new HashMap<>();
    HEADER_ACCOUNTS.keySet().forEach(field -> account(uow, rc, accounts, draft.get(field))
        .ifPresent(a -> checkPostable(v, field, a)));
    String category = SalesCategoryAccount.PRODUCT_CATEGORY_ID.name();
    String revenue = SalesCategoryAccount.REVENUE_ACCOUNT_ID.name();
    Set<Object> seen = new HashSet<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      String at = LINES + "[" + i + "].";
      Object categoryId = draft.get(LINES, i, category);
      if (categoryId != null && !seen.add(categoryId)) {
        v.add(at + category, "DUPLICATE_CATEGORY", "the category already has a revenue account in this setup");
      }
      account(uow, rc, accounts, draft.get(LINES, i, revenue)).ifPresent(a -> checkPostable(v, at + revenue, a));
    }
    String locationField = SalesSetup.DEFAULT_LOCATION_ID.name();
    if (draft.get(locationField) instanceof Long id && !id.equals(draft.stored(locationField))) {
      LocationInfo location = inventory.locations(uow, rc.companyId(), List.of(id)).get(id);
      if (location != null && !location.isEnabled()) {
        v.add(locationField, "LOCATION_DISABLED", "location " + location.code() + " is disabled",
            Validation.params("code", location.code()));
      } else if (location != null && !location.isSellable()) {
        v.add(locationField, "LOCATION_NOT_SELLABLE", "location " + location.code() + " doesn't sell",
            Validation.params("code", location.code()));
      }
    }
  }

  private Optional<AccountInfo> account(UnitOfWork uow, RequestContext rc, Map<Long, Optional<AccountInfo>> cache,
      Object id) {
    return id instanceof Long accountId
        ? cache.computeIfAbsent(accountId, k -> generalLedger.account(uow, rc.companyId(), k))
        : Optional.empty();
  }

  private static void checkPostable(Validation v, String field, AccountInfo a) {
    if (a.isHeading()) {
      v.add(field, "HEADING_ACCOUNT", "account " + a.accountNo() + " is a heading: it takes no postings",
          Validation.params("accountNo", a.accountNo()));
    }
    if (!a.isEnabled()) {
      v.add(field, "ACCOUNT_DISABLED", "account " + a.accountNo() + " is disabled",
          Validation.params("accountNo", a.accountNo()));
    }
  }

  private static void warnType(Draft draft, String field, AccountInfo a, String expected) {
    if (!a.accountType().equals(expected)) {
      draft.warn(field, "WRONG_ACCOUNT_TYPE", "account " + a.accountNo() + " is " + a.accountType() + ", not "
          + expected, Map.of("accountNo", a.accountNo(), "expected", expected, "actual", a.accountType()));
    }
  }
}
