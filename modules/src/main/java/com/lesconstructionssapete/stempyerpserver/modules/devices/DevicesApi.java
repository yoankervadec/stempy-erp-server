package com.lesconstructionssapete.stempyerpserver.modules.devices;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * What other modules ask about the computer a request comes from
 * (docs/ARCHITECTURE.md §36.4): PIN sign-in and the POS require a paired,
 * enabled workstation. Registered by DevicesModule.
 */
public interface DevicesApi {

  /**
   * A live workstation of the company whose key this is, enabled or not;
   * empty for no key, an unknown or a revoked one. Records that it was seen
   * (at most every few minutes), in the caller's transaction.
   *
   * @param deviceKey the X-Device-Key header as sent, or null
   */
  Optional<PairedWorkstation> workstation(UnitOfWork uow, long companyId, String deviceKey);

  /** A workstation found by its key. */
  record PairedWorkstation(long id, long companyId, String code, boolean isEnabled) {
  }
}
