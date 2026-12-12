package com.lesconstructionssapete.stempyerpserver.modules.users;

import static com.lesconstructionssapete.stempyerpserver.platform.web.FormFields.bool;
import static com.lesconstructionssapete.stempyerpserver.platform.web.FormFields.requireObject;
import static com.lesconstructionssapete.stempyerpserver.platform.web.FormFields.text;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;

/**
 * Turns the access admin request bodies (users, roles, members, the
 * cross-company actions) into checked values: every field is type-checked
 * and every problem is reported at once. Rules that need the database
 * (unique codes, existing roles and companies) are the operations' and the
 * services'.
 *
 * PATCH semantics: a field left out keeps its value.
 */
final class AccessForms {

  static final Pattern USER_NO = Pattern.compile(User.USER_NO_PATTERN);
  static final Pattern ROLE_CODE = Pattern.compile(Role.CODE_PATTERN);

  /** Sent back by the API, never accepted. */
  private static final Set<String> READ_ONLY = Set.of("id", "createdAt", "createdBy", "updatedAt", "updatedBy",
      "deletedAt");

  /** A parsed user POST or PATCH body; {@code version} is set on change. */
  record UserResult(UserFields fields, Integer version) {
  }

  /**
   * A parsed role POST or PATCH body.
   *
   * @param permissions the role's new permission set; null: left as it is
   */
  record RoleResult(RoleFields fields, Integer version, Set<String> permissions) {
  }

  /**
   * A parsed member PUT body. Each part replaces what is stored; null: left
   * as it is.
   *
   * @param roles     role codes
   * @param overrides permission -> GRANT or DENY
   */
  record MemberResult(Boolean isEnabled, Set<String> roles, Map<String, OverrideEffect> overrides) {
  }

  /** A parsed assign-role body: one role code, given in each company. */
  record AssignRoleResult(String role, Set<Long> companies) {
  }

  /** A parsed copy-access body: a member's roles and overrides in {@code from}, copied to each of {@code to}. */
  record CopyAccessResult(long from, Set<Long> to) {
  }

  private AccessForms() {
  }

  /** @param base the stored account (PATCH) or null (POST) */
  static UserResult user(JsonNode body, UserFields base) {
    requireObject(body);
    boolean creating = base == null;
    var v = Validation.check();
    String userNo = creating ? null : base.userNo();
    String name = creating ? null : base.name();
    boolean enabled = creating || base.isEnabled();
    Integer version = null;
    for (Map.Entry<String, JsonNode> e : body.properties()) {
      String f = e.getKey();
      JsonNode n = e.getValue();
      switch (f) {
        case "userNo" -> {
          if (creating) {
            userNo = text(v, f, n, false, userNo);
          } else {
            v.add(f, "READ_ONLY", "cannot be changed");
          }
        }
        case "name" -> name = text(v, f, n, false, name);
        case "isEnabled" -> enabled = bool(v, f, n, enabled);
        case "version" -> version = version(v, n, creating);
        default -> unknown(v, f);
      }
    }
    if (creating) {
      v.required("userNo", userNo).required("name", name);
    } else if (!body.has("version")) {
      v.add("version", "REQUIRED", "send the version you last read");
    }
    if (creating && userNo != null && !USER_NO.matcher(userNo).matches()) {
      v.add("userNo", "INVALID_FORMAT",
          "letters, digits, '.', '_', '-' and '@', starting with a letter or digit, at most 50 characters");
    }
    v.maxLength("name", name, 255);
    v.throwIfInvalid();
    return new UserResult(new UserFields(userNo, name, enabled), version);
  }

  /**
   * @param base     the stored role (PATCH) or null (POST)
   * @param declared every permission the code declares
   */
  static RoleResult role(JsonNode body, RoleFields base, Set<String> declared) {
    requireObject(body);
    boolean creating = base == null;
    var v = Validation.check();
    String code = creating ? null : base.code();
    String name = creating ? null : base.name();
    String description = creating ? null : base.description();
    boolean all = !creating && base.allPermissions();
    boolean enabled = creating || base.isEnabled();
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
        case "description" -> description = text(v, f, n, true, description);
        case "allPermissions" -> all = bool(v, f, n, all);
        case "isEnabled" -> enabled = bool(v, f, n, enabled);
        case "permissions" -> permissions = permissions(v, f, n, declared);
        case "version" -> version = version(v, n, creating);
        default -> unknown(v, f);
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
    if (creating && code != null && !ROLE_CODE.matcher(code).matches()) {
      v.add("code", "INVALID_FORMAT",
          "upper-case letters, digits and '_', starting with a letter, at most 50 characters");
    }
    v.maxLength("name", name, 255).maxLength("description", description, 255);
    v.throwIfInvalid();
    return new RoleResult(new RoleFields(code, name, description, all, enabled), version, permissions);
  }

  /** @param declared every permission the code declares */
  static MemberResult member(JsonNode body, Set<String> declared) {
    requireObject(body);
    var v = Validation.check();
    Boolean enabled = null;
    Set<String> roles = null;
    Map<String, OverrideEffect> overrides = null;
    for (Map.Entry<String, JsonNode> e : body.properties()) {
      String f = e.getKey();
      JsonNode n = e.getValue();
      switch (f) {
        case "isEnabled" -> enabled = bool(v, f, n, false);
        case "roles" -> roles = roleCodes(v, f, n);
        case "overrides" -> overrides = overrides(v, f, n, declared);
        default -> v.add(f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
      }
    }
    if (enabled == null && roles == null && overrides == null && v.isValid()) {
      v.add("isEnabled", "REQUIRED", "send at least one of isEnabled, roles, overrides");
    }
    v.throwIfInvalid();
    return new MemberResult(enabled, roles, overrides);
  }

  /** {role, companies}: both required. */
  static AssignRoleResult assignRole(JsonNode body) {
    requireObject(body);
    var v = Validation.check();
    String role = null;
    Set<Long> companies = null;
    for (Map.Entry<String, JsonNode> e : body.properties()) {
      String f = e.getKey();
      JsonNode n = e.getValue();
      switch (f) {
        case "role" -> role = text(v, f, n, false, null);
        case "companies" -> companies = companyIds(v, f, n);
        default -> v.add(f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
      }
    }
    v.required("role", role).required("companies", companies);
    v.throwIfInvalid();
    return new AssignRoleResult(role.strip().toUpperCase(Locale.ROOT), companies);
  }

  /** {from, to}: both required, and {@code to} may not include {@code from}. */
  static CopyAccessResult copyAccess(JsonNode body) {
    requireObject(body);
    var v = Validation.check();
    Long from = null;
    Set<Long> to = null;
    for (Map.Entry<String, JsonNode> e : body.properties()) {
      String f = e.getKey();
      JsonNode n = e.getValue();
      switch (f) {
        case "from" -> from = companyId(v, f, n);
        case "to" -> to = companyIds(v, f, n);
        default -> v.add(f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
      }
    }
    v.required("from", from).required("to", to);
    if (from != null && to != null && to.contains(from)) {
      v.add("to", "SAME_COMPANY", "can't include the company copied from", Validation.params("company", from));
    }
    v.throwIfInvalid();
    return new CopyAccessResult(from, to);
  }

  // ---- values ----

  private static Long companyId(Validation v, String field, JsonNode n) {
    if (n.isIntegralNumber() && n.canConvertToLong() && n.longValue() > 0) {
      return n.longValue();
    }
    v.add(field, "INVALID_TYPE", "must be a company id");
    return null;
  }

  /** A non-empty list of company ids, sorted, without repeats. */
  private static Set<Long> companyIds(Validation v, String field, JsonNode n) {
    if (!n.isArray() || n.isEmpty()) {
      v.add(field, "INVALID_TYPE", "must be a non-empty list of company ids");
      return null;
    }
    Set<Long> out = new TreeSet<>();
    for (JsonNode item : n) {
      if (!(item.isIntegralNumber() && item.canConvertToLong() && item.longValue() > 0)) {
        v.add(field, "INVALID_TYPE", "must be a non-empty list of company ids");
        return null;
      }
      out.add(item.longValue());
    }
    return out;
  }

  private static Set<String> permissions(Validation v, String field, JsonNode n, Set<String> declared) {
    if (!n.isArray()) {
      v.add(field, "INVALID_TYPE", "must be a list of permission names");
      return null;
    }
    Set<String> out = new TreeSet<>();
    Set<String> unknown = new TreeSet<>();
    for (JsonNode item : n) {
      if (!item.isTextual()) {
        v.add(field, "INVALID_TYPE", "must be a list of permission names");
        return null;
      }
      String name = item.textValue().strip();
      (declared.contains(name) ? out : unknown).add(name);
    }
    if (posOnes(v, field, out)) {
      return null;
    }
    if (!unknown.isEmpty()) {
      v.add(field, "UNKNOWN_PERMISSION", "not declared by any module: " + String.join(", ", unknown),
          Validation.params("permissions", String.join(", ", unknown)));
      return null;
    }
    return out;
  }

  private static Set<String> roleCodes(Validation v, String field, JsonNode n) {
    if (!n.isArray()) {
      v.add(field, "INVALID_TYPE", "must be a list of role codes");
      return null;
    }
    Set<String> out = new LinkedHashSet<>();
    for (JsonNode item : n) {
      if (!item.isTextual() || item.textValue().isBlank()) {
        v.add(field, "INVALID_TYPE", "must be a list of role codes");
        return null;
      }
      out.add(item.textValue().strip().toUpperCase(Locale.ROOT));
    }
    return out;
  }

  /** The effect named, case and spaces aside; null for anything else. */
  private static OverrideEffect effect(String text) {
    String name = text.strip().toUpperCase(Locale.ROOT);
    for (OverrideEffect e : OverrideEffect.values()) {
      if (e.name().equals(name)) {
        return e;
      }
    }
    return null;
  }

  private static Map<String, OverrideEffect> overrides(Validation v, String field, JsonNode n,
      Set<String> declared) {
    if (!n.isObject()) {
      v.add(field, "INVALID_TYPE", "must be an object of permission name -> \"GRANT\" or \"DENY\"");
      return null;
    }
    Map<String, OverrideEffect> out = new TreeMap<>();
    Set<String> unknown = new TreeSet<>();
    for (Map.Entry<String, JsonNode> e : n.properties()) {
      OverrideEffect effect = e.getValue().isTextual() ? effect(e.getValue().textValue()) : null;
      if (effect == null) {
        v.add(field, "INVALID_VALUE", "each value must be \"GRANT\" or \"DENY\"");
        return null;
      }
      if (!declared.contains(e.getKey())) {
        unknown.add(e.getKey());
      }
      out.put(e.getKey(), effect);
    }
    if (posOnes(v, field, out.keySet())) {
      return null;
    }
    if (!unknown.isEmpty()) {
      v.add(field, "UNKNOWN_PERMISSION", "not declared by any module: " + String.join(", ", unknown),
          Validation.params("permissions", String.join(", ", unknown)));
      return null;
    }
    return out;
  }


  /** Reports the POS permissions named (docs/ARCHITECTURE.md §37.2): POS roles grant them, not users. */
  private static boolean posOnes(Validation v, String field, Set<String> names) {
    Set<String> pos = new TreeSet<>();
    for (String name : names) {
      if (PermissionRegistry.isPos(name)) {
        pos.add(name);
      }
    }
    if (pos.isEmpty()) {
      return false;
    }
    v.add(field, "NOT_A_BACK_OFFICE_PERMISSION", "POS permissions are given by POS roles: " + String.join(", ", pos),
        Validation.params("permissions", String.join(", ", pos)));
    return true;
  }

  private static void unknown(Validation v, String f) {
    v.add(f, READ_ONLY.contains(f) ? "READ_ONLY" : "UNKNOWN_FIELD",
        READ_ONLY.contains(f) ? "is set by the server" : "unknown field '" + f + "'");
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
