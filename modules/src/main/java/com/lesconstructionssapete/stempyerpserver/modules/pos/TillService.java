package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesApi;
import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesApi.PairedWorkstation;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.DimensionValueInfo;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.StoredSession;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository.TillRegister;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindOpenSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindTillOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ForbiddenException;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The till a request works at (docs/ARCHITECTURE.md §33.3, §33.4), for the
 * drawer and the cart alike: the register of the request's workstation (its
 * X-Device-Key, which the AuthFilter matched to the POS session), the POS
 * session's employee, and the register's open drawer session. In the
 * caller's transaction.
 */
public class TillService {

  /** The workstation of the request and the register on it. */
  public record Till(PairedWorkstation workstation, TillRegister register) {
  }

  private final DevicesApi devices;
  private final GeneralLedgerApi generalLedger;
  private final FindTillOperation findTill;
  private final FindOpenSessionOperation findOpenSession;

  public TillService(DevicesApi devices, GeneralLedgerApi generalLedger, FindTillOperation findTill,
      FindOpenSessionOperation findOpenSession) {
    this.devices = devices;
    this.generalLedger = generalLedger;
    this.findTill = findTill;
    this.findOpenSession = findOpenSession;
  }

  /**
   * 403 POS_SESSION_REQUIRED without a POS session, 403 DEVICE_NOT_PAIRED
   * without a paired workstation, 409 NOT_A_REGISTER (param code) when no
   * register stands on it. lock: the register row FOR UPDATE.
   */
  public Till till(UnitOfWork uow, RequestContext rc, String deviceKey, boolean lock) {
    employee(rc);
    PairedWorkstation workstation = (deviceKey == null ? Optional.<PairedWorkstation>empty()
        : devices.workstation(uow, rc.companyId(), deviceKey))
        .orElseThrow(() -> new ForbiddenException("DEVICE_NOT_PAIRED",
            "This computer is not paired to a workstation of this company"));
    TillRegister register = findTill.execute(uow, new FindTillOperation.Input(rc.companyId(), workstation.id(),
        lock)).orElseThrow(() -> (ConflictException) new ConflictException("NOT_A_REGISTER", "Workstation "
            + workstation.code() + " is no register's").param("code", workstation.code()));
    return new Till(workstation, register);
  }

  /** The POS session's employee: 403 POS_SESSION_REQUIRED with a user's session. */
  public long employee(RequestContext rc) {
    if (rc.employeeId() == null) {
      throw new ForbiddenException("POS_SESSION_REQUIRED", "Sign in to the POS with a staff ID and PIN first");
    }
    return rc.employeeId();
  }

  /**
   * The store's dimension for the entries the POS posts (§33.2): its STORE
   * value's dimension and value codes, as a journal line takes them; none
   * when the store names no value, or one disabled or deleted since.
   */
  public Map<String, String> storeDimensions(UnitOfWork uow, RequestContext rc, TillRegister register) {
    if (register.storeDimensionValueId() == null) {
      return Map.of();
    }
    return generalLedger.dimensionValue(uow, rc.companyId(), register.storeDimensionValueId())
        .filter(DimensionValueInfo::isUsable)
        .map(v -> Map.of(v.dimensionCode(), v.valueCode())).orElse(Map.of());
  }

  /** The register's open drawer session, if any; lock: FOR UPDATE. */
  public Optional<StoredSession> findOpenSession(UnitOfWork uow, RequestContext rc, TillRegister register,
      boolean lock) {
    return findOpenSession.execute(uow, new FindOpenSessionOperation.Input(rc.companyId(), register.id(), lock));
  }

  /** The register's open drawer session: 409 NO_OPEN_SESSION without one. */
  public StoredSession openSession(UnitOfWork uow, RequestContext rc, TillRegister register, boolean lock) {
    return findOpenSession(uow, rc, register, lock).orElseThrow(() -> new ConflictException("NO_OPEN_SESSION",
        "Register " + register.code() + " has no open drawer session: open it first"));
  }
}
