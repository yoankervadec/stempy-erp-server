package com.lesconstructionssapete.stempyerpserver.modules.users.dto;

/**
 * A permission the code declares, for an administrator to pick. In a role's
 * list, {@code declared} false marks a stored name no module declares any
 * more (ignored when permissions are computed).
 */
public record PermissionView(String name, String description, boolean declared) {
}
