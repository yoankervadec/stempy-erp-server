package com.lesconstructionssapete.stempyerpserver.modules.users.dto;

import java.util.List;

/**
 * A permission the code declares, for an administrator to pick. In a role's
 * list, {@code declared} false marks a stored name no module declares any
 * more (ignored when permissions are computed).
 *
 * @param group  the resource it belongs to, to list it with that resource's
 *               others: "masterdata.product" for masterdata.product.read and
 *               masterdata.product.field.cost.read (PermissionRegistry.group)
 * @param field  whether it is a field permission (hides fields, not actions)
 * @param fields for a field permission, the fields it covers, as
 *               "entity.field"; empty otherwise
 */
public record PermissionView(String name, String description, boolean declared, String group, boolean field,
    List<String> fields) {

  public PermissionView {
    fields = List.copyOf(fields);
  }
}
