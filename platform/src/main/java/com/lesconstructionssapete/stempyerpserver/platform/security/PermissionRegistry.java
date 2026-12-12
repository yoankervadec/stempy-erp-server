package com.lesconstructionssapete.stempyerpserver.platform.security;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;

/**
 * Every permission the code knows about. Modules declare theirs in
 * ERPModule.registerPermissions; the code is the single source of truth, and
 * grants stored in the database are matched against it by name.
 *
 * Names are lowercase dot-separated segments, camelCase inside a segment, at
 * least three segments:
 *
 * <pre>
 * &lt;module&gt;.&lt;resource&gt;.&lt;action&gt;                  masterdata.product.read, sales.order.post
 * &lt;module&gt;.&lt;resource&gt;.field.&lt;field&gt;.read|write  masterdata.product.field.unitAmount.read
 * </pre>
 *
 * Never rename a permission casually: grants are stored by name, so a rename
 * silently revokes it everywhere. Rename through a Flyway data migration.
 *
 * A name starting with {@code pos.} is a POS permission (docs/ARCHITECTURE.md
 * §37.2): only POS roles grant it, never a user role or override; every other
 * name is a back-office permission.
 *
 * Lifecycle: declare at startup, freeze(), then read-only and thread-safe.
 */
public final class PermissionRegistry {

  private static final Pattern NAME = Pattern.compile("[a-z][a-zA-Z0-9]*(\\.[a-z][a-zA-Z0-9]*){2,}");
  private static final String FIELD = ".field.";
  private static final String POS = "pos.";

  /** @param description shown to administrators, e.g. "View products" */
  public record Permission(String name, String description) {
    public Permission {
      Objects.requireNonNull(name, "name");
      Objects.requireNonNull(description, "description");
    }
  }

  private final Map<String, Permission> byName = new LinkedHashMap<>();
  private volatile boolean frozen;
  private volatile Set<String> backOffice;
  private volatile Set<String> pos;

  public PermissionRegistry declare(String name, String description) {
    if (frozen) {
      throw new IllegalStateException("PermissionRegistry is frozen; declare permissions in registerPermissions()");
    }
    if (name == null || !NAME.matcher(name).matches()) {
      throw new IllegalArgumentException("Invalid permission name '" + name
          + "': expected lowercase dot-separated segments like masterdata.product.read");
    }
    if (byName.putIfAbsent(name, new Permission(name, description)) != null) {
      throw new IllegalStateException("Permission declared twice: " + name);
    }
    return this;
  }

  /**
   * The four permissions EntityEndpoints checks for an entity:
   * {prefix}.read, .create, .update, .delete.
   *
   * @param things plural, lowercase, for the descriptions ("products")
   */
  public PermissionRegistry declareEntity(String prefix, String things) {
    return declareEntity(prefix, things, Action.values());
  }

  /**
   * Only some of them, matching the actions given to
   * {@code EntityEndpoints.register}: records that are disabled, never
   * deleted, take READ, CREATE, UPDATE.
   */
  public PermissionRegistry declareEntity(String prefix, String things, Action... actions) {
    for (Action action : actions) {
      declare(action.permission(prefix), switch (action) {
        case READ -> "View ";
        case CREATE -> "Create ";
        case UPDATE -> "Change ";
        case DELETE -> "Delete ";
      } + things);
    }
    return this;
  }

  /**
   * {resource}.field.{group}.read: what a field's Field.readPermission names
   * to hide it (docs/ARCHITECTURE.md §16.3). {@code group} is one field's
   * name or a name for several fields hidden for the same reason ("cost"),
   * on one entity or several.
   */
  public static String fieldRead(String resource, String group) {
    return resource + FIELD + group + ".read";
  }

  /** {resource}.field.{group}.write, as {@link #fieldRead} for Field.writePermission. */
  public static String fieldWrite(String resource, String group) {
    return resource + FIELD + group + ".write";
  }

  /** Declares {@link #fieldRead}{@code (resource, group)}. */
  public PermissionRegistry declareFieldRead(String resource, String group, String description) {
    return declare(fieldRead(resource, group), description);
  }

  /** Declares {@link #fieldWrite}{@code (resource, group)}. */
  public PermissionRegistry declareFieldWrite(String resource, String group, String description) {
    return declare(fieldWrite(resource, group), description);
  }

  /** Whether {@code name} is a field permission ({resource}.field.{group}.read or .write). */
  public static boolean isFieldPermission(String name) {
    return name.contains(FIELD) && (name.endsWith(".read") || name.endsWith(".write"));
  }

  /**
   * The resource a permission belongs to, for an administrator's list:
   * "masterdata.product" for masterdata.product.read and for
   * masterdata.product.field.cost.read alike.
   */
  public static String group(String name) {
    if (isFieldPermission(name)) {
      return name.substring(0, name.indexOf(FIELD));
    }
    int last = name.lastIndexOf('.');
    return last < 0 ? name : name.substring(0, last);
  }

  /** Whether {@code name} is a POS permission: granted by POS roles only. */
  public static boolean isPos(String name) {
    return name.startsWith(POS);
  }

  public void freeze() {
    backOffice = split(false);
    pos = split(true);
    frozen = true;
  }

  /** Every declared back-office permission: what user roles and overrides can name. */
  public Set<String> backOfficeNames() {
    Set<String> s = backOffice;
    return s != null ? s : split(false);
  }

  /** Every declared POS permission: what POS roles can name. */
  public Set<String> posNames() {
    Set<String> s = pos;
    return s != null ? s : split(true);
  }

  private Set<String> split(boolean posOnes) {
    Set<String> out = new LinkedHashSet<>();
    for (String name : byName.keySet()) {
      if (isPos(name) == posOnes) {
        out.add(name);
      }
    }
    return Collections.unmodifiableSet(out);
  }

  public boolean contains(String name) {
    return byName.containsKey(name);
  }

  public Collection<Permission> all() {
    return Collections.unmodifiableCollection(byName.values());
  }

  public Set<String> names() {
    return Collections.unmodifiableSet(byName.keySet());
  }
}
