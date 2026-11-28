package com.lesconstructionssapete.stempyerpserver.modules.users.dto;

import java.util.List;

/** GET /access/roles/{id}/permissions: what the role gives, by name. */
public record RolePermissions(long roleId, String code, int version, boolean allPermissions,
    List<PermissionView> permissions) {
}
