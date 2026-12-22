package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * A tender type's rules (docs/ARCHITECTURE.md §33.5):
 * <ul>
 * <li>flags left out on create follow the kind: cash is counted, opens the
 * drawer and gives change; a cheque is counted and opens the drawer; a card
 * is counted; gift cards, store credit and on account are neither; every
 * kind may be refunded on;</li>
 * <li>only cash gives change (givesChange: CHANGE_ONLY_CASH);</li>
 * <li>cash has no account of its own, it posts to the register's till
 * (glAccountId: CASH_HAS_NO_ACCOUNT); on account posts nothing, the
 * invoice's receivable staying open (glAccountId: NO_ACCOUNT_FOR_KIND, step
 * 7c1); every other kind needs one (glAccountId: ACCOUNT_REQUIRED) that
 * takes postings (PosAccounts);</li>
 * <li>a flag can't be cleared (REQUIRED).</li>
 * </ul>
 */
class TenderTypeRules implements RecordRules {

  private static final List<String> FLAGS = List.of(TenderType.IS_COUNTED.name(), TenderType.OPENS_DRAWER.name(),
      TenderType.GIVES_CHANGE.name(), TenderType.MAY_REFUND.name());

  private final GeneralLedgerApi generalLedger;

  TenderTypeRules(GeneralLedgerApi generalLedger) {
    this.generalLedger = generalLedger;
  }

  @Override
  public Map<String, Object> assignOnCreate(UnitOfWork uow, RequestContext rc, Map<String, Object> record) {
    TenderKind kind = kind(record);
    if (kind == null) {
      return Map.of();
    }
    Map<String, Object> out = new HashMap<>();
    out.put(TenderType.IS_COUNTED.name(), kind == TenderKind.CASH || kind == TenderKind.CHEQUE
        || kind == TenderKind.CARD);
    out.put(TenderType.OPENS_DRAWER.name(), kind == TenderKind.CASH || kind == TenderKind.CHEQUE);
    out.put(TenderType.GIVES_CHANGE.name(), kind == TenderKind.CASH);
    out.put(TenderType.MAY_REFUND.name(), true);
    return out;
  }

  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    for (String flag : FLAGS) {
      if (record.containsKey(flag) && record.get(flag) == null) {
        v.add(flag, "REQUIRED", "is required");
      }
    }
    TenderKind kind = kind(record);
    if (kind == null) {
      return;
    }
    if (kind != TenderKind.CASH && Boolean.TRUE.equals(record.get(TenderType.GIVES_CHANGE.name()))) {
      v.add(TenderType.GIVES_CHANGE.name(), "CHANGE_ONLY_CASH", "only cash gives change");
    }
    String account = TenderType.GL_ACCOUNT_ID.name();
    if (kind == TenderKind.CASH) {
      if (record.get(account) != null) {
        v.add(account, "CASH_HAS_NO_ACCOUNT", "cash posts to the register's till account: leave it empty");
      }
    } else if (kind == TenderKind.ON_ACCOUNT) {
      if (record.get(account) != null) {
        v.add(account, "NO_ACCOUNT_FOR_KIND", "a " + kind + " tender type posts nothing: leave it empty",
            Validation.params("kind", kind.name()));
      }
    } else if (record.get(account) == null) {
      v.add(account, "ACCOUNT_REQUIRED", "a " + kind + " tender type posts to its own account: name it",
          Validation.params("kind", kind.name()));
    } else {
      PosAccounts.checkPostable(generalLedger, uow, rc.companyId(), record, account, v);
    }
  }

  private static TenderKind kind(Map<String, Object> record) {
    Object kind = record.get(TenderType.KIND.name());
    if (kind instanceof TenderKind k) {
      return k;
    }
    if (kind instanceof String s) {
      try {
        return TenderKind.valueOf(s);
      } catch (IllegalArgumentException e) {
        return null;
      }
    }
    return null;
  }
}
