package com.lesconstructionssapete.stempyerpserver.modules.company;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.modules.AllModules;
import com.lesconstructionssapete.stempyerpserver.platform.config.Settings;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.module.ModuleHost;
import com.lesconstructionssapete.stempyerpserver.platform.security.PasswordHasher;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionPatterns;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupProfiles;

/**
 * The roles the shipped profiles define (docs/ARCHITECTURE.md §34.7) name
 * only what exists: applying a profile merely warns about a permission no
 * module declares, so a typo or a renamed permission must fail here instead.
 */
class ShippedRolePermissionsTest {

  private static final PermissionRegistry REGISTRY = new ModuleHost(
      AllModules.create(Settings.empty(), new PasswordHasher(1_000))).permissions();
  private static final SetupProfiles PROFILES = SetupProfiles.fromClasspath();

  /** profile/resource[code] -> its expanded permissions. */
  private static Map<String, Set<String>> expandAll(List<String> problems) {
    Map<String, Set<String>> out = new TreeMap<>();
    for (SetupProfiles.Profile profile : PROFILES.all()) {
      for (boolean pos : new boolean[] { false, true }) {
        String resource = pos ? "pos-roles" : "roles";
        for (ObjectNode row : PROFILES.rows(profile, resource, Language.EN)) {
          String where = profile.name() + "/" + resource + "[" + row.path("code").asText() + "]";
          JsonNode listed = row.get("permissions");
          if (listed == null) {
            continue;
          }
          List<String> entries = new ArrayList<>();
          for (JsonNode p : listed) {
            String entry = p.textValue();
            entries.add(entry);
            if (!PermissionPatterns.isPattern(entry)) {
              if (!REGISTRY.contains(entry)) {
                problems.add(where + ": " + entry + " is not declared");
              } else if (PermissionRegistry.isPos(entry) != pos) {
                problems.add(where + ": " + entry + (pos ? " is not a POS permission" : " is a POS permission"));
              }
            }
          }
          var expansion = PermissionPatterns.expand(entries, pos ? REGISTRY.posNames() : REGISTRY.backOfficeNames());
          expansion.unmatched().forEach(e -> problems.add(where + ": " + e + " matches nothing"));
          if (expansion.names().isEmpty()) {
            problems.add(where + ": gives nothing");
          }
          out.put(where, expansion.names());
        }
      }
    }
    return out;
  }

  @Test
  void everyPermissionAndPatternOfAShippedRoleMatchesADeclaredOneOfItsKind() {
    List<String> problems = new ArrayList<>();
    expandAll(problems);
    assertEquals(List.of(), problems);
  }

  @Test
  void noShippedRoleGivesInstallAdministration() {
    expandAll(new ArrayList<>()).forEach((where, names) -> names.forEach(
        n -> assertTrue(!n.startsWith("system."), where + " gives " + n)));
  }

  @Test
  void theStandardRolesGiveWhatTheirDescriptionsSay() {
    Map<String, Set<String>> roles = expandAll(new ArrayList<>());
    Set<String> auditor = roles.get("standard-roles/roles[AUDITOR]");
    assertTrue(auditor.contains("gl.report.read") && auditor.contains("audit.history.read")
        && auditor.contains("masterdata.product.field.cost.read"));
    assertTrue(auditor.stream().allMatch(n -> n.endsWith(".read")), "the auditor changes nothing: " + auditor);

    Set<String> rep = roles.get("standard-roles/roles[SALES_REP]");
    assertTrue(rep.contains("sales.invoice.create") && !rep.contains("sales.invoice.post"));
    Set<String> ar = roles.get("standard-roles/roles[AR_CLERK]");
    assertTrue(ar.contains("sales.invoice.post") && !ar.contains("sales.invoice.overCreditLimit"));
    assertTrue(ar.contains("sales.payment.post") && ar.contains("sales.customerLedger.apply")
        && !ar.contains("sales.payment.reverse"));
    Set<String> sales = roles.get("standard-roles/roles[SALES_MANAGER]");
    assertTrue(sales.contains("sales.payment.reverse") && !sales.contains("sales.paymentMethod.update"));
    Set<String> clerk = roles.get("standard-roles/roles[INVENTORY_CLERK]");
    assertTrue(clerk.contains("inventory.journal.create") && !clerk.contains("inventory.journal.post"));
    Set<String> accountant = roles.get("standard-roles/roles[ACCOUNTANT]");
    assertTrue(accountant.contains("gl.journal.post") && !accountant.contains("gl.period.reopen"));
    Set<String> store = roles.get("standard-roles/roles[STORE_MANAGER]");
    assertTrue(store.contains("posAdmin.register.create") && !store.contains("posAdmin.setup.update"));
    assertTrue(roles.keySet().stream().filter(k -> k.startsWith("standard-roles/"))
        .allMatch(k -> roles.get(k).stream().noneMatch(n -> n.startsWith("users.") && !n.endsWith(".read"))),
        "no standard role manages access");

    Set<String> senior = roles.get("pos/pos-roles[SENIOR_CASHIER]");
    assertTrue(senior.contains("pos.session.open") && senior.contains("pos.session.close")
        && !senior.contains("pos.return.noReceipt"));
  }
}
