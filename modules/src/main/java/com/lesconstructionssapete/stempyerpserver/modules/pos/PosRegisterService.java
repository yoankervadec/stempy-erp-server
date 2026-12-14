package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindOpenSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindStoreSiteOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.RegisterHasSessionsOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * A register's rules (docs/ARCHITECTURE.md §33.2):
 * <ul>
 * <li>its workstation is one of its store's site (workstationId:
 * WORKSTATION_OF_ANOTHER_STORE, a workstation without a site included); one
 * register per workstation is the field's unique key (ALREADY_EXISTS);</li>
 * <li>with a cash drawer it names its till account (cashAccountId:
 * CASH_ACCOUNT_REQUIRED), which takes postings (PosAccounts).</li>
 * </ul>
 * The store never changes; an unknown id is INVALID_REFERENCE, from the
 * generic checks. While a drawer session is open (§33.3), its workstation,
 * drawer and till account are locked: the session posts to them until it
 * closes. A register that ever had a session keeps its history: it can't be
 * deleted (disable it instead).
 */
public class PosRegisterService implements RecordRules {

  private final DevicesApi devices;
  private final GeneralLedgerApi generalLedger;
  private final FindStoreSiteOperation findStoreSite;
  private final RegisterHasSessionsOperation hasSessions;
  private final FindOpenSessionOperation findOpenSession;

  public PosRegisterService(DevicesApi devices, GeneralLedgerApi generalLedger,
      FindStoreSiteOperation findStoreSite, RegisterHasSessionsOperation hasSessions,
      FindOpenSessionOperation findOpenSession) {
    this.devices = devices;
    this.generalLedger = generalLedger;
    this.findStoreSite = findStoreSite;
    this.hasSessions = hasSessions;
    this.findOpenSession = findOpenSession;
  }

  @Override
  public Set<String> locked(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return row.get("id") instanceof Long id && findOpenSession.execute(uow,
        new FindOpenSessionOperation.Input(rc.companyId(), id, false)).isPresent()
        ? Set.of(PosRegister.WORKSTATION_ID.name(), PosRegister.HAS_CASH_DRAWER.name(),
            PosRegister.CASH_ACCOUNT_ID.name())
        : Set.of();
  }

  @Override
  public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return !(row.get("id") instanceof Long id)
        || !hasSessions.execute(uow, new RegisterHasSessionsOperation.Input(rc.companyId(), id));
  }

  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    String workstationField = PosRegister.WORKSTATION_ID.name();
    if (record.get(workstationField) instanceof Long workstationId
        && record.get(PosRegister.STORE_ID.name()) instanceof Long storeId) {
      Optional<Long> storeSite = findStoreSite.execute(uow, new FindStoreSiteOperation.Input(rc.companyId(),
          storeId));
      devices.workstationById(uow, rc.companyId(), workstationId)
          .filter(w -> storeSite.isPresent() && !storeSite.get().equals(w.siteId()))
          .ifPresent(w -> v.add(workstationField, "WORKSTATION_OF_ANOTHER_STORE", "workstation " + w.code()
              + " isn't at this register's store", Validation.params("code", w.code())));
    }
    String cashField = PosRegister.CASH_ACCOUNT_ID.name();
    if (!Boolean.FALSE.equals(record.get(PosRegister.HAS_CASH_DRAWER.name())) && record.get(cashField) == null) {
      v.add(cashField, "CASH_ACCOUNT_REQUIRED", "a register with a cash drawer names its till account");
    }
    PosAccounts.checkPostable(generalLedger, uow, rc.companyId(), record, cashField, v);
  }
}
