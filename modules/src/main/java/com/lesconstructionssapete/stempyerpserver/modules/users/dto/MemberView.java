package com.lesconstructionssapete.stempyerpserver.modules.users.dto;

import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.users.OverrideEffect;
import com.lesconstructionssapete.stempyerpserver.modules.users.RoleRepository.RoleRef;

/**
 * One user's access to one company: the request's, or each target of a
 * cross-company change.
 *
 * @param userEnabled the account's own flag (a disabled user can't log in at all)
 * @param isEnabled   the membership's: whether they may work in this company
 * @param roles       their roles here, disabled ones included
 * @param overrides   permission -> GRANT or DENY
 * @param permissions what that gives them here now, sorted; empty when either flag is off
 */
public record MemberView(long companyId, long userId, String userNo, String name, boolean userEnabled, boolean isEnabled,
    List<RoleRef> roles, Map<String, OverrideEffect> overrides, List<String> permissions) {
}
