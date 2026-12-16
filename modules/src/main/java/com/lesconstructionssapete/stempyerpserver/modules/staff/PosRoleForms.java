package com.lesconstructionssapete.stempyerpserver.modules.staff;

import static com.lesconstructionssapete.stempyerpserver.platform.web.FormFields.bool;
import static com.lesconstructionssapete.stempyerpserver.platform.web.FormFields.requireObject;
import static com.lesconstructionssapete.stempyerpserver.platform.web.FormFields.text;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;

/**
 * Turns a POS role POST or PATCH body into checked values, as the user role
 * form does (every problem reported at once; PATCH: a field left out keeps its
 * value). {@code permissions} may only name declared POS permissions; the
 * limits (§32.7) are percentages from 0 to 100 with at most 2 decimals.
 */
final class PosRoleForms {

  private static final Pattern CODE = Pattern.compile(PosRole.CODE_PATTERN);
  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
  private static final Set<String> READ_ONLY = Set.of("id", "createdAt", "createdBy", "updatedAt", "updatedBy",
      "deletedAt");

  /**
   * @param version     set on change
   * @param permissions the new permission set; null: left as it is
   */
  record Result(PosRoleFields fields, Integer version, Set<String> permissions) {
  }

  private PosRoleForms() {
  }

  /**
   * @param base     the stored role (PATCH) or null (POST)
   * @param declared every permission the code declares
   */
  static Result parse(JsonNode body, PosRoleFields base, Set<String> declared) {
    requireObject(body);
    boolean creating = base == null;
    var v = Validation.check();
    String code = creating ? null : base.code();
    String name = creating ? null : base.name();
    boolean all = !creating && base.allPermissions();
    boolean enabled = creating || base.isEnabled();
    BigDecimal maxLine = creating ? BigDecimal.ZERO : base.maxLineDiscountPercent();
    BigDecimal maxDocument = creating ? BigDecimal.ZERO : base.maxDocumentDiscountPercent();
    boolean mayOverride = !creating && base.mayOverridePrice();
    BigDecimal maxOverride = creating ? BigDecimal.ZERO : base.maxPriceOverridePercent();
    boolean belowCost = !creating && base.maySellBelowCost();
    Integer version = null;
    Set<String> permissions = null;
    for (Map.Entry<String, JsonNode> e : body.properties()) {
      String f = e.getKey();
      JsonNode n = e.getValue();
      switch (f) {
        case "code" -> {
          if (creating) {
            code = text(v, f, n, false, code);
          } else {
            v.add(f, "READ_ONLY", "cannot be changed");
          }
        }
        case "name" -> name = text(v, f, n, false, name);
        case "allPermissions" -> all = bool(v, f, n, all);
        case "isEnabled" -> enabled = bool(v, f, n, enabled);
        case "maxLineDiscountPercent" -> maxLine = percent(v, f, n, maxLine);
        case "maxDocumentDiscountPercent" -> maxDocument = percent(v, f, n, maxDocument);
        case "mayOverridePrice" -> mayOverride = bool(v, f, n, mayOverride);
        case "maxPriceOverridePercent" -> maxOverride = percent(v, f, n, maxOverride);
        case "maySellBelowCost" -> belowCost = bool(v, f, n, belowCost);
        case "permissions" -> permissions = permissions(v, f, n, declared);
        case "version" -> version = version(v, n, creating);
        default -> v.add(f, READ_ONLY.contains(f) ? "READ_ONLY" : "UNKNOWN_FIELD",
            READ_ONLY.contains(f) ? "is set by the server" : "unknown field '" + f + "'");
      }
    }
    if (creating) {
      v.required("code", code).required("name", name);
      if (permissions == null) {
        permissions = Set.of();
      }
    } else if (!body.has("version")) {
      v.add("version", "REQUIRED", "send the version you last read");
    }
    if (creating && code != null && !CODE.matcher(code).matches()) {
      v.add("code", "INVALID_FORMAT",
          "upper-case letters, digits and '_', starting with a letter, at most 50 characters");
    }
    v.maxLength("name", name, 255);
    v.throwIfInvalid();
    return new Result(new PosRoleFields(code, name, all, maxLine, maxDocument, mayOverride, maxOverride, belowCost,
        enabled), version, permissions);
  }

  /** A limit's percentage: 0 to 100, at most 2 decimals, a number or a string; null is refused. */
  private static BigDecimal percent(Validation v, String field, JsonNode n, BigDecimal current) {
    BigDecimal p = null;
    try {
      p = n.isNumber() ? n.decimalValue() : n.isTextual() ? new BigDecimal(n.textValue().strip()) : null;
    } catch (NumberFormatException e) {
      p = null;
    }
    if (p == null) {
      v.add(field, n.isNull() ? "REQUIRED" : "INVALID_TYPE", n.isNull() ? "is required (0 for none)"
          : "must be a number such as 10 or \"12.5\"");
      return current;
    }
    int before = v.errors().size();
    v.min(field, p, BigDecimal.ZERO).max(field, p, HUNDRED).maxScale(field, p, 2);
    return v.errors().size() > before ? current : p;
  }

  private static Set<String> permissions(Validation v, String field, JsonNode n, Set<String> declared) {
    if (!n.isArray()) {
      v.add(field, "INVALID_TYPE", "must be a list of permission names");
      return null;
    }
    Set<String> out = new TreeSet<>();
    Set<String> unknown = new TreeSet<>();
    Set<String> backOffice = new TreeSet<>();
    for (JsonNode item : n) {
      if (!item.isTextual()) {
        v.add(field, "INVALID_TYPE", "must be a list of permission names");
        return null;
      }
      String name = item.textValue().strip();
      if (!declared.contains(name)) {
        unknown.add(name);
      } else if (!PermissionRegistry.isPos(name)) {
        backOffice.add(name);
      } else {
        out.add(name);
      }
    }
    if (!backOffice.isEmpty()) {
      v.add(field, "NOT_A_POS_PERMISSION", "a POS role gives POS permissions (pos.*) only: "
          + String.join(", ", backOffice), Validation.params("permissions", String.join(", ", backOffice)));
      return null;
    }
    if (!unknown.isEmpty()) {
      v.add(field, "UNKNOWN_PERMISSION", "not declared by any module: " + String.join(", ", unknown),
          Validation.params("permissions", String.join(", ", unknown)));
      return null;
    }
    return out;
  }

  private static Integer version(Validation v, JsonNode n, boolean creating) {
    if (creating) {
      v.add("version", "READ_ONLY", "is set by the server");
      return null;
    }
    if (n.isIntegralNumber() && n.canConvertToInt() && n.intValue() >= 0) {
      return n.intValue();
    }
    v.add("version", "INVALID_TYPE", "must be a whole number");
    return null;
  }
}
