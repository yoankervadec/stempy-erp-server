package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.AccountInfo;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindSetupIdOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.Draft;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The inventory setup's rules (docs/ARCHITECTURE.md §30.9), on the whole
 * setup as it would be saved, as the sales setup's (§28.6):
 * <ul>
 * <li>one live setup per company (409 INVENTORY_SETUP_EXISTS);</li>
 * <li>every account named takes postings: not a heading (HEADING_ACCOUNT),
 * enabled (ACCOUNT_DISABLED); an unknown id is INVALID_REFERENCE, from the
 * generic checks;</li>
 * <li>each product category once (DUPLICATE_CATEGORY);</li>
 * <li>warnings, which don't stop a save: an account of an unexpected type
 * (inventory an asset, cost of goods sold and adjustments expenses, the
 * opening balance account equity: WRONG_ACCOUNT_TYPE), an inventory account
 * that people may post to by hand (NOT_A_CONTROL_ACCOUNT: the ledger
 * couldn't be reconciled to it, §13).</li>
 * </ul>
 */
public class InventorySetupService implements DocumentRules {

  static final String LINES = InventorySetup.CATEGORY_ACCOUNTS_REL.name();

  /** Each header account and the type it should have. */
  private static final Map<String, String> HEADER_ACCOUNTS = new LinkedHashMap<>();

  static {
    HEADER_ACCOUNTS.put(InventorySetup.INVENTORY_ACCOUNT_ID.name(), "ASSET");
    HEADER_ACCOUNTS.put(InventorySetup.COGS_ACCOUNT_ID.name(), "EXPENSE");
    HEADER_ACCOUNTS.put(InventorySetup.ADJUSTMENT_ACCOUNT_ID.name(), "EXPENSE");
    HEADER_ACCOUNTS.put(InventorySetup.OPENING_ACCOUNT_ID.name(), "EQUITY");
  }

  /** Each line account and the type it should have. */
  private static final Map<String, String> LINE_ACCOUNTS = new LinkedHashMap<>();

  static {
    LINE_ACCOUNTS.put(InventoryCategoryAccount.INVENTORY_ACCOUNT_ID.name(), "ASSET");
    LINE_ACCOUNTS.put(InventoryCategoryAccount.COGS_ACCOUNT_ID.name(), "EXPENSE");
    LINE_ACCOUNTS.put(InventoryCategoryAccount.ADJUSTMENT_ACCOUNT_ID.name(), "EXPENSE");
  }

  private final GeneralLedgerApi generalLedger;
  private final FindSetupIdOperation findSetup;

  InventorySetupService(GeneralLedgerApi generalLedger, FindSetupIdOperation findSetup) {
    this.generalLedger = generalLedger;
    this.findSetup = findSetup;
  }

  /** Warnings only: an unexpected account type, an inventory account open to manual entries. */
  @Override
  public void calculate(UnitOfWork uow, RequestContext rc, Draft draft) {
    Map<Long, Optional<AccountInfo>> accounts = new HashMap<>();
    HEADER_ACCOUNTS.forEach((field, expected) -> account(uow, rc, accounts, draft.get(field)).ifPresent(a -> {
      warnType(draft, field, a, expected);
      if (field.equals(InventorySetup.INVENTORY_ACCOUNT_ID.name())) {
        warnManual(draft, field, a);
      }
    }));
    for (int i = 0; i < draft.size(LINES); i++) {
      int index = i;
      LINE_ACCOUNTS.forEach((field, expected) -> {
        String at = LINES + "[" + index + "]." + field;
        account(uow, rc, accounts, draft.get(LINES, index, field)).ifPresent(a -> {
          warnType(draft, at, a, expected);
          if (field.equals(InventoryCategoryAccount.INVENTORY_ACCOUNT_ID.name())) {
            warnManual(draft, at, a);
          }
        });
      });
    }
  }

  private static void warnManual(Draft draft, String field, AccountInfo a) {
    if (a.manualPosting()) {
      draft.warn(field, "NOT_A_CONTROL_ACCOUNT", "account " + a.accountNo()
          + " takes manual entries: the stock ledger could not be reconciled to it",
          Map.of("accountNo", a.accountNo()));
    }
  }

  @Override
  public void validate(UnitOfWork uow, RequestContext rc, Draft draft, Validation v) {
    if (draft.id().isEmpty() && findSetup.execute(uow, rc.companyId()).isPresent()) {
      throw new ConflictException("INVENTORY_SETUP_EXISTS",
          "The company already has an inventory setup: change it instead");
    }
    Map<Long, Optional<AccountInfo>> accounts = new HashMap<>();
    HEADER_ACCOUNTS.keySet().forEach(field -> account(uow, rc, accounts, draft.get(field))
        .ifPresent(a -> checkPostable(v, field, a)));
    String category = InventoryCategoryAccount.PRODUCT_CATEGORY_ID.name();
    Set<Object> seen = new HashSet<>();
    for (int i = 0; i < draft.size(LINES); i++) {
      String at = LINES + "[" + i + "].";
      Object categoryId = draft.get(LINES, i, category);
      if (categoryId != null && !seen.add(categoryId)) {
        v.add(at + category, "DUPLICATE_CATEGORY", "the category already has its accounts in this setup");
      }
      for (String field : LINE_ACCOUNTS.keySet()) {
        account(uow, rc, accounts, draft.get(LINES, i, field)).ifPresent(a -> checkPostable(v, at + field, a));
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
