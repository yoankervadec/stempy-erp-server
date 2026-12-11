package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Operator;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.LabelKeys;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;

/**
 * Every resource the UI can show (docs/ARCHITECTURE.md §23.3): an entity, the
 * path its routes live under, the module that registered it, and the
 * permission each action needs. GET /meta (MetaRoutes) describes it to each
 * caller.
 *
 * Filled while the routes are registered: EntityEndpoints.register() adds its
 * resource, EntityEndpoints.declareWrite() adds a hand-written write that
 * keeps the entity's body shape. ModuleHost names the module before each
 * module registers its routes, then freezes the catalog.
 *
 * A resource is keyed by its entity's name ("product", "glAccount"), unique
 * in the EntityRegistry; one entity is one resource.
 */
public final class ResourceCatalog {

  /**
   * @param key         the entity name, stable: the UI and the label bundles
   *                    use it
   * @param permissions the permission each available action needs; READ also
   *                    serves GET {id}/history
   * @param rules       what a record's state allows; null: nothing beyond
   *                    permissions
   * @param actions     what it does besides create / update / delete
   * @param layout      how a record is laid out; null: derived (MetaRoutes)
   */
  public record Resource(String key, String module, String path, EntityDefinition<?> entity,
      Map<Action, String> permissions, RecordRules rules, List<ResourceAction> actions, RecordLayout layout) {

    public Resource {
      Objects.requireNonNull(key, "key");
      Objects.requireNonNull(module, "module");
      Objects.requireNonNull(path, "path");
      Objects.requireNonNull(entity, "entity");
      permissions = Collections.unmodifiableMap(new EnumMap<>(permissions));
      actions = List.copyOf(actions);
    }

    Resource with(Map<Action, String> permissions, RecordRules rules, List<ResourceAction> actions) {
      return new Resource(key, module, path, entity, permissions, rules, actions, layout);
    }

    Resource withLayout(RecordLayout layout) {
      return new Resource(key, module, path, entity, permissions, rules, actions, layout);
    }

    public Optional<String> permission(Action action) {
      return Optional.ofNullable(permissions.get(action));
    }
  }

  /** A report and the module that declared it. */
  public record DeclaredReport(String module, Report report) {
  }

  /** A Role Center cue and the module that declared it (§23.15 D15). */
  public record DeclaredCue(String module, Cue cue) {
  }

  /** A Role Center KPI and the module that declared it (§23.15 D16). */
  public record DeclaredKpi(String module, Kpi kpi) {
  }

  /** A screen and the module that declared it. */
  public record DeclaredScreen(String module, Screen screen) {
  }

  private final Map<String, Resource> byKey = new LinkedHashMap<>();
  private final Map<String, DeclaredReport> reports = new LinkedHashMap<>();
  private final Map<String, DeclaredScreen> screens = new LinkedHashMap<>();
  private final Map<String, DeclaredCue> cues = new LinkedHashMap<>();
  private final Map<String, DeclaredKpi> kpis = new LinkedHashMap<>();
  /** Per resource key, its FactBoxes in declaration order (§23.15 D16). */
  private final Map<String, List<FactBox>> factboxes = new LinkedHashMap<>();
  /**
   * A resource whose rows are entries posted by documents (§23.15 C12): the
   * fields holding the document's type, id and number.
   */
  public record Entries(String resourceKey, String typeField, String idField, String noField) {
  }

  /** A Navigate line of a document: the entries resource and the list link to its rows (§23.15 C12). */
  public record Navigate(String resourceKey, Link link) {
  }

  /** Per resource key, per field, where the field's value leads (§23.15 C11). */
  private final Map<String, Map<String, Link>> fieldDrillDowns = new LinkedHashMap<>();
  /** Document type ("sales.invoice") -> the resource its documents are (§23.15 C12). */
  private final Map<String, String> sources = new LinkedHashMap<>();
  private final List<Entries> entries = new ArrayList<>();
  /** Per resource key, the record actions that also run on selected rows (§23.15 B8). */
  private final Map<String, Set<String>> bulk = new LinkedHashMap<>();
  private String module;
  private volatile boolean frozen;

  /** The module whose routes are registered next. Called by ModuleHost. */
  public synchronized void enterModule(String name) {
    requireOpen();
    this.module = Objects.requireNonNull(name, "name");
  }

  /** From EntityEndpoints.register(). */
  synchronized void add(String path, EntityDefinition<?> entity, String permissionPrefix, Set<Action> actions) {
    requireOpen();
    if (module == null) {
      throw new IllegalStateException("No module is registering routes; call enterModule() first");
    }
    if (byKey.containsKey(entity.name())) {
      throw new IllegalStateException("Entity " + entity.name() + " is registered twice ("
          + byKey.get(entity.name()).path() + " and " + path + ")");
    }
    Map<Action, String> permissions = new EnumMap<>(Action.class);
    actions.forEach(a -> permissions.put(a, a.permission(permissionPrefix)));
    byKey.put(entity.name(), new Resource(entity.name(), module, path, entity, permissions, null, List.of(), null));
  }

  /** From EntityEndpoints.declareWrite(). */
  synchronized void declareWrite(EntityDefinition<?> entity, Action action, String permission) {
    requireOpen();
    if (action == Action.READ) {
      throw new IllegalArgumentException("READ is not a write; register it through EntityEndpoints.register()");
    }
    Resource r = byKey.get(entity.name());
    if (r == null) {
      throw new IllegalStateException("Entity " + entity.name()
          + " has no resource yet; register its READ routes first");
    }
    if (r.permissions().containsKey(action)) {
      throw new IllegalStateException(entity.name() + " already serves " + action);
    }
    Map<Action, String> permissions = new EnumMap<>(r.permissions());
    permissions.put(action, Objects.requireNonNull(permission, "permission"));
    byKey.put(r.key(), r.with(permissions, r.rules(), r.actions()));
  }

  /** From EntityEndpoints.rules(). */
  synchronized void rules(EntityDefinition<?> entity, RecordRules rules) {
    Resource r = existing(entity);
    if (r.rules() != null) {
      throw new IllegalStateException(entity.name() + " already has rules");
    }
    byKey.put(r.key(), r.with(r.permissions(), Objects.requireNonNull(rules, "rules"), r.actions()));
  }

  /** From EntityEndpoints.layout(). */
  synchronized void layout(EntityDefinition<?> entity, RecordLayout layout) {
    Resource r = existing(entity);
    if (layout.entity() != entity) {
      throw new IllegalArgumentException("A layout of " + layout.entity().name() + " given for " + entity.name());
    }
    if (r.layout() != null) {
      throw new IllegalStateException(entity.name() + " already has a layout");
    }
    byKey.put(r.key(), r.withLayout(layout));
  }

  /** From EntityEndpoints.print(): each printable resource's print permission. */
  private final Map<String, String> printable = new java.util.HashMap<>();

  /** The resource's records print as PDFs (EntityEndpoints.print): /meta says can.print. */
  synchronized void printable(EntityDefinition<?> entity, String permission) {
    requireOpen();
    if (forEntity(entity).isEmpty()) {
      throw new IllegalStateException(entity.name() + " is not a resource: register its routes before print(...)");
    }
    printable.put(entity.name(), permission);
  }

  /** Whether the resource's records print (GET {path}/{id}/pdf). */
  public synchronized boolean isPrintable(Resource r) {
    return printable.containsKey(r.key());
  }

  /** The permission printing the resource's records needs; empty when they don't print. */
  synchronized Optional<String> printPermission(Resource r) {
    return Optional.ofNullable(printable.get(r.key()));
  }

  synchronized void report(Report report) {
    requireOpen();
    if (module == null) {
      throw new IllegalStateException("No module is registering routes; call enterModule() first");
    }
    report.check();
    if (reports.putIfAbsent(report.key(), new DeclaredReport(module, report)) != null) {
      throw new IllegalStateException("Report " + report.key() + " is declared twice");
    }
  }

  /** In declaration order. */
  /** The report with this key, if one is declared. */
  public Optional<DeclaredReport> findReport(String key) {
    return Optional.ofNullable(reports.get(key));
  }

  public Collection<DeclaredReport> reports() {
    return Collections.unmodifiableCollection(reports.values());
  }

  /** From EntityEndpoints.screen(). */
  synchronized void screen(Screen screen) {
    requireOpen();
    if (module == null) {
      throw new IllegalStateException("No module is registering routes; call enterModule() first");
    }
    screen.check();
    if (screens.putIfAbsent(screen.key(), new DeclaredScreen(module, screen)) != null) {
      throw new IllegalStateException("Screen " + screen.key() + " is declared twice");
    }
  }

  /** In declaration order. */
  public Collection<DeclaredScreen> screens() {
    return Collections.unmodifiableCollection(screens.values());
  }

  /** From EntityEndpoints.cue(). */
  synchronized void cue(Cue cue) {
    requireOpen();
    if (module == null) {
      throw new IllegalStateException("No module is registering routes; call enterModule() first");
    }
    if (cues.putIfAbsent(cue.key(), new DeclaredCue(module, cue)) != null) {
      throw new IllegalStateException("Cue " + cue.key() + " is declared twice");
    }
  }

  /** In declaration order (module order, then each module's own). */
  public Collection<DeclaredCue> cues() {
    return Collections.unmodifiableCollection(cues.values());
  }

  /** From EntityEndpoints.lookup(): pickers on string fields, by "entity.field". */
  private final Map<String, ActionParam> lookups = new LinkedHashMap<>();

  synchronized void lookup(EntityDefinition<?> entity, Field<?, ?> field, ActionParam lookup) {
    requireOpen();
    if (lookups.putIfAbsent(entity.name() + "." + field.name(), lookup) != null) {
      throw new IllegalStateException(entity.name() + "." + field.name() + " already has a lookup");
    }
  }

  /** The field's picker, as an action parameter's lookup; empty without one. */
  synchronized Optional<ActionParam> lookupOf(EntityDefinition<?> entity, Field<?, ?> field) {
    return Optional.ofNullable(lookups.get(entity.name() + "." + field.name()));
  }

  /** From EntityEndpoints.factbox(): a panel beside the resource's records, declared by any module. */
  synchronized void factbox(EntityDefinition<?> entity, FactBox factbox) {
    Resource r = existing(entity);
    factbox.check();
    List<FactBox> own = factboxes.computeIfAbsent(r.key(), k -> new ArrayList<>());
    if (own.stream().anyMatch(f -> f.name().equals(factbox.name()))) {
      throw new IllegalStateException(entity.name() + " already has a FactBox " + factbox.name());
    }
    own.add(factbox);
  }

  /** The resource's FactBoxes, in declaration order. */
  public List<FactBox> factboxes(String resourceKey) {
    return List.copyOf(factboxes.getOrDefault(resourceKey, List.of()));
  }

  /** From EntityEndpoints.kpi(). */
  synchronized void kpi(Kpi kpi) {
    requireOpen();
    if (module == null) {
      throw new IllegalStateException("No module is registering routes; call enterModule() first");
    }
    if (kpis.putIfAbsent(kpi.key(), new DeclaredKpi(module, kpi)) != null) {
      throw new IllegalStateException("KPI " + kpi.key() + " is declared twice");
    }
  }

  /** In declaration order (module order, then each module's own). */
  public Collection<DeclaredKpi> kpis() {
    return Collections.unmodifiableCollection(kpis.values());
  }

  /** From EntityEndpoints.action(). */
  synchronized void action(EntityDefinition<?> entity, ResourceAction action) {
    Resource r = existing(entity);
    if (r.actions().stream().anyMatch(a -> a.name().equals(action.name()))) {
      throw new IllegalStateException(entity.name() + " already has an action " + action.name());
    }
    List<ResourceAction> actions = new ArrayList<>(r.actions());
    actions.add(action);
    byKey.put(r.key(), r.with(r.permissions(), r.rules(), actions));
  }

  /** From EntityEndpoints.bulk(): the action, declared on the entity, also runs on selected rows. */
  synchronized void bulk(EntityDefinition<?> entity, ResourceAction action) {
    requireOpen();
    Resource r = existing(entity);
    if (r.actions().stream().noneMatch(a -> a == action)) {
      throw new IllegalStateException(entity.name() + ": declare the action " + action.name()
          + " (EntityEndpoints.action) before its bulk route");
    }
    if (action.scope() != ResourceAction.Scope.RECORD) {
      throw new IllegalStateException(entity.name() + "." + action.name() + ": only record actions run in bulk");
    }
    if (!bulk.computeIfAbsent(r.key(), k -> new LinkedHashSet<>()).add(action.name())) {
      throw new IllegalStateException(entity.name() + "." + action.name() + " already has a bulk route");
    }
  }

  // ---- drill-downs and Navigate (§23.15 C10 to C12) ----

  /** From EntityEndpoints.drillDown(): where a field's value leads. */
  synchronized void drillDown(EntityDefinition<?> entity, Field<?, ?> field, Link link) {
    Resource r = existing(entity);
    if (entity.field(field.name()).orElse(null) != field) {
      throw new IllegalArgumentException(field.name() + " is not a field of " + entity.name());
    }
    if (fieldDrillDowns.computeIfAbsent(r.key(), k -> new LinkedHashMap<>()).put(field.name(), link) != null) {
      throw new IllegalStateException(entity.name() + "." + field.name() + " already has a drill-down");
    }
  }

  /** From EntityEndpoints.source(): entries of these document types come from this resource's records. */
  synchronized void source(EntityDefinition<?> entity, List<String> documentTypes) {
    Resource r = existing(entity);
    if (documentTypes.isEmpty()) {
      throw new IllegalArgumentException(entity.name() + ": at least one document type");
    }
    for (String type : documentTypes) {
      String before = sources.putIfAbsent(Objects.requireNonNull(type, "type"), r.key());
      if (before != null) {
        throw new IllegalStateException("Document type " + type + " is already the source of " + before);
      }
    }
  }

  /** From EntityEndpoints.entries(): this resource's rows are entries posted by documents. */
  synchronized void entries(EntityDefinition<?> entity, Field<?, ?> type, Field<?, ?> id, Field<?, ?> no) {
    Resource r = existing(entity);
    for (Field<?, ?> f : List.of(type, id, no)) {
      if (entity.field(f.name()).orElse(null) != f) {
        throw new IllegalArgumentException(f.name() + " is not a field of " + entity.name());
      }
    }
    if (!type.isFilterable() || !id.isFilterable()) {
      throw new IllegalArgumentException(entity.name() + ": " + type.name() + " and " + id.name()
          + " must be filterable, so a document's Navigate can list its entries");
    }
    entries.add(new Entries(r.key(), type.name(), id.name(), no.name()));
  }

  /**
   * The fields' drill-downs: those declared, and on an entries resource its
   * number field, which opens the document it came from.
   */
  public Map<String, Link> drillDowns(String resourceKey) {
    Map<String, Link> out = new LinkedHashMap<>(fieldDrillDowns.getOrDefault(resourceKey, Map.of()));
    for (Entries e : entries) {
      if (e.resourceKey().equals(resourceKey)) {
        out.putIfAbsent(e.noField(), Link.toSource(Link.row(e.typeField()), Link.row(e.idField())));
      }
    }
    return out;
  }

  /** Document type -> the resource its documents are. */
  public Map<String, String> sources() {
    return Collections.unmodifiableMap(sources);
  }

  /** A document's Navigate: for each entries resource, the list of the entries its record posted. */
  public List<Navigate> navigate(String resourceKey) {
    List<String> types = sources.entrySet().stream().filter(s -> s.getValue().equals(resourceKey))
        .map(Map.Entry::getKey).toList();
    Resource r = byKey.get(resourceKey);
    if (types.isEmpty() || r == null) {
      return List.of();
    }
    List<Navigate> out = new ArrayList<>();
    for (Entries e : entries) {
      out.add(new Navigate(e.resourceKey(), Link.toList(e.resourceKey())
          .where(e.typeField(), Operator.IN, Link.value(types))
          .where(e.idField(), Operator.EQUALS, Link.row(r.entity().id().name()))));
    }
    return out;
  }

  /**
   * Every declared link that leads nowhere (docs/ARCHITECTURE.md §23.15 C10):
   * an unknown report or resource, a report parameter it doesn't have, a list
   * field that isn't filterable with that operator, a source link with no
   * source declared, a {@code Link.param} its report doesn't have. ModuleHost
   * refuses to start on any.
   */
  public List<String> checkLinks() {
    List<String> problems = new ArrayList<>();
    for (DeclaredReport d : reports.values()) {
      Report r = d.report();
      List<String> own = r.params().stream().map(ActionParam::name).toList();
      if (r.rowDrillDown() != null) {
        checkLink("report " + r.key() + " rows", r.rowDrillDown(), own, problems);
      }
      r.columnDrillDowns().forEach((column, link) ->
          checkLink("report " + r.key() + " column " + column, link, own, problems));
      r.figureDrillDowns().forEach((figure, link) ->
          checkLink("report " + r.key() + " figure " + figure, link, own, problems));
    }
    for (Resource r : byKey.values()) {
      drillDowns(r.key()).forEach((field, link) ->
          checkLink("resource " + r.key() + " field " + field, link, List.of(), problems));
    }
    for (DeclaredCue d : cues.values()) {
      checkLink("cue " + d.cue().key(), d.cue().link(), List.of(), problems, true);
    }
    for (DeclaredKpi d : kpis.values()) {
      String where = "KPI " + d.kpi().key();
      checkLink(where, d.kpi().link(), List.of(), problems, true);
      DeclaredReport target = reports.get(d.kpi().link().target());
      if (target != null && target.report().figures().stream().noneMatch(f -> f.path().equals(d.kpi().figure()))) {
        problems.add(where + ": report " + target.report().key() + " has no figure " + d.kpi().figure());
      }
    }
    factboxes.forEach((key, list) -> list.forEach(f ->
        checkFactBox("resource " + key + " FactBox " + f.name(), f, problems)));
    return problems;
  }

  private void checkLink(String where, Link link, List<String> params, List<String> problems) {
    checkLink(where, link, params, problems, false);
  }

  /** A FactBox's link, its report figures-only, its list columns fields of the list's resource. */
  private void checkFactBox(String where, FactBox f, List<String> problems) {
    checkLink(where, f.link(), List.of(), problems);
    if (f.link().kind() == Link.Kind.REPORT) {
      DeclaredReport target = reports.get(f.link().target());
      if (target != null && !target.report().isFiguresOnly()) {
        problems.add(where + ": report " + f.link().target() + " has rows; a FactBox shows a figures-only report");
      }
    } else {
      Resource target = byKey.get(f.link().target());
      if (target != null) {
        for (String column : f.columns()) {
          if (target.entity().field(column).filter(x -> !x.isInternal()).isEmpty()) {
            problems.add(where + ": " + target.key() + " has no field " + column);
          }
        }
      }
    }
  }

  private void checkLink(String where, Link link, List<String> params, List<String> problems, boolean cue) {
    if (!cue && link.hasRelative()) {
      problems.add(where + ": a relative date is for cues only (the client can't fill it in)");
    }
    for (String p : link.paramNames()) {
      if (!params.contains(p)) {
        problems.add(where + ": no parameter " + p + " to take a value from");
      }
    }
    switch (link.kind()) {
      case REPORT -> {
        DeclaredReport target = reports.get(link.target());
        if (target == null) {
          problems.add(where + ": no report " + link.target());
          return;
        }
        for (String name : link.params().keySet()) {
          if (target.report().params().stream().noneMatch(p -> p.name().equals(name))) {
            problems.add(where + ": report " + link.target() + " has no parameter " + name);
          }
        }
      }
      case RECORD -> {
        if (!byKey.containsKey(link.target())) {
          problems.add(where + ": no resource " + link.target());
        }
      }
      case LIST -> {
        Resource target = byKey.get(link.target());
        if (target == null) {
          problems.add(where + ": no resource " + link.target());
          return;
        }
        for (Link.Condition c : link.where()) {
          Optional<? extends Field<?, ?>> f = target.entity().field(c.field());
          if (f.isEmpty() || !f.get().isFilterable() || !f.get().type().operators().contains(c.op())) {
            problems.add(where + ": " + link.target() + "." + c.field() + " can't be filtered with " + c.op());
          }
        }
      }
      case SOURCE -> {
        if (sources.isEmpty()) {
          problems.add(where + ": no resource declared a document type (EntityEndpoints.source)");
        }
      }
    }
  }

  /** Whether the resource's action also runs on selected rows. */
  public boolean isBulk(String resourceKey, String action) {
    return bulk.getOrDefault(resourceKey, Set.of()).contains(action);
  }

  /**
   * The texts the declared actions and layouts need and some language lacks
   * (docs/ARCHITECTURE.md §23.5): an action's label, its confirmation (when
   * it asks one), each parameter's label; a layout's section and collection
   * labels. Both are declared with the routes, so ModuleHost checks this at
   * startup rather than a test of the i18n files.
   */
  public List<String> missingLabels(Messages messages) {
    List<String> missing = new ArrayList<>();
    for (Language language : Language.values()) {
      Map<String, String> texts = messages.all(language);
      for (Resource r : byKey.values()) {
        for (ResourceAction a : r.actions()) {
          List<String[]> keys = new ArrayList<>();
          keys.add(new String[] { LabelKeys.action(r.key(), a.name()) });
          if (a.needsConfirmation()) {
            keys.add(new String[] { LabelKeys.actionConfirm(r.key(), a.name()) });
            if (isBulk(r.key(), a.name())) {
              keys.add(new String[] { LabelKeys.actionBulkConfirm(r.key(), a.name()) });
            }
          }
          a.params().forEach(p -> keys.add(LabelKeys.actionParam(r.key(), a.name(), p.name())));
          for (String[] alternatives : keys) {
            check(texts, alternatives, language, missing);
          }
        }
        for (Field<?, ?> f : r.entity().fields()) {
          for (String value : f.values()) {
            check(texts, new String[] { LabelKeys.fieldValue(r.key(), f.name(), value) }, language, missing);
          }
        }
        if (r.layout() != null) {
          for (RecordLayout.Section section : r.layout().sections()) {
            check(texts, LabelKeys.section(r.key(), section.name()), language, missing);
          }
          for (RecordLayout.Collection c : r.layout().collections()) {
            check(texts, LabelKeys.collection(r.key(), c.name(), c.relation().target().name()), language, missing);
          }
          for (String tab : r.layout().tabs()) {
            check(texts, LabelKeys.tab(r.key(), tab), language, missing);
            for (String text : r.layout().tabTexts(tab)) {
              check(texts, LabelKeys.tabText(r.key(), tab, text), language, missing);
            }
          }
        }
      }
    }
    for (Language language : Language.values()) {
      Map<String, String> texts = messages.all(language);
      for (DeclaredReport d : reports.values()) {
        Report r = d.report();
        check(texts, new String[] { LabelKeys.report(r.key()) }, language, missing);
        r.params().forEach(p -> check(texts, LabelKeys.reportParam(r.key(), p.name()), language, missing));
        r.columns().forEach(c -> check(texts, new String[] { LabelKeys.reportColumn(r.key(), c.path()) }, language,
            missing));
        r.figures().forEach(f -> check(texts, new String[] { LabelKeys.reportFigure(r.key(), f.path()) }, language,
            missing));
      }
      for (DeclaredCue d : cues.values()) {
        check(texts, new String[] { LabelKeys.cue(d.cue().key()) }, language, missing);
      }
      for (DeclaredKpi d : kpis.values()) {
        check(texts, new String[] { LabelKeys.kpi(d.kpi().key()) }, language, missing);
      }
      factboxes.forEach((key, list) -> list.forEach(f ->
          check(texts, new String[] { LabelKeys.factbox(key, f.name()) }, language, missing)));
      for (DeclaredScreen d : screens.values()) {
        Screen sc = d.screen();
        check(texts, new String[] { LabelKeys.screen(sc.key()) }, language, missing);
        check(texts, new String[] { LabelKeys.module(d.module()) }, language, missing); // its menu group
        sc.texts().forEach(t -> check(texts, LabelKeys.screenText(sc.key(), t), language, missing));
        sc.values().forEach((list, codes) -> codes.forEach(code -> check(texts,
            new String[] { LabelKeys.screenValue(sc.key(), list, code) }, language, missing)));
      }
    }
    return missing;
  }

  private static void check(Map<String, String> texts, String[] alternatives, Language language,
      List<String> missing) {
    if (Arrays.stream(alternatives).noneMatch(texts::containsKey)) {
      missing.add(language.code() + ": " + String.join(" or ", alternatives));
    }
  }

  private Resource existing(EntityDefinition<?> entity) {
    requireOpen();
    Resource r = byKey.get(entity.name());
    if (r == null) {
      throw new IllegalStateException("Entity " + entity.name()
          + " has no resource yet; register its READ routes first");
    }
    return r;
  }

  public void freeze() {
    frozen = true;
  }

  /** Whether every module has registered its routes (ModuleHost), so each resource's rules are known. */
  public boolean isFrozen() {
    return frozen;
  }

  /** In registration order (module order, then each module's own order). */
  public Collection<Resource> all() {
    return Collections.unmodifiableCollection(byKey.values());
  }

  public Optional<Resource> find(String key) {
    return Optional.ofNullable(byKey.get(key));
  }

  /** The resource serving {@code entity}, if one does. */
  public Optional<Resource> forEntity(EntityDefinition<?> entity) {
    Resource r = byKey.get(entity.name());
    return r != null && r.entity() == entity ? Optional.of(r) : Optional.empty();
  }

  /**
   * The resource a field's value points at: the entity it declares with
   * Field.references(), else the target of a many-to-one relation whose
   * foreign key is the field's column; empty when that entity isn't a
   * resource. Used by GET /meta (type "reference") and the rows' _refs.
   */
  public Optional<Resource> referenceOf(EntityDefinition<?> entity, Field<?, ?> field) {
    Optional<EntityDefinition<?>> declared = field.referencedEntity();
    if (declared.isPresent()) {
      return forEntity(declared.get());
    }
    for (Relation<?, ?> rel : entity.relations()) {
      if (rel.kind() == Relation.Kind.MANY_TO_ONE && rel.foreignKey().equals(field.column())) {
        return forEntity(rel.target());
      }
    }
    return Optional.empty();
  }

  private void requireOpen() {
    if (frozen) {
      throw new IllegalStateException("ResourceCatalog is frozen; register resources in registerRoutes()");
    }
  }
}
