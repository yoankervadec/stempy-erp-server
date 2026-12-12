package com.lesconstructionssapete.stempyerpserver.platform.security;

import java.util.Optional;
import java.util.Set;

/**
 * What the employee of a POS session may do in the POS now
 * (docs/ARCHITECTURE.md §37.6). Implemented by the pos module and published
 * in the ServiceRegistry; the platform's AuthFilter asks on every request
 * made with a POS session, and adds the answer to the account's back-office
 * permissions.
 */
public interface EmployeeAccess {

  /**
   * The employee's POS permissions, or empty when the session must end: the
   * employee is disabled or gone, lost their POS role or the right to sign
   * in, may no longer work at the workstation's store, or the account is no
   * longer that store's account. Runs in a transaction of its own.
   *
   * @param userId the store account the POS session belongs to
   */
  Optional<Set<String>> posPermissions(long userId, long companyId, long employeeId, long workstationId);
}
