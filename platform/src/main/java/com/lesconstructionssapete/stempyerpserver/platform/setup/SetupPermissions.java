package com.lesconstructionssapete.stempyerpserver.platform.setup;

import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionPatterns;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;

/**
 * The {@code permissions} of a role row in a setup profile (user roles and
 * POS roles alike, docs/ARCHITECTURE.md §34.7): its names and patterns become
 * the declared permissions of the kind the role can hold, so the row then
 * goes through the role's ordinary form. What can't be given is left out
 * with a warning, never an error, so a profile still applies when a module
 * drops a permission; the shipped profiles are held to stricter rules by a
 * test.
 */
public final class SetupPermissions {

  private SetupPermissions() {
  }

  /**
   * {@code row} with its permissions expanded; {@code row} itself when it
   * lists none, or lists something other than texts (the form then refuses
   * it).
   *
   * @param pos whether the role is a POS role (POS permissions only) or a
   *     user role (back-office permissions only)
   * @param what "role" or "POS role", for the warnings
   */
  public static ObjectNode expand(ObjectNode row, PermissionRegistry registry, boolean pos, String what,
      SetupContext ctx) {
    JsonNode listed = row.get("permissions");
    if (listed == null || !listed.isArray()) {
      return row;
    }
    String label = what + " " + row.path("code").asText() + ": ";
    List<String> entries = new ArrayList<>();
    for (JsonNode p : listed) {
      if (!p.isTextual()) {
        return row;
      }
      String entry = p.textValue();
      if (PermissionPatterns.isPattern(entry)) {
        entries.add(entry);
      } else if (!registry.contains(entry)) {
        ctx.warn(label + "no module declares permission " + entry);
      } else if (PermissionRegistry.isPos(entry) != pos) {
        ctx.warn(label + entry + (pos ? " isn't a POS permission, left out" : " is a POS permission, left out"));
      } else {
        entries.add(entry);
      }
    }
    PermissionPatterns.Expansion expansion = PermissionPatterns.expand(entries,
        pos ? registry.posNames() : registry.backOfficeNames());
    expansion.unmatched().forEach(e -> ctx.warn(label + e + " matches no permission"));
    ArrayNode kept = row.arrayNode();
    expansion.names().forEach(kept::add);
    return (ObjectNode) row.deepCopy().set("permissions", kept);
  }
}
