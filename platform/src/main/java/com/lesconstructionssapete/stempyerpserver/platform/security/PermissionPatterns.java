package com.lesconstructionssapete.stempyerpserver.platform.security;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Permission patterns in setup profile files (docs/ARCHITECTURE.md §34.7): a
 * role's {@code permissions} may list patterns beside names, expanded against
 * the declared permissions when the profile is applied. Only the expanded
 * names are stored, so the effective-permission model (§16.5) knows nothing
 * of patterns, and a permission declared later is not given by a role made
 * earlier (that is what {@code allPermissions} is for).
 *
 * <ul>
 * <li>{@code *} as a whole segment matches exactly one segment:
 * {@code gl.*.read} is gl.account.read, gl.period.read, ...;
 * {@code *.*.read} is every plain read permission, field permissions not
 * included (they have five segments).</li>
 * <li>{@code **} as the last segment matches one segment or more:
 * {@code sales.**} is every sales permission, field permissions included.</li>
 * <li>An entry starting with {@code !} takes away what it matches (a name
 * or a pattern), whatever its place in the list: {@code ["inventory.**",
 * "!inventory.setup.*"]}.</li>
 * </ul>
 */
public final class PermissionPatterns {

  private static final String ONE = "*";
  private static final String MANY = "**";
  private static final String NOT = "!";

  private PermissionPatterns() {
  }

  /**
   * @param names the expanded permission names, in the order they were declared
   * @param unmatched the entries (exclusions included) that matched no declared
   *     permission of the kind asked: a typo, or a permission a module dropped
   */
  public record Expansion(Set<String> names, List<String> unmatched) {
  }

  /** Whether {@code entry} is a pattern or an exclusion, not a plain name. */
  public static boolean isPattern(String entry) {
    return entry.startsWith(NOT) || entry.contains(ONE);
  }

  /**
   * Expands {@code entries} (names, patterns, exclusions) against
   * {@code candidates}: the permissions the role can hold (back-office or
   * POS ones), in declaration order.
   */
  public static Expansion expand(Collection<String> entries, Collection<String> candidates) {
    Set<String> in = new LinkedHashSet<>();
    Set<String> out = new LinkedHashSet<>();
    List<String> unmatched = new ArrayList<>();
    for (String entry : entries) {
      boolean exclude = entry.startsWith(NOT);
      String pattern = exclude ? entry.substring(NOT.length()) : entry;
      boolean any = false;
      for (String name : candidates) {
        if (matches(pattern, name)) {
          (exclude ? out : in).add(name);
          any = true;
        }
      }
      if (!any) {
        unmatched.add(entry);
      }
    }
    Set<String> names = new LinkedHashSet<>();
    for (String name : candidates) {
      if (in.contains(name) && !out.contains(name)) {
        names.add(name);
      }
    }
    return new Expansion(names, unmatched);
  }

  /** Whether {@code name} matches {@code pattern} (a plain name matches only itself). */
  public static boolean matches(String pattern, String name) {
    String[] p = pattern.split("\\.", -1);
    String[] n = name.split("\\.", -1);
    for (int i = 0; i < p.length; i++) {
      if (p[i].equals(MANY)) {
        if (i != p.length - 1) {
          throw new IllegalArgumentException("'**' may only be the last segment: " + pattern);
        }
        return n.length > i;
      }
      if (i >= n.length || !(p[i].equals(ONE) || p[i].equals(n[i]))) {
        return false;
      }
    }
    return p.length == n.length;
  }
}
