package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A screen the client builds itself, for something that is neither an entity
 * nor a report (docs/ARCHITECTURE.md §23.12): the company's members, later
 * dashboards. GET /meta lists it in its module's menu group to callers holding
 * its permission, with what they can do there and every text it shows, so the
 * client has no words of its own. The module serves the routes itself, and
 * they check everything again.
 *
 * <pre>
 * Screen.of("accessMember", "/access/members").permission("users.access.read")
 *     .capability("manage", "users.access.manage")
 *     .texts("userNo", "name", "roles", "overrides")
 *     .values("effect", "GRANT", "DENY")
 * </pre>
 *
 * Labels (LabelKeys): "screen.{key}", each text "screen.{key}.text.{name}"
 * (else "field.{name}"), each value "screen.{key}.value.{list}.{value}";
 * ModuleHost refuses to start when one is missing.
 */
public final class Screen {

  private static final String NAME = "[a-z][A-Za-z0-9]*";

  private final String key;
  private final String path;
  private List<String> permissions;
  private final Map<String, String> capabilities = new LinkedHashMap<>();
  private final Set<String> texts = new LinkedHashSet<>();
  private final Map<String, List<String>> values = new LinkedHashMap<>();

  private Screen(String key, String path) {
    if (key == null || !key.matches(NAME)) {
      throw new IllegalArgumentException("Invalid screen key: " + key);
    }
    if (path == null || !path.matches("(/[a-z][a-z0-9-]*)+")) {
      throw new IllegalArgumentException(key + ": path like /access/members expected, got " + path);
    }
    this.key = key;
    this.path = path;
  }

  /** @param path where the screen's routes start, for the client */
  public static Screen of(String key, String path) {
    return new Screen(key, path);
  }

  /**
   * What a caller needs to see the screen at all: any one of these (the
   * scheduler's screen serves company schedules to some callers, install-wide
   * ones to others).
   */
  public Screen permission(String... anyOf) {
    if (anyOf.length == 0) {
      throw new IllegalArgumentException(key + ": a permission is needed");
    }
    this.permissions = List.of(anyOf); // rejects nulls
    return this;
  }

  /** Something the screen lets some callers do, sent as "can": {name: true|false}. */
  public Screen capability(String name, String permission) {
    requireName(name, "capability");
    if (capabilities.putIfAbsent(name, Objects.requireNonNull(permission, "permission")) != null) {
      throw new IllegalArgumentException(key + ": capability " + name + " declared twice");
    }
    return this;
  }

  /** Texts the screen shows: headings, field labels, button labels. */
  public Screen texts(String... names) {
    for (String n : names) {
      requireName(n, "text");
      if (!texts.add(n)) {
        throw new IllegalArgumentException(key + ": text " + n + " declared twice");
      }
    }
    return this;
  }

  /** A list of values the screen shows by label ("effect": GRANT, DENY). */
  public Screen values(String list, String... codes) {
    requireName(list, "value list");
    if (codes.length == 0 || values.putIfAbsent(list, List.of(codes)) != null) {
      throw new IllegalArgumentException(key + ": value list " + list + " is empty or declared twice");
    }
    return this;
  }

  void check() {
    if (permissions == null) {
      throw new IllegalStateException("Screen " + key + " has no permission");
    }
  }

  public String key() {
    return key;
  }

  public String path() {
    return path;
  }

  /** Any one of them lets a caller see the screen. */
  public List<String> permissions() {
    return permissions;
  }

  public Map<String, String> capabilities() {
    return Collections.unmodifiableMap(capabilities);
  }

  public Set<String> texts() {
    return Collections.unmodifiableSet(texts);
  }

  public Map<String, List<String>> values() {
    return Collections.unmodifiableMap(values);
  }

  private void requireName(String name, String what) {
    if (name == null || !name.matches(NAME)) {
      throw new IllegalArgumentException(key + ": invalid " + what + " name " + name);
    }
  }
}
