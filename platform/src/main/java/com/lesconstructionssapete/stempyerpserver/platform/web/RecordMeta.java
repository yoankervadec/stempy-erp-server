package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.entity.CurrencySource;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.LabelKeys;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceCatalog.Resource;
import com.lesconstructionssapete.stempyerpserver.platform.write.MoneyCurrencies;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * What the caller may do with one record now (docs/ARCHITECTURE.md §23.9),
 * attached to single-record answers as "_meta":
 *
 * <pre>
 * "_meta": { "can": { "update": true, "delete": false, "print": true }, "locked": ["accountType"],
 *            "actions": [{ "name": "reverse", "confirm": "Contrepasser l'écriture JE00000012 ?" }] }
 * </pre>
 *
 * can = the permission AND the resource's RecordRules (print: false on a
 * resource that doesn't print); locked = the fields the
 * record's state freezes ("*": all); actions = the record actions the caller
 * holds the permission for and that apply to this row, with their
 * confirmation text filled from the row (null when the action asks none, or
 * the text can't be filled). A money field fills it as an amount in its
 * currency, at the currency's decimals at least ("402,41 $", not the stored
 * "402.4100"), when its currency is the company's or the row's own.
 */
final class RecordMeta {

  private final PermissionChecker permissions;
  private final Messages messages;
  private final MoneyCurrencies currencies;
  private final ResourceCatalog catalog;

  RecordMeta(PermissionChecker permissions, Messages messages, MoneyCurrencies currencies, ResourceCatalog catalog) {
    this.permissions = Objects.requireNonNull(permissions, "permissions");
    this.messages = Objects.requireNonNull(messages, "messages");
    this.currencies = Objects.requireNonNull(currencies, "currencies");
    this.catalog = Objects.requireNonNull(catalog, "catalog");
  }

  Map<String, Object> describe(UnitOfWork uow, Resource r, Map<String, Object> row, RequestContext rc) {
    RecordRules rules = r.rules();
    Map<String, Object> can = new LinkedHashMap<>();
    can.put("update", holds(rc, r, Action.UPDATE) && (rules == null || rules.canUpdate(uow, rc, row)));
    can.put("delete", holds(rc, r, Action.DELETE) && (rules == null || rules.canDelete(uow, rc, row)));
    can.put("print", catalog.printPermission(r).map(p -> permissions.has(rc, p)).orElse(false)
        && (rules == null || rules.canPrint(uow, rc, row)));
    List<Map<String, Object>> actions = new ArrayList<>();
    Map<String, Object> texts = null; // the row as confirmations show it, built when one needs it
    for (ResourceAction a : r.actions()) {
      if (a.scope() == ResourceAction.Scope.RECORD && permissions.has(rc, a.permission()) && a.appliesTo(row)
          && (rules == null || rules.canAct(uow, rc, row, a.name()))) {
        Map<String, Object> action = new LinkedHashMap<>();
        action.put("name", a.name());
        if (a.needsConfirmation() && texts == null) {
          texts = withAmounts(uow, r.entity(), row, rc);
        }
        action.put("confirm", a.needsConfirmation()
            ? messages.text(rc.language(), LabelKeys.actionConfirm(r.key(), a.name()), texts).orElse(null)
            : null);
        actions.add(action);
      }
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("can", can);
    out.put("locked", rules == null ? List.of() : new ArrayList<>(new TreeSet<>(rules.locked(uow, rc, row))));
    out.put("actions", actions);
    return out;
  }

  private boolean holds(RequestContext rc, Resource r, Action action) {
    return r.permission(action).map(p -> permissions.has(rc, p)).orElse(false);
  }

  /** The row with each money value as Money in its currency, where that currency is known here. */
  private <E> Map<String, Object> withAmounts(UnitOfWork uow, EntityDefinition<E> entity, Map<String, Object> row,
      RequestContext rc) {
    Map<String, Object> out = new LinkedHashMap<>(row);
    for (Field<E, ?> f : entity.fields()) {
      CurrencySource source = f.currency();
      if (source == null || source.isParent() || !(row.get(f.name()) instanceof BigDecimal amount)) {
        continue;
      }
      Object key = source.isCompany() ? null : row.get(source.field().name());
      try {
        currencies.of(uow, entity, f, key, rc.companyId()).ifPresent(c -> {
          int scale = Math.max(c.getDefaultFractionDigits(), amount.stripTrailingZeros().scale());
          out.put(f.name(), Money.of(amount.setScale(scale, RoundingMode.HALF_UP), c));
        });
      } catch (IllegalStateException e) {
        // no CurrencyResolver registered: the plain number
      }
    }
    return out;
  }
}
