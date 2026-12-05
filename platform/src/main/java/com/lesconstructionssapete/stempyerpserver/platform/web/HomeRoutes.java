package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.lesconstructionssapete.stempyerpserver.platform.i18n.LabelKeys;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.query.FilterNode;
import com.lesconstructionssapete.stempyerpserver.platform.query.QuerySpec;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceCatalog.DeclaredCue;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceCatalog.Resource;

import io.javalin.http.Context;

/**
 * GET /home (docs/ARCHITECTURE.md §23.15 D15): the caller's Role Center, the
 * cues they can read with how many rows each holds right now.
 *
 * <pre>
 * { "today": "2026-12-05",
 *   "groups": [{ "module": "sales", "label": "Ventes",
 *                "cues": [{ "key": "salesDraftInvoices", "label": "Factures brouillons", "count": 3, "more": false,
 *                           "link": { "list": "salesInvoice", "where": { "and": [
 *                             { "field": "status", "op": "equals", "value": { "value": "DRAFT" } }] } } }] }] }
 * </pre>
 *
 * A cue is listed when the caller can read its list's resource, so what a
 * role holds decides what it sees; hiding or ordering cues is the client's
 * (a user preference). Groups follow the modules' order, cues their
 * declaration order. Relative dates are filled in from the company's today
 * (RequestContext.today), so the link opens the very rows that were counted.
 * Counts are at most EntityEndpoints.MAX_COUNT ("more": at least that many).
 *
 * Not in GET /meta: /meta describes and is cached (ETag); counts change with
 * every posting. A cue whose count fails (a bad constant, the database) is
 * listed with "count": null and logged; the others still answer.
 */
public final class HomeRoutes {

  public static final String PATH = "/home";

  private static final Logger LOG = LoggerFactory.getLogger(HomeRoutes.class);

  private final ResourceCatalog catalog;
  private final PermissionChecker permissions;
  private final Messages messages;
  private final EntityEndpoints entities;

  public HomeRoutes(ResourceCatalog catalog, PermissionChecker permissions, Messages messages,
      EntityEndpoints entities) {
    this.catalog = Objects.requireNonNull(catalog, "catalog");
    this.permissions = Objects.requireNonNull(permissions, "permissions");
    this.messages = Objects.requireNonNull(messages, "messages");
    this.entities = Objects.requireNonNull(entities, "entities");
  }

  public void register(Routes routes) {
    routes.get(PATH, this::handle);
  }

  private void handle(Context ctx) {
    ctx.header("Cache-Control", "no-store");
    ctx.json(describe(RequestContexts.require(ctx)));
  }

  /** The body of GET /home for this caller. */
  public Map<String, Object> describe(RequestContext rc) {
    Language language = rc.language();
    LocalDate today = rc.today();
    Map<String, List<Map<String, Object>>> byModule = new LinkedHashMap<>();
    for (DeclaredCue d : catalog.cues()) {
      Cue cue = d.cue();
      Resource target = catalog.find(cue.link().target()).orElse(null);
      if (target == null || !target.permission(Action.READ).map(p -> permissions.has(rc, p)).orElse(false)) {
        continue;
      }
      List<Map<String, Object>> conditions = new ArrayList<>();
      List<FilterNode> filter = new ArrayList<>();
      for (Link.Condition c : cue.link().where()) {
        Object value = value(c.value(), today);
        Map<String, Object> condition = new LinkedHashMap<>();
        condition.put("field", c.field());
        condition.put("op", c.op().wire());
        condition.put("value", Map.of("value", value));
        conditions.add(condition);
        filter.add(new FilterNode.Condition(c.field(), c.op(), value));
      }
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("key", cue.key());
      out.put("label", messages.label(language, cue.key(), LabelKeys.cue(cue.key())));
      EntityEndpoints.Count count = count(rc, target, cue, filter);
      out.put("count", count == null ? null : count.count());
      out.put("more", count != null && count.more());
      Map<String, Object> link = new LinkedHashMap<>();
      link.put("list", target.key());
      link.put("where", Map.of("and", conditions));
      out.put("link", link);
      byModule.computeIfAbsent(d.module(), m -> new ArrayList<>()).add(out);
    }
    List<Map<String, Object>> groups = new ArrayList<>();
    byModule.forEach((module, cues) -> {
      Map<String, Object> group = new LinkedHashMap<>();
      group.put("module", module);
      group.put("label", messages.label(language, module, LabelKeys.module(module)));
      group.put("cues", cues);
      groups.add(group);
    });
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("today", today.toString());
    out.put("groups", groups);
    return out;
  }

  /** The count, or null when it failed (logged): one broken cue never takes the page down. */
  private EntityEndpoints.Count count(RequestContext rc, Resource target, Cue cue, List<FilterNode> filter) {
    QuerySpec spec = new QuerySpec(filter.isEmpty() ? null : new FilterNode.And(filter), List.of(), 1, 0);
    try {
      return entities.count(rc, target.entity(), spec);
    } catch (RuntimeException e) {
      LOG.warn("cue {} could not be counted for user {} in company {}", cue.key(), rc.userId(), rc.companyId(), e);
      return null;
    }
  }

  /** A constant as declared; a relative date resolved from the company's today, as yyyy-MM-dd. */
  private static Object value(Link.Value v, LocalDate today) {
    return switch (v) {
      case Link.Constant c -> c.value();
      case Link.Relative r -> r.resolve(today).toString();
      default -> throw new IllegalStateException("A cue takes constants and relative dates only");
    };
  }
}
