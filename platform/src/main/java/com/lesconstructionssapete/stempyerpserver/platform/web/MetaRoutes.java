package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldAccess;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Format;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Operator;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.LabelKeys;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.query.QueryTranslator;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceCatalog.Resource;

import io.javalin.http.Context;

/**
 * GET /meta (docs/ARCHITECTURE.md §23.6): what the caller may see and do, for
 * the request's company, so the client can build its menu, lists and forms
 * without knowing the permission rules.
 *
 * <pre>
 * { "apiVersion": 1, "language": "fr",
 *   "menu": [{ "module": "masterdata.items", "label", "resources": ["product", "productCategory"], "reports": [],
 *              "screens": [] }],
 *   "screens": [{ "key", "label", "module", "path", "can": { name: true|false },
 *                 "texts": { name: label }, "values": { list: [{ "value", "label" }] } }],
 *   "reports": [{ "key", "label", "module", "method", "path", "params", "figures", "rows", "level", "emphasis",
 *                 "drillDown" (a link or null, §23.15 C10),
 *                 "columns": [{ "path", "label", "type", "scale"?, "format"?, "currencyField"?, "values"?, "total",
 *                               "drillDown" }],
 *                 "totals", "export": ["csv", "xlsx", "pdf"] }] (a report's "currencyField" is a path from the
 *                 answer's root to a currency code; "export": the formats of GET {path}/export),
 *   "resources": [{ "key": "product", "label", "labelOne", "module": "masterdata.items", "path": "/masterdata/products",
 *     "can": { "read", "create", "update", "delete", "history", "print" (GET {path}/{id}/pdf) }, "idField": "id", "versionField": "version",
 *     "printBulk": null | { "path": "{path}/pdf/bulk", "max" } (several records in one PDF, §29.8),
 *     "title": "productNo", "subtitle": "name", "listColumns": [...], "defaultSort": [{ "field", "dir" }],
 *     "searchable": true (QUERY's "search" works),
 *     "enabledField": "isEnabled" | null (a picker of this resource offers only rows where it is true; lists
 *                     show every row, docs/ARCHITECTURE.md §35.5),
 *     "layout": { "derived", "sections", "collections", "summary", "tabs", "factboxes" } (§23.7; a FactBox is
 *                 { "name", "label", "link", "columns"?, "limit"? }, §23.15 D16; a section is
 *                 { "name", "label", "columns", "fields", "promoted", "additional" }, the last two
 *                 subsets of "fields" by importance, §23.15 D14),
 *     "actions": [{ "name", "label", "scope": "record" | "resource", "method", "path", "confirm",
 *                   "bulk": null | { "path", "max", "confirm" } (on selected rows, §23.15 B8),
 *                   "params": [like fields] }],
 *     "navigate": [{ "label", "link" }] (a document's entries, §23.15 C12),
 *     "fields": [{ "name", "label", "type", "ref"?, "values"? [{ "value", "label" }], "required", "unique", "maxLength"?, "min"?, "max"?,
 *                  "drillDown"? (a link, §23.15 C11),
 *                  "scale"? (decimals), "format"?, "currencyField"? ("currencyId", "order.currencyId"),
 *                  "rounded"? (money with at most its currency's decimals),
 *                  "quickEntry"? (false: Enter skips it; true: a multi-line text Enter stops on),
 *                  "visibleWhen"? { "field", "values" } (shown only while that field holds one of the values, §23.7),
 *                  "filterable", "sortable", "operators"?, "writable": { "create", "update" } }] }] }
 * </pre>
 *
 * A link (§23.15 C10 to C12; Link) is one of {"report", "params": {name: value}},
 * {"record": key, "id": value}, {"record": {"by": value, "resources": {documentType: key}}, "id": value}
 * or {"list": key, "where": {"and": [{"field", "op", "value"}]}}, plus "unless": a boolean row path
 * that switches it off. A value is {"row": path}, {"param": name} or {"value": x}.
 *
 * Only resources the caller can read are listed, and only fields they can
 * read. A field is writable on create (update) when the caller can create
 * (update) the resource, the field is creatable (updatable) and its write
 * permission, if any, is held. A many-to-one foreign key is a "reference" to
 * the target's resource when the caller can read that resource, a plain
 * integer otherwise.
 *
 * Labels (§23.5) are in the request's language (RequestContext.language),
 * from the bundles' LabelKeys, else humanized.
 *
 * The UI hints (§23.4) follow the same rule: a title, subtitle, column, sort
 * key or currency field the caller can't read is left out (the title falls
 * back to the id, the order to id descending).
 *
 * Answers with an ETag (a hash of the body): a client sending it back in
 * If-None-Match gets 304 until the answer changes. The metadata only
 * describes; every route still checks for itself.
 */
public final class MetaRoutes {

  public static final String PATH = "/meta";
  /** Bumped when a change to this body would break an existing client. */
  public static final int API_VERSION = 1;
  /** Decimals shown for a decimal field without a declared scale. */
  public static final int DEFAULT_SCALE = 2;

  private final ResourceCatalog catalog;
  private final PermissionChecker permissions;
  private final Messages messages;
  private final ObjectMapper json = JsonMapperFactory.newObjectMapper();

  public MetaRoutes(ResourceCatalog catalog, PermissionChecker permissions, Messages messages) {
    this.catalog = Objects.requireNonNull(catalog, "catalog");
    this.permissions = Objects.requireNonNull(permissions, "permissions");
    this.messages = Objects.requireNonNull(messages, "messages");
    permissions.requireDeclared(AuditLog.READ_PERMISSION);
  }

  public void register(Routes routes) {
    routes.get(PATH, this::handle);
  }

  private void handle(Context ctx) throws JsonProcessingException {
    byte[] body = json.writeValueAsBytes(describe(RequestContexts.require(ctx)));
    String etag = etag(body);
    ctx.header("ETag", etag);
    ctx.header("Cache-Control", "private, no-cache");
    if (etag.equals(ctx.header("If-None-Match"))) {
      ctx.status(304);
      return;
    }
    ctx.contentType("application/json").result(body);
  }

  /** The body of GET /meta for this caller. */
  public Map<String, Object> describe(RequestContext rc) {
    Map<String, List<String>> menuResources = new LinkedHashMap<>();
    Map<String, List<String>> menuReports = new LinkedHashMap<>();
    Map<String, List<String>> menuScreens = new LinkedHashMap<>();
    List<Map<String, Object>> resources = new ArrayList<>();
    FieldAccess access = FieldAccess.forPermissions(rc::hasPermission);
    for (Resource r : catalog.all()) {
      if (!can(rc, r, Action.READ)) {
        continue;
      }
      menuResources.computeIfAbsent(r.module(), m -> new ArrayList<>()).add(r.key());
      menuReports.computeIfAbsent(r.module(), m -> new ArrayList<>());
      menuScreens.computeIfAbsent(r.module(), m -> new ArrayList<>());
      resources.add(resource(rc, r, access));
    }
    List<Map<String, Object>> reports = new ArrayList<>();
    for (ResourceCatalog.DeclaredReport d : catalog.reports()) {
      if (!permissions.has(rc, d.report().permission())) {
        continue;
      }
      menuResources.computeIfAbsent(d.module(), m -> new ArrayList<>());
      List<String> moduleReports = menuReports.computeIfAbsent(d.module(), m -> new ArrayList<>());
      if (!d.report().isHidden()) {
        moduleReports.add(d.report().key()); // a hidden one is opened from a record (§23.15 D16)
      }
      menuScreens.computeIfAbsent(d.module(), m -> new ArrayList<>());
      reports.add(report(rc, d));
    }
    List<Map<String, Object>> screens = new ArrayList<>();
    for (ResourceCatalog.DeclaredScreen d : catalog.screens()) {
      if (d.screen().permissions().stream().noneMatch(p -> permissions.has(rc, p))) {
        continue;
      }
      menuResources.computeIfAbsent(d.module(), m -> new ArrayList<>());
      menuReports.computeIfAbsent(d.module(), m -> new ArrayList<>());
      menuScreens.computeIfAbsent(d.module(), m -> new ArrayList<>()).add(d.screen().key());
      screens.add(screen(rc, d));
    }
    Language language = rc.language();
    List<Map<String, Object>> groups = new ArrayList<>();
    menuResources.forEach((module, keys) -> {
      Map<String, Object> group = new LinkedHashMap<>();
      group.put("module", module);
      group.put("label", messages.label(language, module, LabelKeys.module(module)));
      group.put("resources", keys);
      group.put("reports", menuReports.get(module));
      group.put("screens", menuScreens.getOrDefault(module, List.of()));
      groups.add(group);
    });
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("apiVersion", API_VERSION);
    out.put("language", language.code());
    out.put("menu", groups);
    out.put("resources", resources);
    out.put("reports", reports);
    out.put("screens", screens);
    return out;
  }

  // ---- screens (§23.12) ----

  private Map<String, Object> screen(RequestContext rc, ResourceCatalog.DeclaredScreen d) {
    Language language = rc.language();
    Screen s = d.screen();
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("key", s.key());
    out.put("label", messages.label(language, s.key(), LabelKeys.screen(s.key())));
    out.put("module", d.module());
    out.put("path", s.path());
    Map<String, Boolean> can = new LinkedHashMap<>();
    s.capabilities().forEach((name, permission) -> can.put(name, permissions.has(rc, permission)));
    out.put("can", can);
    Map<String, String> texts = new LinkedHashMap<>();
    for (String t : s.texts()) {
      texts.put(t, messages.label(language, t, LabelKeys.screenText(s.key(), t)));
    }
    out.put("texts", texts);
    Map<String, List<Map<String, Object>>> values = new LinkedHashMap<>();
    s.values().forEach((list, codes) -> values.put(list, codes.stream()
        .map(code -> pair("value", code, "label", messages.label(language, code,
            LabelKeys.screenValue(s.key(), list, code))))
        .toList()));
    out.put("values", values);
    Map<String, List<Map<String, Object>>> groups = new LinkedHashMap<>();
    s.fields().forEach((group, list) -> {
      boolean writer = s.writers(group).stream().anyMatch(c -> permissions.has(rc, s.capabilities().get(c)));
      groups.put(group, list.stream().map(f -> screenField(rc, s, values, f, writer)).toList());
    });
    out.put("fields", groups);
    return out;
  }

  /** Like a resource's field (§23.6), so the client renders both with the same inputs. */
  private Map<String, Object> screenField(RequestContext rc, Screen s, Map<String, List<Map<String, Object>>> values,
      ScreenField f, boolean writer) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("name", f.name());
    out.put("label", messages.label(rc.language(), f.name(), LabelKeys.screenText(s.key(), f.name())));
    out.put("type", f.type());
    if (f.valueList() != null) {
      out.put("values", values.get(f.valueList()));
    }
    out.put("required", f.isRequired());
    if (f.isMultiple()) {
      out.put("multiple", true);
    }
    putIfSet(out, "maxLength", f.maxLength());
    putIfSet(out, "min", f.min());
    putIfSet(out, "max", f.max());
    if (f.type().equals("decimal")) {
      out.put("scale", DEFAULT_SCALE);
    }
    f.lookup().flatMap(p -> lookup(rc, p)).ifPresent(lookup -> out.put("lookup", lookup));
    out.put("writable", pair("create", writer && f.isCreatable(), "update", writer && f.isUpdatable()));
    if (f.visibleField() != null) {
      out.put("visibleWhen", pair("field", f.visibleField(), "values", f.visibleValues()));
    }
    return out;
  }

  // ---- reports (§23.11) ----

  private Map<String, Object> report(RequestContext rc, ResourceCatalog.DeclaredReport d) {
    Language language = rc.language();
    Report r = d.report();
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("key", r.key());
    out.put("label", messages.label(language, r.key(), LabelKeys.report(r.key())));
    out.put("module", d.module());
    out.put("method", "GET");
    out.put("path", r.path());
    List<Map<String, Object>> params = new ArrayList<>();
    for (ActionParam p : r.params()) {
      params.add(param(rc, LabelKeys.reportParam(r.key(), p.name()), p));
    }
    out.put("params", params);
    List<Map<String, Object>> figures = new ArrayList<>();
    for (Report.Figure f : r.figures()) {
      Map<String, Object> figure = new LinkedHashMap<>();
      figure.put("path", f.path());
      figure.put("label", messages.label(language, lastSegment(f.path()), LabelKeys.reportFigure(r.key(), f.path())));
      figure.put("type", f.type().name());
      if (f.format() != null) {
        figure.put("format", f.format().name().toLowerCase(Locale.ROOT));
      }
      if (f.format() == Format.MONEY) {
        putIfSet(figure, "currencyField", r.currency());
      }
      Link figureDrill = r.figureDrillDowns().get(f.path());
      figure.put("drillDown", figureDrill == null ? null : link(rc, figureDrill).orElse(null));
      figures.add(figure);
    }
    out.put("figures", figures);
    out.put("rows", r.rows());
    out.put("level", r.level());
    out.put("emphasis", r.emphasis());
    // where a row leads (§23.15 C10); null: nowhere, or a target the caller can't read
    out.put("drillDown", r.rowDrillDown() == null ? null : link(rc, r.rowDrillDown()).orElse(null));
    List<Map<String, Object>> columns = new ArrayList<>();
    for (Report.Column c : r.columns()) {
      Map<String, Object> column = new LinkedHashMap<>();
      column.put("path", c.path());
      column.put("label", messages.label(language, lastSegment(c.path()), LabelKeys.reportColumn(r.key(), c.path())));
      column.put("type", c.type().name());
      if (c.type() == FieldType.DECIMAL) {
        column.put("scale", DEFAULT_SCALE);
      }
      if (c.format() != null) {
        column.put("format", c.format().name().toLowerCase(Locale.ROOT));
      }
      if (c.format() == Format.MONEY) {
        putIfSet(column, "currencyField", r.currency());
      }
      Object[] constants = c.type().javaType().getEnumConstants();
      if (constants != null) {
        List<Map<String, Object>> values = new ArrayList<>();
        for (Object constant : constants) {
          Enum<?> value = (Enum<?>) constant;
          values.add(pair("value", value.name(), "label", messages.label(language, value.name(),
              LabelKeys.enumValue(value))));
        }
        column.put("values", values);
      }
      column.put("total", c.total());
      Link drill = r.columnDrillDowns().get(c.path());
      column.put("drillDown", drill == null ? null : link(rc, drill).orElse(null));
      columns.add(column);
    }
    out.put("columns", columns);
    out.put("totals", r.totals());
    out.put("hidden", r.isHidden());
    out.put("export", r.isFiguresOnly() ? List.of() : Arrays.stream(ExportFormat.values())
        .filter(ExportFormat.REPORT::contains).map(f -> f.extension).toList());
    return out;
  }

  private static String lastSegment(String path) {
    return path.substring(path.lastIndexOf('.') + 1);
  }

  private Map<String, Object> resource(RequestContext rc, Resource r, FieldAccess access) {
    boolean create = can(rc, r, Action.CREATE);
    boolean update = can(rc, r, Action.UPDATE);
    Map<String, Object> can = new LinkedHashMap<>();
    can.put("read", true);
    can.put("create", create);
    can.put("update", update);
    can.put("delete", can(rc, r, Action.DELETE));
    can.put("history", permissions.has(rc, AuditLog.READ_PERMISSION));
    can.put("print", catalog.isPrintable(r));

    EntityDefinition<?> entity = r.entity();
    List<? extends Field<?, ?>> readable = entity.readableFields(access);
    List<Map<String, Object>> fields = new ArrayList<>();
    Map<String, Link> drillDowns = catalog.drillDowns(r.key());
    for (Field<?, ?> f : readable) {
      Map<String, Object> field = field(rc, r.key(), entity, f, access, create, update);
      // where the value leads (§23.15 C11), only when it leads somewhere the caller can go
      Link drill = drillDowns.get(f.name());
      if (drill != null) {
        link(rc, drill).ifPresent(l -> field.put("drillDown", l));
      }
      // shown only while another field holds one of some values (§23.7), as a screen field's
      if (r.layout() != null) {
        r.layout().visibleWhen(f).filter(v -> access.canRead(v.on())).ifPresent(v -> field.put("visibleWhen",
            pair("field", v.on().name(), "values", v.values())));
      }
      fields.add(field);
    }
    Language language = rc.language();
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("key", r.key());
    out.put("label", messages.label(language, r.key(), LabelKeys.resource(r.key())));
    out.put("labelOne", messages.label(language, r.key(), LabelKeys.resourceOne(r.key()), LabelKeys.resource(r.key())));
    out.put("module", r.module());
    out.put("path", r.path());
    // several records in one PDF (§29.8): where, and how many at most
    out.put("printBulk", catalog.isPrintable(r)
        ? Map.of("path", r.path() + "/pdf/bulk", "max", EntityEndpoints.MAX_PRINT_IDS)
        : null);
    out.put("can", can);
    out.put("idField", entity.id().name());
    out.put("versionField", entity.versionField() == null ? null : entity.versionField().name());
    Field<?, ?> title = entity.titleField();
    out.put("title", (readable.contains(title) ? title : entity.id()).name());
    out.put("subtitle", entity.subtitleField().filter(readable::contains).map(Field::name).orElse(null));
    out.put("listColumns", listColumns(entity, readable));
    out.put("defaultSort", defaultSort(entity, readable));
    RecordLayout layout = r.layout() != null ? r.layout() : derivedLayout(entity);
    Map<String, Object> described = layout(rc, r, layout, access, create, update, (Boolean) can.get("history"));
    out.put("searchable", !QueryTranslator.searchFields(entity, access).isEmpty());
    out.put("enabledField", enabledField(entity, access).orElse(null));
    out.put("fields", fields);
    out.put("layout", described);
    out.put("actions", actions(rc, r));
    out.put("navigate", navigate(rc, r));
    return out;
  }

  // ---- drill-downs and Navigate (§23.15 C10 to C12) ----

  /** A document's Navigate: each entries resource the caller can read, by its name, with the list of its entries. */
  private List<Map<String, Object>> navigate(RequestContext rc, Resource r) {
    List<Map<String, Object>> out = new ArrayList<>();
    for (ResourceCatalog.Navigate n : catalog.navigate(r.key())) {
      link(rc, n.link()).ifPresent(l -> out.add(pair("label",
          messages.label(rc.language(), n.resourceKey(), LabelKeys.resource(n.resourceKey())), "link", l)));
    }
    return out;
  }

  /**
   * A link as this caller may follow it, or empty when its target is one they
   * can't read; a source link keeps the document types they can open.
   * Values are {"row": path}, {"param": name} or {"value": x} for the client
   * to fill in.
   */
  private Optional<Map<String, Object>> link(RequestContext rc, Link link) {
    Map<String, Object> out = new LinkedHashMap<>();
    switch (link.kind()) {
      case REPORT -> {
        Optional<ResourceCatalog.DeclaredReport> target = catalog.findReport(link.target());
        if (target.isEmpty() || !permissions.has(rc, target.get().report().permission())) {
          return Optional.empty();
        }
        out.put("report", link.target());
        Map<String, Object> params = new LinkedHashMap<>();
        link.params().forEach((name, value) -> params.put(name, value.json()));
        out.put("params", params);
      }
      case RECORD -> {
        if (!readable(rc, link.target())) {
          return Optional.empty();
        }
        out.put("record", link.target());
        out.put("id", link.id().json());
      }
      case SOURCE -> {
        Map<String, Object> resources = new LinkedHashMap<>();
        catalog.sources().forEach((type, key) -> {
          if (readable(rc, key)) {
            resources.put(type, key);
          }
        });
        if (resources.isEmpty()) {
          return Optional.empty();
        }
        out.put("record", pair("by", link.type().json(), "resources", resources));
        out.put("id", link.id().json());
      }
      case LIST -> {
        if (!readable(rc, link.target())) {
          return Optional.empty();
        }
        out.put("list", link.target());
        List<Map<String, Object>> conditions = new ArrayList<>();
        for (Link.Condition c : link.where()) {
          Map<String, Object> condition = new LinkedHashMap<>();
          condition.put("field", c.field());
          condition.put("op", c.op().wire());
          condition.put("value", c.value().json());
          conditions.add(condition);
        }
        out.put("where", Map.of("and", conditions));
      }
    }
    putIfSet(out, "unless", link.unless());
    return Optional.of(out);
  }

  private boolean readable(RequestContext rc, String resourceKey) {
    return catalog.find(resourceKey).filter(target -> can(rc, target, Action.READ)).isPresent();
  }

  // ---- layouts (§23.7) ----

  /**
   * The layout as this caller sees it: fields they can't read are left out
   * (and a section left empty), a collection whose child resource they can't
   * read is left out, the history tab needs its permission.
   */
  private Map<String, Object> layout(RequestContext rc, Resource r, RecordLayout layout, FieldAccess access,
      boolean create, boolean update, boolean history) {
    Language language = rc.language();
    List<Map<String, Object>> sections = new ArrayList<>();
    for (RecordLayout.Section s : layout.sections()) {
      List<String> names = readableNames(s.fields(), access);
      if (names.isEmpty()) {
        continue;
      }
      Map<String, Object> section = new LinkedHashMap<>();
      section.put("name", s.name());
      section.put("label", messages.label(language, s.name(), LabelKeys.section(r.key(), s.name())));
      section.put("columns", s.columns());
      section.put("fields", names);
      section.put("promoted", importance(layout, s, RecordLayout.Importance.PROMOTED, access));
      section.put("additional", importance(layout, s, RecordLayout.Importance.ADDITIONAL, access));
      sections.add(section);
    }
    List<Map<String, Object>> collections = new ArrayList<>();
    for (RecordLayout.Collection c : layout.collections()) {
      EntityDefinition<?> child = c.relation().target();
      Optional<Resource> childResource = catalog.forEntity(child);
      if (childResource.isPresent() && !can(rc, childResource.get(), Action.READ)) {
        continue;
      }
      List<Map<String, Object>> columns = new ArrayList<>();
      for (Field<?, ?> f : c.columns()) {
        if (!f.isInternal() && access.canRead(f)) {
          columns.add(field(rc, child.name(), child, f, access, c.editable() && create, c.editable() && update));
        }
      }
      Map<String, Object> collection = new LinkedHashMap<>();
      collection.put("name", c.name());
      collection.put("label", messages.label(language, c.name(),
          LabelKeys.collection(r.key(), c.name(), child.name())));
      collection.put("entity", child.name());
      collection.put("source", childResource.map(target -> source(target, c)).orElse(null));
      collection.put("editable", c.editable() && (create || update));
      collection.put("fixedRows", c.fixedRows());
      collection.put("columns", columns);
      collection.put("footerSums", readableNames(c.footerSums(), access));
      collections.add(collection);
    }
    List<Map<String, Object>> tabs = new ArrayList<>();
    for (String tab : layout.tabs()) {
      if (!tab.equals(RecordLayout.HISTORY) || history) {
        Map<String, Object> t = new LinkedHashMap<>();
        t.put("name", tab);
        t.put("label", messages.label(language, tab, LabelKeys.tab(r.key(), tab)));
        t.put("custom", layout.isCustomTab(tab));
        Map<String, String> texts = new LinkedHashMap<>();
        for (String text : layout.tabTexts(tab)) {
          texts.put(text, messages.label(language, text, LabelKeys.tabText(r.key(), tab, text)));
        }
        t.put("texts", texts);
        tabs.add(t);
      }
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("derived", r.layout() == null);
    out.put("sections", sections);
    out.put("collections", collections);
    out.put("summary", readableNames(layout.summary(), access));
    out.put("tabs", tabs);
    out.put("factboxes", factboxes(rc, r));
    return out;
  }

  /**
   * The layout's FactBoxes (§23.15 D16) the caller can open: those whose
   * report they may run or whose list they may read; a list's columns are
   * those of its fields they can read.
   */
  private List<Map<String, Object>> factboxes(RequestContext rc, Resource r) {
    List<Map<String, Object>> out = new ArrayList<>();
    FieldAccess access = FieldAccess.forPermissions(rc::hasPermission);
    for (FactBox f : catalog.factboxes(r.key())) {
      Optional<Map<String, Object>> link = link(rc, f.link());
      if (link.isEmpty()) {
        continue;
      }
      Map<String, Object> box = new LinkedHashMap<>();
      box.put("name", f.name());
      box.put("label", messages.label(rc.language(), f.name(), LabelKeys.factbox(r.key(), f.name())));
      box.put("link", link.get());
      if (f.link().kind() == Link.Kind.LIST) {
        EntityDefinition<?> target = catalog.find(f.link().target()).orElseThrow().entity();
        box.put("columns", f.columns().stream()
            .filter(c -> target.field(c).filter(x -> !x.isInternal() && access.canRead(x)).isPresent()).toList());
        box.put("limit", f.limit());
      }
      out.add(box);
    }
    return out;
  }

  /**
   * Where a collection's rows come from when its child is a resource: QUERY
   * {resource path} where {field} equals the record's id. Otherwise null: the
   * rows come with the record (documents, §23.8).
   */
  private static Map<String, Object> source(Resource target, RecordLayout.Collection c) {
    String fk = c.relation().foreignKey();
    return target.entity().fields().stream().filter(f -> f.column().equals(fk) && !f.isInternal()).findFirst()
        .<Map<String, Object>>map(f -> pair("resource", target.key(), "field", f.name()))
        .orElse(null);
  }

  /** The section's readable fields of this importance, in the section's order (§23.15 D14). */
  private static List<String> importance(RecordLayout layout, RecordLayout.Section s,
      RecordLayout.Importance level, FieldAccess access) {
    return readableNames(s.fields().stream().filter(f -> layout.importance(f) == level).toList(), access);
  }

  private static List<String> readableNames(List<Field<?, ?>> fields, FieldAccess access) {
    return fields.stream().filter(f -> !f.isInternal() && access.canRead(f)).map(Field::name).toList();
  }

  /**
   * The layout of an entity that declares none: its own fields ("general", in
   * declaration order), the server-filled ones ("record": created / updated
   * at and by), a read-only table per one-to-many relation (its target's list
   * columns), the history tab.
   */
  static RecordLayout derivedLayout(EntityDefinition<?> entity) {
    RecordLayout layout = RecordLayout.of(entity);
    List<Field<?, ?>> own = new ArrayList<>();
    List<Field<?, ?>> record = new ArrayList<>();
    List<String> audit = new ArrayList<>();
    for (String column : new String[] { entity.createdAtColumn(), entity.createdByColumn(),
        entity.updatedAtColumn(), entity.updatedByColumn() }) {
      if (column != null) {
        audit.add(column);
      }
    }
    for (Field<?, ?> f : entity.fields()) {
      if (f.isInternal() || f.isId() || f.isVersion() || f.column().equals(entity.softDeleteColumn())) {
        continue;
      }
      (audit.contains(f.column()) ? record : own).add(f);
    }
    if (!own.isEmpty()) {
      layout.section("general", 2, own.toArray(Field<?, ?>[]::new));
    }
    if (!record.isEmpty()) {
      layout.section("record", 2, record.toArray(Field<?, ?>[]::new));
    }
    for (Relation<?, ?> rel : entity.relations()) {
      if (rel.kind() != Relation.Kind.ONE_TO_MANY) {
        continue;
      }
      EntityDefinition<?> child = rel.target();
      List<Field<?, ?>> columns = new ArrayList<>(child.listColumns());
      if (columns.isEmpty()) {
        for (Field<?, ?> f : child.fields()) {
          if (!f.isInternal() && !child.isHousekeeping(f)) {
            columns.add(f);
          }
        }
      }
      if (!columns.isEmpty()) {
        layout.collection(rel, c -> c.columns(columns.toArray(Field<?, ?>[]::new)));
      }
    }
    return layout;
  }

  /**
   * The actions the caller holds the permission for: what a button and its
   * dialog need. Whether a record action applies to one record is in that
   * record's _meta.
   */
  private List<Map<String, Object>> actions(RequestContext rc, Resource r) {
    Language language = rc.language();
    List<Map<String, Object>> out = new ArrayList<>();
    for (ResourceAction a : r.actions()) {
      if (!permissions.has(rc, a.permission())) {
        continue;
      }
      Map<String, Object> action = new LinkedHashMap<>();
      action.put("name", a.name());
      action.put("label", messages.label(language, a.name(), LabelKeys.action(r.key(), a.name())));
      action.put("scope", a.scope().name().toLowerCase(Locale.ROOT));
      action.put("method", a.method());
      action.put("path", r.path() + (a.scope() == ResourceAction.Scope.RECORD ? "/{id}" : "") + a.suffix());
      action.put("confirm", a.needsConfirmation());
      // on selected rows (§23.15 B8): where, how many at most, the question with {count} left to fill
      if (catalog.isBulk(r.key(), a.name())) {
        Map<String, Object> bulk = new LinkedHashMap<>();
        bulk.put("path", EntityEndpoints.bulkPath(r.path(), a));
        bulk.put("max", BulkActions.MAX_IDS);
        bulk.put("confirm", a.needsConfirmation()
            ? messages.label(language, a.name(), LabelKeys.actionBulkConfirm(r.key(), a.name()))
            : null);
        action.put("bulk", bulk);
      } else {
        action.put("bulk", null);
      }
      List<Map<String, Object>> params = new ArrayList<>();
      for (ActionParam p : a.params()) {
        params.add(param(rc, LabelKeys.actionParam(r.key(), a.name(), p.name()), p));
      }
      action.put("params", params);
      out.add(action);
    }
    return out;
  }

  /** Like a field (§23.6): name, label, type (ref, values), required, bounds. */
  private Map<String, Object> param(RequestContext rc, String[] labelKeys, ActionParam p) {
    Language language = rc.language();
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("name", p.name());
    out.put("label", messages.label(language, p.name(), labelKeys));
    Optional<Resource> ref = p.referencedEntity().flatMap(catalog::forEntity)
        .filter(target -> can(rc, target, Action.READ));
    out.put("type", ref.isPresent() ? "reference" : p.type().name());
    ref.ifPresent(target -> out.put("ref", target.key()));
    Object[] constants = p.type().javaType().getEnumConstants();
    if (constants != null) {
      List<Map<String, Object>> values = new ArrayList<>();
      for (Object c : constants) {
        Enum<?> value = (Enum<?>) c;
        values.add(pair("value", value.name(), "label", messages.label(language, value.name(),
            LabelKeys.enumValue(value))));
      }
      out.put("values", values);
    }
    out.put("required", p.isRequired());
    out.put("secret", p.isSecret());
    if (p.defaultsToWorkDate()) {
      out.put("default", "workDate");
    }
    putIfSet(out, "maxLength", p.maxLength());
    putIfSet(out, "min", p.min());
    putIfSet(out, "max", p.max());
    if (p.type() == FieldType.DECIMAL) {
      out.put("scale", DEFAULT_SCALE);
    }
    lookup(rc, p).ifPresent(lookup -> out.put("lookup", lookup));
    return out;
  }

  /** The entity's enabled flag, when it has one the caller can read and filter on. */
  private static Optional<String> enabledField(EntityDefinition<?> entity, FieldAccess access) {
    return entity.enabledField().filter(f -> access.canRead(f) && f.isFilterable()).map(Field::name);
  }

  /**
   * A lookup(...) parameter's picker: only when the caller can read the
   * target resource and the looked-up field; otherwise the
   * parameter stays a text box.
   */
  private Optional<Map<String, Object>> lookup(RequestContext rc, ActionParam p) {
    Optional<Resource> target = p.lookupEntity().flatMap(catalog::forEntity)
        .filter(r -> can(rc, r, Action.READ));
    if (target.isEmpty()) {
      return Optional.empty();
    }
    FieldAccess access = FieldAccess.forPermissions(rc::hasPermission);
    EntityDefinition<?> entity = target.get().entity();
    if (!entity.field(p.lookupField()).map(access::canRead).orElse(false)) {
      return Optional.empty();
    }
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("resource", target.get().key());
    out.put("field", p.lookupField());
    List<Map<String, Object>> where = new ArrayList<>();
    for (ActionParam.LookupCondition c : p.lookupWhere()) {
      where.add(c.param() != null ? pair("field", c.field(), "param", c.param())
          : pair("field", c.field(), "value", c.value()));
    }
    // A picker offers enabled rows only (docs/ARCHITECTURE.md §35.5), whether or not the lookup says so.
    enabledField(entity, access)
        .filter(name -> p.lookupWhere().stream().noneMatch(c -> c.field().equals(name)))
        .ifPresent(name -> where.add(pair("field", name, "value", true)));
    out.put("where", where);
    return Optional.of(out);
  }

  /**
   * @param labelKey the resource key, or the child entity's name for a
   *                 collection's columns: where its label keys start
   */
  private Map<String, Object> field(RequestContext rc, String labelKey, EntityDefinition<?> entity, Field<?, ?> f,
      FieldAccess access, boolean create, boolean update) {
    Language language = rc.language();
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("name", f.name());
    out.put("label", messages.label(language, f.name(), LabelKeys.field(labelKey, f.name())));
    Optional<Resource> ref = catalog.referenceOf(entity, f).filter(target -> can(rc, target, Action.READ));
    out.put("type", ref.isPresent() ? "reference" : f.type().name());
    ref.ifPresent(target -> out.put("ref", target.key()));
    Object[] constants = f.type().javaType().getEnumConstants();
    if (constants != null) {
      List<Map<String, Object>> values = new ArrayList<>();
      for (Object c : constants) {
        Enum<?> value = (Enum<?>) c;
        values.add(pair("value", value.name(), "label", messages.label(language, value.name(),
            LabelKeys.enumValue(value))));
      }
      out.put("values", values);
    }
    if (!f.values().isEmpty()) {
      out.put("type", "enum");
      out.put("values", f.values().stream().map(value -> pair("value", value, "label",
          messages.label(language, value, LabelKeys.fieldValue(labelKey, f.name(), value)))).toList());
    }
    out.put("required", f.isRequired());
    out.put("unique", f.isUnique());
    putIfSet(out, "maxLength", f.maxLength());
    putIfSet(out, "min", f.min());
    putIfSet(out, "max", f.max());
    if (f.type() == FieldType.DECIMAL) {
      out.put("scale", f.scale() == null ? DEFAULT_SCALE : f.scale());
    }
    if (f.format() != null) {
      out.put("format", f.format().name().toLowerCase(Locale.ROOT));
    }
    if (f.currency() != null && !f.currency().isCompany() && access.canRead(f.currency().field())) {
      out.put("currencyField", f.currency().path());
    }
    if (f.isRounded()) {
      out.put("rounded", true);
    }
    putIfSet(out, "quickEntry", f.quickEntry());
    if (ref.isEmpty()) {
      catalog.lookupOf(entity, f).flatMap(p -> lookup(rc, p)).ifPresent(lookup -> out.put("lookup", lookup));
    }
    out.put("filterable", f.isFilterable());
    out.put("sortable", f.isSortable());
    if (f.isFilterable()) {
      out.put("operators", f.type().operators().stream().map(Operator::wire).toList());
    }
    boolean writable = access.canWrite(f);
    out.put("writable", pair(
        "create", create && writable && f.isCreatable(),
        "update", update && writable && f.isUpdatable()));
    return out;
  }

  /** The columns a list shows first (declared, else the derived default); also an export's default columns. */
  static List<String> listColumns(EntityDefinition<?> entity, List<? extends Field<?, ?>> readable) {
    List<String> declared = entity.listColumns().stream().filter(readable::contains).map(Field::name).toList();
    if (!declared.isEmpty()) {
      return declared;
    }
    return readable.stream().filter(f -> !entity.isHousekeeping(f))
        .map(Field::name).toList();
  }

  private static List<Map<String, Object>> defaultSort(EntityDefinition<?> entity,
      List<? extends Field<?, ?>> readable) {
    List<Map<String, Object>> out = new ArrayList<>();
    for (SortKey k : entity.defaultSort()) {
      if (readable.contains(k.field())) {
        out.add(pair("field", k.field().name(), "dir", k.descending() ? "desc" : "asc"));
      }
    }
    if (out.isEmpty()) {
      out.add(pair("field", entity.id().name(), "dir", "desc"));
    }
    return out;
  }

  private boolean can(RequestContext rc, Resource r, Action action) {
    return r.permission(action).map(p -> permissions.has(rc, p)).orElse(false);
  }

  /**
   * A two-key object in this key order. Every object in the body keeps a
   * fixed key order, so the same answer always hashes to the same ETag.
   */
  private static Map<String, Object> pair(String k1, Object v1, String k2, Object v2) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put(k1, v1);
    out.put(k2, v2);
    return out;
  }

  private static void putIfSet(Map<String, Object> out, String key, Object value) {
    if (value != null) {
      out.put(key, value);
    }
  }

  private static String etag(byte[] body) {
    try {
      byte[] hash = MessageDigest.getInstance("SHA-256").digest(body);
      return "\"" + Base64.getUrlEncoder().withoutPadding().encodeToString(hash) + "\"";
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is not available", e);
    }
  }
}
