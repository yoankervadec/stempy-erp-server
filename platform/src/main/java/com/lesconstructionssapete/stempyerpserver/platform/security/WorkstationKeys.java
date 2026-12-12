package com.lesconstructionssapete.stempyerpserver.platform.security;

import java.util.Optional;

/**
 * Resolves a device key (X-Device-Key, DeviceKeys) to the workstation it is
 * paired to, in a company (docs/ARCHITECTURE.md §36.4, §37). Implemented by
 * the devices module and published in the ServiceRegistry, for the
 * AuthFilter: a POS session is bound to one workstation, and its requests must
 * come from that computer.
 */
public interface WorkstationKeys {

  /**
   * The id of the company's live, enabled workstation paired to this key;
   * empty for no key, an unknown or a revoked one, or a disabled
   * workstation. Runs in a transaction of its own, and records that the
   * workstation was seen (at most every few minutes).
   *
   * @param deviceKey the header as sent, or null
   */
  Optional<Long> workstationId(long companyId, String deviceKey);
}
