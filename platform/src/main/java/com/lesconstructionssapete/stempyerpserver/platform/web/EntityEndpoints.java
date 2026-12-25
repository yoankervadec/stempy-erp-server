package com.lesconstructionssapete.stempyerpserver.platform.web;

import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ErpException;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfMerger;
import com.lesconstructionssapete.stempyerpserver.platform.error.ErrorCategory;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceCatalog.Resource;
import java.net.URI;
import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditHistory;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditRecord;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.CurrencyResolver;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldAccess;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Operator;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ServiceUnavailableException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.events.EventBus;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.LabelKeys;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.CompanyHeaders;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfPages;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfRenderer;
import com.lesconstructionssapete.stempyerpserver.platform.query.FilterNode;
import com.lesconstructionssapete.stempyerpserver.platform.query.QueryExecutor;
import com.lesconstructionssapete.stempyerpserver.platform.query.QueryLimits;
import com.lesconstructionssapete.stempyerpserver.platform.query.QuerySpec;
import com.lesconstructionssapete.stempyerpserver.platform.query.QuerySpecParser;
import com.lesconstructionssapete.stempyerpserver.platform.query.QueryTranslator;
import com.lesconstructionssapete.stempyerpserver.platform.query.SQLQuery;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.UserDirectory;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged;
import com.lesconstructionssapete.stempyerpserver.platform.write.FieldChanges;
import com.lesconstructionssapete.stempyerpserver.platform.write.SQLWrite;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteBuilder;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;
import com.lesconstructionssapete.stempyerpserver.platform.write.MoneyCurrencies;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteExecutor;

import io.javalin.http.Context;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import io.javalin.http.Handler;

/**
 * Generic HTTP endpoints driven by an EntityDefinition alone, so a module gets
 * working routes for an entity in one line:
 *
 * <pre>
 * crud.register(routes, "/masterdata/products", Product.DEF, "masterdata.product");
 *
 * QUERY  /masterdata/products        search (QuerySpecParser body)    masterdata.product.read    200 page, hasMore
 * QUERY  /masterdata/products/count  how many rows (same body)        masterdata.product.read    200 count, more
 * GET    /masterdata/products/{id}   one row                          masterdata.product.read    200 row
 * POST   /masterdata/products        create { field: value }          masterdata.product.create  201 row
 * PATCH  /masterdata/products/{id}   update { version, field: value } masterdata.product.update  200 row
 * DELETE /masterdata/products/{id}?version=N   soft delete            masterdata.product.delete  204
 * </pre>
 *
 * Rules every route follows:
 * - The caller must hold the route's permission (403 PERMISSION_DENIED).
 * - Everything is scoped to the caller's company and hides soft-deleted rows;
 * company_id and the audit columns come from the request, never the body.
 * - Only fields the caller may read are shown, filtered on or accepted; only
 * fields they may write are accepted (FieldAccess).
 * - Bodies are validated BEFORE a connection is taken (422 with every field
 * error); database checks (unique values, same-company references) run in the
 * transaction (WriteExecutor).
 * - Updates and deletes carry the version the client last read: 409
 * VERSION_CONFLICT if someone changed the row since.
 * - Every write publishes an EntityChanged event in its transaction.
 * - Writes answer with the row as the caller now sees it.
 *
 * A platform service built once by ModuleHost and published in the
 * ServiceRegistry; modules resolve it in registerRoutes(). Entities whose
 * writes need business rules get a hand-written controller and orchestrator
 * instead, and register only READ here.
 */
public final class EntityEndpoints {

  private static final Logger LOG = LoggerFactory.getLogger(EntityEndpoints.class);

  /** What a route set allows; the permission is "{prefix}.{action}". */
  public enum Action {
    READ, CREATE, UPDATE, DELETE;

    public String permission(String prefix) {
      return prefix + "." + name().toLowerCase(Locale.ROOT);
    }
  }

  /** The QUERY response body. */
  public record Page(List<Map<String, Object>> data, PageInfo page) {
  }

  /** @param hasMore another page follows (one row more than the limit was there) */
  public record PageInfo(int limit, int offset, boolean hasMore) {
  }

  /** The first {@code limit} of {@code rows} read with one row of look-ahead, and whether there were more. */
  private static Page page(List<Map<String, Object>> rows, int limit, int offset) {
    boolean more = rows.size() > limit;
    return new Page(more ? new ArrayList<>(rows.subList(0, limit)) : rows, new PageInfo(limit, offset, more));
  }

  private static final TypeReference<Map<String, Object>> BODY_TYPE = new TypeReference<>() {
  };

  private final UnitOfWorkFactory uowFactory;
  private final QuerySpecParser parser;
  private final QueryTranslator translator;
  /** The list's translator with bigger pages, for reading an export in chunks. */
  private final QueryTranslator exportTranslator;
  private final QueryExecutor queries = new QueryExecutor();
  private final WriteBuilder writes = new WriteBuilder();
  private final MoneyCurrencies currencies;
  private final WriteExecutor writer;
  private final PermissionChecker permissions;
  private final EventBus eventBus;
  private final Clock clock;
  private final QueryLimits limits;
  private final AuditLog audit;
  private final Supplier<Optional<UserDirectory>> userDirectory;
  private final ResourceCatalog catalog;
  private final Messages messages;
  private final ReferenceTitles references;
  private final RecordMeta recordMeta;
  private final BulkActions bulkActions;

  /**
   * @param clock         should tick in whole seconds, like a MySQL DATETIME
   * @param userDirectory names the users in histories; looked up per request
   *                      (the users module publishes it after this is built),
   *                      empty: histories show user ids only
   * @param catalog       where register() and declareWrite() record the
   *                      resources GET /meta describes
   * @param messages      labels for histories (field names, actions)
   */
  /** Entity name -> the earlier entity names its records' history also shows (historyAlso). */
  private final Map<String, List<String>> historyAlso = new java.util.concurrent.ConcurrentHashMap<>();

  public EntityEndpoints(UnitOfWorkFactory uowFactory, QueryLimits limits, PermissionChecker permissions,
      EventBus eventBus, Clock clock, AuditLog audit, Supplier<Optional<UserDirectory>> userDirectory,
      ResourceCatalog catalog, Messages messages) {
    this(uowFactory, limits, permissions, eventBus, clock, audit, userDirectory, catalog, messages,
        Optional::empty);
  }

  /**
   * As above, with the CurrencyResolver rounded money fields need
   * (docs/ARCHITECTURE.md §5.4), looked up when first used (a module
   * publishes it after this is built).
   */
  public EntityEndpoints(UnitOfWorkFactory uowFactory, QueryLimits limits, PermissionChecker permissions,
      EventBus eventBus, Clock clock, AuditLog audit, Supplier<Optional<UserDirectory>> userDirectory,
      ResourceCatalog catalog, Messages messages, Supplier<Optional<CurrencyResolver>> currencyResolver) {
    this.currencies = new MoneyCurrencies(Objects.requireNonNull(currencyResolver, "currencyResolver"));
    this.writer = new WriteExecutor(currencies);
    this.uowFactory = Objects.requireNonNull(uowFactory, "uowFactory");
    this.permissions = Objects.requireNonNull(permissions, "permissions");
    this.eventBus = Objects.requireNonNull(eventBus, "eventBus");
    this.clock = Objects.requireNonNull(clock, "clock");
    this.limits = Objects.requireNonNull(limits, "limits");
    this.audit = Objects.requireNonNull(audit, "audit");
    this.userDirectory = Objects.requireNonNull(userDirectory, "userDirectory");
    this.catalog = Objects.requireNonNull(catalog, "catalog");
    this.messages = Objects.requireNonNull(messages, "messages");
    this.references = new ReferenceTitles(catalog, permissions);
    this.recordMeta = new RecordMeta(permissions, messages, currencies, catalog);
    this.bulkActions = new BulkActions(permissions, messages);
    this.parser = new QuerySpecParser(limits);
    this.translator = new QueryTranslator(limits);
    this.exportTranslator = new QueryTranslator(new QueryLimits(limits.maxDepth(), limits.maxConditions(),
        limits.maxSorts(), EXPORT_CHUNK, EXPORT_CHUNK, limits.maxInList(), limits.maxRelationHops()));
  }

  /** The money fields' currencies, shared with DocumentEndpoints. */
  MoneyCurrencies currencies() {
    return currencies;
  }

  /**
   * Registers the routes for {@code actions} (all of them if none given) and
   * records the entity as a resource in the ResourceCatalog. Fails at startup
   * if a needed permission isn't declared, DELETE is asked for an entity
   * without soft delete, or the entity is already registered.
   */
  public <E> void register(Routes routes, String path, EntityDefinition<E> entity, String permissionPrefix,
      Action... actions) {
    Set<Action> allowed = actions.length == 0 ? EnumSet.allOf(Action.class) : EnumSet.of(actions[0], actions);
    String one = path + "/{id}";
    if (allowed.contains(Action.READ)) {
      routes.query(path, query(entity, Action.READ.permission(permissionPrefix)));
      routes.query(path + "/export", export(entity, Action.READ.permission(permissionPrefix)));
      routes.query(path + "/count", count(entity, Action.READ.permission(permissionPrefix)));
      routes.get(path + "/new", newRecord(entity)); // before {id}, so "new" is never taken for an id
      routes.get(one, get(entity, Action.READ.permission(permissionPrefix)));
      routes.get(one + "/history", history(entity, Action.READ.permission(permissionPrefix)));
    }
    if (allowed.contains(Action.CREATE)) {
      routes.post(path, create(entity, Action.CREATE.permission(permissionPrefix)));
    }
    if (allowed.contains(Action.UPDATE)) {
      routes.patch(one, update(entity, Action.UPDATE.permission(permissionPrefix)));
    }
    if (allowed.contains(Action.DELETE)) {
      if (entity.softDeleteColumn() == null) {
        throw new IllegalStateException(entity.name() + " has no soft delete; DELETE is not supported");
      }
      routes.delete(one, delete(entity, Action.DELETE.permission(permissionPrefix)));
    }
    catalog.add(path, entity, permissionPrefix, allowed);
  }

  /**
   * Tells the catalog that a hand-written route serves {@code action} for an
   * entity registered here (at least READ), with the same body shape as the
   * generic one and on the same path, so the generic UI form works for it.
   * E.g. accounts: POST and PATCH /gl/accounts need gl.account.manage.
   */
  public void declareWrite(EntityDefinition<?> entity, Action action, String permission) {
    permissions.requireDeclared(permission);
    catalog.declareWrite(entity, action, permission);
  }

  /** Creates a record from a JSON body: its id. */
  @FunctionalInterface
  public interface Creator {
    long create(RequestContext rc, JsonNode body);
  }

  /** Changes a record from a JSON body ({version, field: value}). */
  @FunctionalInterface
  public interface Updater {
    void update(RequestContext rc, long id, JsonNode body);
  }

  /**
   * Hand-written POST {path} and PATCH {path}/{id} for an entity registered
   * here (at least READ), both needing {@code permission} (declareWrite): the
   * service checks and writes, and each answers with the row as GET shows it,
   * POST with 201 and a Location. A PATCH's 409 VERSION_CONFLICT carries the
   * row as it is now. E.g. accounts, users and roles.
   */
  public void writes(Routes routes, String path, EntityDefinition<?> entity, String permission, Creator create,
      Updater update) {
    declareWrite(entity, Action.CREATE, permission);
    declareWrite(entity, Action.UPDATE, permission);
    routes.post(path, ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = create.create(rc, JsonBodies.read(ctx, JsonNode.class));
      ctx.status(201).header("Location", path + "/" + id).json(read(rc, entity, id)
          .orElseThrow(() -> notFound(entity)));
    });
    routes.patch(path + "/{id}", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = idParam(ctx, entity);
      try {
        update.update(rc, id, JsonBodies.read(ctx, JsonNode.class));
      } catch (ErpException e) {
        throw withCurrent(e, rc, entity, id);
      }
      ctx.json(read(rc, entity, id).orElseThrow(() -> notFound(entity)));
    });
  }

  /**
   * What a record's state allows (locked fields, no update / delete) and the
   * defaults of a new one, for an entity registered here: shown in "_meta" and
   * GET {path}/new (docs/ARCHITECTURE.md §23.9).
   */
  public void rules(EntityDefinition<?> entity, RecordRules rules) {
    catalog.rules(entity, rules);
  }

  /**
   * Only the generic QUERY on {@code path} (search, filter, sort, page, _refs)
   * and the resource in the catalog, for an entity whose other routes are
   * hand-written (journal entries, periods): the generic list page works,
   * the module keeps its own GET / POST. Answers through decorate() give its
   * records _refs and _meta.
   */
  public <E> void registerQuery(Routes routes, String path, EntityDefinition<E> entity, String permissionPrefix) {
    routes.query(path, query(entity, Action.READ.permission(permissionPrefix)));
    routes.query(path + "/export", export(entity, Action.READ.permission(permissionPrefix)));
    routes.query(path + "/count", count(entity, Action.READ.permission(permissionPrefix)));
    catalog.add(path, entity, permissionPrefix, Set.of(Action.READ));
  }

  /**
   * A hand-written read's answer, made like the generic ones: _refs on the
   * record and on the rows of each collection ({@code collections}: key in the
   * record -> its rows' entity), _meta on the record. {@code record} is the
   * view as JSON-shaped values (e.g. converted by Jackson); it is changed in
   * place and returned.
   */
  public Map<String, Object> decorate(RequestContext rc, EntityDefinition<?> entity, Map<String, Object> record,
      Map<String, EntityDefinition<?>> collections) {
    uowFactory.executeReadOnly(uow -> {
      references.attach(uow, entity, List.of(record), rc);
      collections.forEach((key, child) -> {
        if (record.get(key) instanceof List<?> rows) {
          @SuppressWarnings("unchecked")
          List<Map<String, Object>> lines = (List<Map<String, Object>>) rows;
          references.attach(uow, child, lines, rc);
        }
      });
      catalog.forEntity(entity).ifPresent(r -> record.put("_meta", recordMeta.describe(uow, r, fieldsOnly(record), rc)));
      return null;
    });
    return record;
  }

  /** Describes a screen for GET /meta (docs/ARCHITECTURE.md §23.12); the module serves its routes. */
  public void screen(Screen screen) {
    screen.check();
    screen.permissions().forEach(permissions::requireDeclared);
    screen.capabilities().values().forEach(permissions::requireDeclared);
    catalog.screen(screen);
  }

  /**
   * A report (docs/ARCHITECTURE.md §23.11, §29.2): described for GET /meta,
   * and served from its data(...): GET {path}?param=... answers it as JSON,
   * GET {path}/export?format=csv|xlsx|pdf&param=... as a file. Both need the
   * report's permission and read the parameters the same way (ReportParams).
   */
  public void report(Routes routes, Report report) {
    report.check();
    permissions.requireDeclared(report.permission());
    catalog.report(report);
    routes.get(report.path(), ctx -> {
      RequestContext rc = authorize(ctx, report.permission());
      ctx.json(report.source().answer(rc, ReportParams.from(ctx, report)));
    });
    if (report.isFiguresOnly()) {
      return; // nothing to tabulate: no export
    }
    routes.get(report.path() + "/export", ctx -> {
      RequestContext rc = authorize(ctx, report.permission());
      ExportFormat format = ExportFormat.require(ctx.queryParam("format"), ExportFormat.REPORT);
      ReportParams params = ReportParams.from(ctx, report);
      JsonNode answer = REPORT_JSON.valueToTree(report.source().answer(rc, params));
      ReportExport export = new ReportExport(messages, rc.language(), report, rc.zone());
      if (format == ExportFormat.PDF) {
        pdfExport().write(rc, export.table(params, answer), today(rc), clock.instant()).send(ctx);
      } else {
        export.write(format, params, answer, today(rc)).send(ctx);
      }
      LOG.info("export {} of report {} for user {} in company {}", format.extension, report.key(), rc.userId(),
          rc.companyId());
    });
  }

  private volatile PdfExport.Support pdf;

  /** Documents per bulk print: rendered one after the other (~0.3 s each, more on a small VM). */
  public static final int MAX_PRINT_IDS = 30;

  /** A bulk print's ids left out, with why: "13:NOT_FOUND, 14:NOT_FOUND" (§29.8). */
  public static final String SKIPPED_HEADER = "X-Skipped-Ids";

  /** Refusals that leave one document out of a bulk print; anything else fails it whole. */
  private static final Set<ErrorCategory> SKIPPABLE = EnumSet.of(ErrorCategory.NOT_FOUND, ErrorCategory.FORBIDDEN,
      ErrorCategory.CONFLICT, ErrorCategory.VALIDATION);

  /**
   * GET {path}/{id}/pdf (docs/ARCHITECTURE.md §29.4): the record printed by
   * {@code print}, with the read {@code permission}. In the caller's language
   * unless ?language=fr|en asks for another (an English customer's invoice);
   * inline (a preview opens it) unless ?download=true. /meta says can.print
   * on the resource, and each record's _meta.can.print says whether this one
   * prints now (the permission and RecordRules.canPrint); {@code print}
   * refuses the ones canPrint turns down itself (409, as their state says).
   *
   * <p>
   * Also POST {path}/pdf/bulk (§29.8), {"ids": [...], "language"?: "en"}, the
   * same ?download: one PDF of the documents in the order sent, each rendered
   * on its own (its own page numbers), then joined (PdfMerger). One the caller
   * can't print (gone, not theirs, refused by its own rules) is left out and
   * named in X-Skipped-Ids; none left is 404 NOTHING_TO_PRINT. A renderer
   * outage (503) or a bug (500) fails it whole. At most MAX_PRINT_IDS.
   */
  public void print(Routes routes, String path, EntityDefinition<?> entity, String permission, DocumentPrint print) {
    permissions.requireDeclared(permission);
    catalog.printable(entity, permission);
    // before {id}/pdf is irrelevant: different methods; ResourceAction reserves the "/pdf" record suffix
    routes.post(path + "/pdf/bulk", ctx -> printBulk(ctx, entity, permission, print));
    routes.get(path + "/{id}/pdf", ctx -> {
      RequestContext rc = authorize(ctx, permission);
      long id = idParam(ctx, entity);
      Language language = printLanguage(rc, ctx.queryParam("language"));
      PdfExport export = pdfExport();
      DocumentPrint.Printed printed = print.print(rc, id, export.context(rc, language, clock.instant()));
      byte[] bytes = export.render(printed.page());
      new ExportFile(pdfFileName(printed.fileTitle()),
          ExportFormat.PDF.contentType, bytes).send(ctx, "true".equalsIgnoreCase(ctx.queryParam("download")));
      LOG.info("print {} {} for user {} in company {}", entity.name(), id, rc.userId(), rc.companyId());
    });
  }

  private void printBulk(Context ctx, EntityDefinition<?> entity, String permission, DocumentPrint print) {
    RequestContext rc = authorize(ctx, permission);
    JsonNode body = BulkActions.object(ctx, "{\"ids\": [...], \"language\": \"fr\"}");
    List<Long> ids = BulkActions.ids(body, MAX_PRINT_IDS);
    JsonNode asked = body.get("language");
    if (asked != null && !asked.isNull() && !asked.isTextual()) {
      throw ValidationFailedException.field("language", "INVALID_VALUE", "must be one of fr, en");
    }
    Language language = printLanguage(rc, asked == null || asked.isNull() ? null : asked.asText());
    PdfExport export = pdfExport();
    DocumentPrint.Context context = export.context(rc, language, clock.instant());
    List<byte[]> pdfs = new ArrayList<>();
    String firstTitle = null;
    List<String> skipped = new ArrayList<>();
    for (long id : ids) {
      DocumentPrint.Printed printed;
      try {
        printed = print.print(rc, id, context);
      } catch (ErpException e) {
        if (!SKIPPABLE.contains(e.category())) {
          throw e;
        }
        skipped.add(id + ":" + e.code());
        continue;
      }
      // rendering is outside the try: a renderer outage fails the whole print
      pdfs.add(export.render(printed.page()));
      firstTitle = firstTitle == null ? printed.fileTitle() : firstTitle;
    }
    if (!skipped.isEmpty()) {
      ctx.header(SKIPPED_HEADER, String.join(", ", skipped));
    }
    if (pdfs.isEmpty()) {
      throw new ResourceNotFoundException("NOTHING_TO_PRINT", "None of the " + ids.size()
          + " selected records can be printed");
    }
    String title = pdfs.size() == 1 ? firstTitle
        : messages.label(language, entity.name(), LabelKeys.resource(entity.name())) + " " + today(rc);
    new ExportFile(pdfFileName(title), ExportFormat.PDF.contentType,
        PdfMerger.merge(pdfs)).send(ctx, "true".equalsIgnoreCase(ctx.queryParam("download")));
    LOG.info("print {} {} of {} {} for user {} in company {}", pdfs.size(), entity.name(), ids.size(),
        skipped.isEmpty() ? "" : "(skipped " + skipped + ")", rc.userId(), rc.companyId());
  }

  /** A paged print's next offset, when more remain (§29.8): the client asks again from there. */
  public static final String NEXT_OFFSET_HEADER = "X-Next-Offset";

  /**
   * One page on a module's own print route (§29.4): the language it prints
   * in, and how it is built in a context of that language. Built when its
   * turn comes, so a long print loads one page's data at a time.
   */
  public record PrintJob(Language language, java.util.function.Function<DocumentPrint.Context,
      DocumentPrint.Printed> page) {

    public PrintJob {
      Objects.requireNonNull(language, "language");
      Objects.requireNonNull(page, "page");
    }
  }

  /**
   * A module's own print route, for pages that aren't one record each (a
   * customer's statement for a period, §33.15 step 7b2): each job built and
   * rendered one after the other, as bulk print does (§29.8), each in its own
   * language with its own page numbers, then joined in order. One job keeps
   * its file name; several take {@code manyTitle} and the day. Inline unless
   * ?download=true. No job is 404 NOTHING_TO_PRINT; a refusal or an outage
   * fails it whole. The caller checks the permission and caps the jobs.
   */
  public void sendPrinted(Context ctx, RequestContext rc, List<PrintJob> jobs, String manyTitle) {
    if (jobs.isEmpty()) {
      throw new ResourceNotFoundException("NOTHING_TO_PRINT", "Nothing to print");
    }
    PdfExport export = pdfExport();
    Map<Language, DocumentPrint.Context> contexts = new java.util.EnumMap<>(Language.class);
    List<byte[]> pdfs = new ArrayList<>();
    String firstTitle = null;
    for (PrintJob job : jobs) {
      DocumentPrint.Context context = contexts.computeIfAbsent(job.language(),
          l -> export.context(rc, l, clock.instant()));
      DocumentPrint.Printed printed = job.page().apply(context);
      pdfs.add(export.render(printed.page()));
      firstTitle = firstTitle == null ? printed.fileTitle() : firstTitle;
    }
    String title = pdfs.size() == 1 ? firstTitle : manyTitle + " " + today(rc);
    new ExportFile(pdfFileName(title), ExportFormat.PDF.contentType,
        pdfs.size() == 1 ? pdfs.get(0) : PdfMerger.merge(pdfs))
        .send(ctx, "true".equalsIgnoreCase(ctx.queryParam("download")));
  }

  /** A title as a file name: no characters a file system refuses. */
  private static String pdfFileName(String title) {
    return title.replaceAll("[\\\\/:*?\"<>|]", " ").strip() + ".pdf";
  }

  /** The caller's language, or the one asked for (?language= or "language"): fr or en, else 422. */
  public static Language printLanguage(RequestContext rc, String asked) {
    if (asked == null || asked.isBlank()) {
      return rc.language();
    }
    return Language.fromCode(asked.strip()).orElseThrow(() -> ValidationFailedException.field("language",
        "INVALID_VALUE", "must be one of fr, en"));
  }

  /**
   * What PDF exports need (the renderer, the shared page, company headers,
   * user names); ModuleHost calls it at start. Without it, a PDF is 503
   * PDF_UNAVAILABLE.
   */
  public void usePdf(PdfRenderer renderer, PdfPages pages, Supplier<Optional<CompanyHeaders>> companies) {
    this.pdf = new PdfExport.Support(renderer, pages, companies, userDirectory);
  }

  private PdfExport pdfExport() {
    PdfExport.Support support = pdf;
    if (support == null) {
      throw new ServiceUnavailableException(PdfRenderer.UNAVAILABLE, "No PDF renderer is configured on this server");
    }
    return new PdfExport(support, messages, uowFactory);
  }

  /** Turns a report's answer into the JSON the route sends, for its export. */
  private static final ObjectMapper REPORT_JSON = JsonMapperFactory.newObjectMapper();

  /**
   * How a record of an entity registered here is laid out (sections, child
   * tables, totals, tabs), for GET /meta (docs/ARCHITECTURE.md §23.7). Without
   * one, /meta derives a layout.
   */
  public void layout(EntityDefinition<?> entity, RecordLayout layout) {
    catalog.layout(entity, layout);
  }

  /**
   * Describes an action of an entity registered here, for GET /meta and the
   * records' "_meta". The module registers its route itself.
   */
  public void action(EntityDefinition<?> entity, ResourceAction action) {
    action.check();
    permissions.requireDeclared(action.permission());
    catalog.action(entity, action);
  }

  /**
   * Where a field's value leads when the user opens it (docs/ARCHITECTURE.md
   * §23.15 C11), described in GET /meta as the field's "drillDown". A
   * reference field needs none: the client opens its record already.
   */
  /**
   * A record of {@code entity} was once a record of {@code earlier}, under the
   * same id (a posted invoice its draft, §35.9): its history shows both.
   */
  public void historyAlso(EntityDefinition<?> entity, EntityDefinition<?>... earlier) {
    List<String> names = new ArrayList<>();
    for (EntityDefinition<?> e : earlier) {
      names.add(e.name());
    }
    historyAlso.put(entity.name(), List.copyOf(names));
  }

  public void drillDown(EntityDefinition<?> entity, Field<?, ?> field, Link link) {
    catalog.drillDown(entity, field, link);
  }

  /**
   * Entries posted with these document types come from this resource's
   * records (§23.15 C12): its records get a Navigate to them, and an entry's
   * number opens its record.
   */
  public void source(EntityDefinition<?> entity, String... documentTypes) {
    catalog.source(entity, List.of(documentTypes));
  }

  /**
   * This resource's rows are entries posted by documents (§23.15 C12): {@code type}
   * and {@code id} name the document (both filterable), {@code no} shows its
   * number and opens it.
   */
  public void entries(EntityDefinition<?> entity, Field<?, ?> type, Field<?, ?> id, Field<?, ?> no) {
    catalog.entries(entity, type, id, no);
  }

  /**
   * A Role Center cue (docs/ARCHITECTURE.md §23.15 D15): GET /home counts its
   * list for whoever can read it. Its target is checked with the other links
   * once every module has registered.
   */
  public void cue(Cue cue) {
    catalog.cue(cue);
  }

  /**
   * A Role Center KPI (docs/ARCHITECTURE.md §23.15 D16): GET /home runs its
   * report for whoever may and shows the figure. Checked with the links once
   * every module has registered.
   */
  public void kpi(Kpi kpi) {
    catalog.kpi(kpi);
  }

  /**
   * A picker on a string field that names a record of {@code target} by its
   * {@code targetField} (docs/ARCHITECTURE.md §23.6): a sales line's discount
   * reason by its code, among the enabled DISCOUNT reasons. GET /meta gives
   * the field "lookup": {resource, field, where: [{field, value}]}, shaped
   * like an action parameter's, when the caller can read that resource and
   * field; otherwise it stays a text box. {@code where} narrows the picker
   * to target records whose field (a path, through many-to-one relations)
   * equals the value. The value stays a string: the module still checks it
   * on save. For a resource's field or a collection's column ({@code entity}
   * the line's).
   */
  public <E> void lookup(EntityDefinition<E> entity, Field<E, String> field,
      Supplier<? extends EntityDefinition<?>> target, String targetField, Map<String, ?> where) {
    if (!entity.fields().contains(field)) {
      throw new IllegalArgumentException(field.name() + " is not a field of " + entity.name());
    }
    ActionParam lookup = ActionParam.string(field.name()).lookup(target, targetField);
    new TreeMap<String, Object>(where).forEach(lookup::lookupWhereValue);
    lookup.checkLookup("Field " + entity.name() + "." + field.name(), List.of(lookup));
    catalog.lookup(entity, field, lookup);
  }

  /**
   * A FactBox beside the records of {@code entity}, registered here by any
   * module (docs/ARCHITECTURE.md §23.15 D16): sales puts its statistics on
   * the customer. GET /meta lists it under the resource's layout.
   */
  public void factbox(EntityDefinition<?> entity, FactBox factbox) {
    catalog.factbox(entity, factbox);
  }

  /**
   * Lets a record action declared with {@link #action} run on selected rows
   * (docs/ARCHITECTURE.md §23.15 B8): registers POST {path}{suffix}/bulk,
   * which runs {@code handler} once per id, each in its own transaction (the
   * handler opens it, as the single route's service does), and answers one
   * result per id (BulkActions). GET /meta then describes it under the
   * action's "bulk".
   */
  public void bulk(Routes routes, EntityDefinition<?> entity, ResourceAction action, BulkActions.BulkHandler handler) {
    catalog.bulk(entity, action);
    routes.post(bulkPath(catalog.forEntity(entity).orElseThrow().path(), action),
        bulkActions.handler(action, handler));
  }

  /**
   * Where a record action runs on selected rows: {path}{suffix}/bulk
   * ("/sales/invoices/post/bulk"). Not {path}/bulk{suffix}: Javalin takes the
   * first route that matches, and {path}/{id}{suffix} matches that with id
   * "bulk". This one only a record action whose suffix is "/bulk" would
   * shadow, and ResourceAction refuses that suffix.
   */
  static String bulkPath(String resourcePath, ResourceAction action) {
    return resourcePath + action.suffix() + "/bulk";
  }

  // ---- handlers (public for routes that need a custom path) ----

  /**
   * QUERY: search, filter, sort, page. An empty body means "first page,
   * default order". Each row has its references' titles (_refs); the page says
   * whether another follows (hasMore).
   */
  public <E> Handler query(EntityDefinition<E> entity, String permission) {
    permissions.requireDeclared(permission);
    return ctx -> {
      RequestContext rc = authorize(ctx, permission);
      QuerySpec spec = parser.parse(ctx.body().isBlank() ? Map.of() : JsonBodies.read(ctx, BODY_TYPE.getType()));
      SQLQuery<E> query = translator.translate(entity, spec, rc.companyId(), access(rc), true);
      Page page = uowFactory.executeReadOnly(uow -> {
        Page p = page(queries.listAsMaps(uow, query), spec.limit(), spec.offset());
        references.attach(uow, entity, p.data(), rc);
        return p;
      });
      ctx.json(page);
    };
  }

  /** Rows a count counts at most; past it, "more" (§23.15 D15). */
  public static final int MAX_COUNT = 10_000;

  /** A count's answer: {@code count} rows, or at least that many when {@code more}. */
  public record Count(long count, boolean more) {
  }

  /**
   * QUERY {path}/count (docs/ARCHITECTURE.md §23.15 D15): how many rows the
   * list would show, with the list's own body ("where", "search"; "sort" and
   * "page" are ignored). Lists have no total; this gives one to a cue, a
   * Navigate line or a filtered list's header. At most MAX_COUNT, then
   * "more".
   */
  public <E> Handler count(EntityDefinition<E> entity, String permission) {
    permissions.requireDeclared(permission);
    return ctx -> {
      RequestContext rc = authorize(ctx, permission);
      QuerySpec spec = parser.parse(ctx.body().isBlank() ? Map.of() : JsonBodies.read(ctx, BODY_TYPE.getType()));
      ctx.json(count(rc, entity, spec));
    };
  }

  /** How many rows of {@code entity} match {@code spec} for this caller (read permission not checked here). */
  public <E> Count count(RequestContext rc, EntityDefinition<E> entity, QuerySpec spec) {
    SQLQuery<E> query = translator.count(entity, spec, rc.companyId(), access(rc), MAX_COUNT);
    long n = uowFactory.executeReadOnly(uow -> queries.count(uow, query));
    return n > MAX_COUNT ? new Count(MAX_COUNT, true) : new Count(n, false);
  }

  /** Rows an export reads per query, all in one read-only transaction (one consistent snapshot). */
  private static final int EXPORT_CHUNK = 1_000;

  /** Columns one export may ask for. */
  private static final int MAX_EXPORT_COLUMNS = 100;

  /**
   * QUERY {path}/export?format=csv|xlsx (docs/ARCHITECTURE.md §23.15 B6): the
   * whole list as a file, with the list's own body ("where", "sort", "search";
   * "page" is ignored) and "columns", the field names to export in order
   * (default: the list's columns). Headers and values in the caller's
   * language, references by their titles. More than ListExport.MAX_ROWS rows
   * is 422 TOO_MANY_ROWS: the user filters first.
   */
  public <E> Handler export(EntityDefinition<E> entity, String permission) {
    permissions.requireDeclared(permission);
    return ctx -> {
      RequestContext rc = authorize(ctx, permission);
      ExportFormat format = ExportFormat.require(ctx.queryParam("format"), ExportFormat.LIST);
      Map<String, Object> body = ctx.body().isBlank() ? Map.of() : JsonBodies.read(ctx, BODY_TYPE.getType());
      QuerySpec spec = parser.parse(body);
      FieldAccess access = access(rc);
      List<Field<E, ?>> columns = exportColumns(entity, body.get("columns"), access);
      boolean isPdf = format == ExportFormat.PDF;
      int max = isPdf ? PdfExport.MAX_ROWS : ListExport.MAX_ROWS;
      List<Map<String, Object>> rows = uowFactory.executeReadOnly(uow -> exportRows(uow, entity, spec, rc, access,
          max, isPdf ? "format" : "where"));
      Resource resource = catalog.forEntity(entity).orElseThrow(() -> notFound(entity));
      ListExport export = new ListExport(messages, rc.language(), resource.key(), columns, rc.zone());
      if (isPdf) {
        pdfExport().write(rc, export.table(rows, true, listDetails(rc.language(), spec, rows.size())), today(rc),
            clock.instant()).send(ctx);
      } else {
        export.write(format, rows, today(rc)).send(ctx);
      }
      LOG.info("export {} {} rows of {} for user {} in company {}", format.extension, rows.size(), resource.key(),
          rc.userId(), rc.companyId());
    };
  }

  /** The reader's day, for a file's name: the same day as its "printed at" (§23.15 C13). */
  private LocalDate today(RequestContext rc) {
    return LocalDate.ofInstant(clock.instant(), rc.zone());
  }

  /** A list PDF's details: the search typed, whether a filter applies, how many rows. */
  private List<ExportTable.Entry> listDetails(Language language, QuerySpec spec, int count) {
    List<ExportTable.Entry> out = new ArrayList<>();
    if (spec.search() != null) {
      out.add(new ExportTable.Entry(messages.label(language, "search", "export.search"), spec.search(), null));
    }
    if (spec.where() != null) {
      out.add(new ExportTable.Entry(messages.label(language, "filtered", "export.filtered"), true, null));
    }
    out.add(new ExportTable.Entry(messages.label(language, "rows", "export.rows"), (long) count,
        new ExportTable.Column("", FieldType.LONG, null, 0)));
    return out;
  }

  /**
   * Every row the list would show, read in chunks; more than {@code max} is
   * 422 TOO_MANY_ROWS on {@code field} ("where": filter first; "format": a
   * PDF, take the xlsx).
   */
  private <E> List<Map<String, Object>> exportRows(UnitOfWork uow, EntityDefinition<E> entity, QuerySpec spec,
      RequestContext rc, FieldAccess access, int max, String field) {
    List<Map<String, Object>> all = new ArrayList<>();
    for (int offset = 0;; offset += EXPORT_CHUNK) {
      QuerySpec chunk = new QuerySpec(spec.where(), spec.sort(), EXPORT_CHUNK, offset, spec.search());
      List<Map<String, Object>> read = queries.listAsMaps(uow,
          exportTranslator.translate(entity, chunk, rc.companyId(), access, true));
      boolean more = read.size() > EXPORT_CHUNK;
      List<Map<String, Object>> page = more ? read.subList(0, EXPORT_CHUNK) : read;
      references.attach(uow, entity, page, rc);
      all.addAll(page);
      if (all.size() > max || (more && all.size() >= max)) {
        throw ValidationFailedException.field(field, "TOO_MANY_ROWS",
            "more than " + max + " rows; filter the list first", Map.of("max", max));
      }
      if (!more) {
        return all;
      }
    }
  }

  /** The fields named in an export's "columns", in order; without any, the list's columns. */
  private static <E> List<Field<E, ?>> exportColumns(EntityDefinition<E> entity, Object raw, FieldAccess access) {
    List<Field<E, ?>> readable = entity.readableFields(access);
    if (raw == null || (raw instanceof List<?> l && l.isEmpty())) {
      List<String> names = MetaRoutes.listColumns(entity, readable);
      return readable.stream().filter(f -> names.contains(f.name()))
          .sorted(Comparator.comparingInt(f -> names.indexOf(f.name()))).toList();
    }
    if (!(raw instanceof List<?> names)) {
      throw ValidationFailedException.field("columns", "INVALID_TYPE", "must be an array of field names");
    }
    if (names.size() > MAX_EXPORT_COLUMNS) {
      throw ValidationFailedException.field("columns", "TOO_MANY_COLUMNS",
          "at most " + MAX_EXPORT_COLUMNS + " columns", Map.of("max", MAX_EXPORT_COLUMNS));
    }
    List<FieldError> errors = new ArrayList<>();
    List<Field<E, ?>> out = new ArrayList<>();
    for (int i = 0; i < names.size(); i++) {
      Object name = names.get(i);
      Optional<Field<E, ?>> f = readable.stream().filter(r -> r.name().equals(name)).findFirst();
      if (f.isEmpty()) {
        errors.add(new FieldError("columns[" + i + "]", "UNKNOWN_FIELD", "unknown field '" + name + "'"));
      } else if (!out.contains(f.get())) {
        out.add(f.get());
      }
    }
    if (!errors.isEmpty()) {
      throw new ValidationFailedException("Validation failed", errors);
    }
    return out;
  }

  public <E> Handler get(EntityDefinition<E> entity, String permission) {
    permissions.requireDeclared(permission);
    return ctx -> {
      RequestContext rc = authorize(ctx, permission);
      long id = idParam(ctx, entity);
      ctx.json(uowFactory.executeReadOnly(uow -> row(uow, entity, id, rc))
          .orElseThrow(() -> notFound(entity)));
    };
  }

  /**
   * GET {path}/new: a blank record for a create form (docs/ARCHITECTURE.md
   * §23.9), shaped like GET: every readable field, at its declared default
   * (Field.defaultValue) or the RecordRules' defaults, else null; _refs for the
   * defaulted references; "_meta": {"new": true}. Needs the resource's create
   * permission (a generic or a declared write); 404 if it has none.
   */
  public <E> Handler newRecord(EntityDefinition<E> entity) {
    return ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      Resource r = catalog.forEntity(entity).orElseThrow(() -> notFound(entity));
      permissions.require(rc, r.permission(Action.CREATE).orElseThrow(() -> notFound(entity)));
      Map<String, Object> row = new LinkedHashMap<>();
      for (Field<E, ?> f : entity.readableFields(access(rc))) {
        row.put(f.name(), f.defaultValue());
      }
      uowFactory.executeReadOnly(uow -> {
        if (r.rules() != null) {
          r.rules().defaults(uow, rc).forEach((field, value) -> {
            if (row.containsKey(field)) {
              row.put(field, value);
            }
          });
        }
        references.attach(uow, entity, List.of(row), rc);
        return null;
      });
      row.put("_meta", Map.of("new", true));
      ctx.json(row);
    };
  }

  public <E> Handler create(EntityDefinition<E> entity, String permission) {
    permissions.requireDeclared(permission);
    return ctx -> {
      RequestContext rc = authorize(ctx, permission);
      WriteContext wc = writeContext(rc);
      Map<String, Object> body = JsonBodies.read(ctx, BODY_TYPE.getType());
      SQLWrite<E> checked = writes.insert(entity, body, wc, access(rc)); // the body's own problems, before a connection
      Map<String, Object> created = uowFactory.execute(uow -> {
        long id = insert(uow, entity, body, checked, wc, rc);
        return row(uow, entity, id, rc).orElseThrow(() -> notFound(entity));
      });
      ctx.status(201);
      ctx.header("Location", URI.create(ctx.path() + "/" + created.get(entity.id().name())).toString());
      ctx.json(created);
    };
  }

  public <E> Handler update(EntityDefinition<E> entity, String permission) {
    permissions.requireDeclared(permission);
    return ctx -> {
      RequestContext rc = authorize(ctx, permission);
      long id = idParam(ctx, entity);
      Map<String, Object> patch = JsonBodies.read(ctx, BODY_TYPE.getType());
      Long version = entity.versionField() == null ? null : version(patch.remove(entity.versionField().name()));
      WriteContext wc = writeContext(rc);
      SQLWrite<E> update = writes.update(entity, id, version, patch, wc, access(rc));
      Set<String> changed = update.values().keySet().stream().map(f -> f.name())
          .collect(java.util.stream.Collectors.toSet());
      try {
        ctx.json(uowFactory.execute(uow -> {
          enforceRules(uow, entity, id, patch.keySet(), rc, false);
          validateUpdate(uow, entity, id, update, rc);
          var before = writer.update(uow, update, id, rc.companyId());
          eventBus.publish(uow, new EntityChanged.Updated(entity.name(), id, rc.companyId(), rc.userId(),
              rc.requestId(), wc.now(), changed, FieldChanges.updated(before, update.values())));
          return row(uow, entity, id, rc).orElseThrow(() -> notFound(entity));
        }));
      } catch (ErpException e) {
        throw withCurrent(e, rc, entity, id);
      }
    };
  }

  public <E> Handler delete(EntityDefinition<E> entity, String permission) {
    permissions.requireDeclared(permission);
    return ctx -> {
      RequestContext rc = authorize(ctx, permission);
      long id = idParam(ctx, entity);
      Long version = entity.versionField() == null ? null : version(ctx.queryParam("version"));
      WriteContext wc = writeContext(rc);
      SQLWrite<E> delete = writes.softDelete(entity, id, version, wc);
      try {
        uowFactory.run(uow -> {
          enforceRules(uow, entity, id, Set.of(), rc, true);
          writer.update(uow, delete, id, rc.companyId());
          eventBus.publish(uow, new EntityChanged.Deleted(entity.name(), id, rc.companyId(), rc.userId(),
              rc.requestId(), wc.now()));
        });
      } catch (ErpException e) {
        throw withCurrent(e, rc, entity, id);
      }
      ctx.status(204);
    };
  }

  /**
   * GET {id}/history: the record's audit entries in the caller's company,
   * newest first, paged with ?limit= and ?offset=. Needs the record's read
   * permission AND audit.history.read; values of fields the caller may not read are
   * masked. Each item has "actionLabel" and "labels" (its fields' labels) in
   * the reader's language. Works for deleted rows too (their history outlives them).
   */
  public <E> Handler history(EntityDefinition<E> entity, String readPermission) {
    return history(entity, readPermission, Map.of());
  }

  /**
   * As history(...), for a document: {@code collections} gives each
   * collection's line entity by name, so the lines' hidden fields are masked
   * too (AuditHistory).
   */
  public <E> Handler history(EntityDefinition<E> entity, String readPermission,
      Map<String, ? extends EntityDefinition<?>> collections) {
    permissions.requireDeclared(readPermission);
    permissions.requireDeclared(AuditLog.READ_PERMISSION);
    return ctx -> {
      RequestContext rc = authorize(ctx, readPermission);
      permissions.require(rc, AuditLog.READ_PERMISSION);
      long id = idParam(ctx, entity);
      int limit = RequestParams.integer(ctx, "limit", limits.defaultPageSize(), 1, limits.maxPageSize());
      int offset = RequestParams.integer(ctx, "offset", 0, 0, Integer.MAX_VALUE);
      long company = entity.companyFor(rc.companyId());
      List<Map<String, Object>> items = uowFactory.executeReadOnly(uow -> {
        List<String> names = new ArrayList<>();
        names.add(entity.name());
        names.addAll(historyAlso.getOrDefault(entity.name(), List.of()));
        List<AuditRecord> records = audit.history(uow, names, id, company, limit + 1, offset);
        Set<Long> userIds = records.stream().map(AuditRecord::userId).filter(Objects::nonNull)
            .collect(Collectors.toSet());
        Map<Long, UserDirectory.UserSummary> users = userIds.isEmpty() ? Map.of()
            : userDirectory.get().map(d -> d.find(uow, userIds)).orElse(Map.of());
        return AuditHistory.view(records, entity, collections, access(rc), users, labels(entity, rc.language()));
      });
      ctx.json(page(items, limit, offset));
    };
  }

  /**
   * One row as {@code rc} sees it (same company, live, readable fields only),
   * in its own read-only transaction: what GET returns. For hand-written
   * writes, so their responses have the same shape as the generic routes'.
   * Checks no permission: the caller already did.
   */
  public <E> Optional<Map<String, Object>> read(RequestContext rc, EntityDefinition<E> entity, long id) {
    return uowFactory.executeReadOnly(uow -> row(uow, entity, id, rc));
  }

  /**
   * Creates a record exactly as POST {path} with {@code body} would (field
   * checks, the resource's rules, references, unique keys, the event and its
   * audit entry), in the caller's transaction: for a company's setup profiles
   * (docs/ARCHITECTURE.md §34). Returns the new id. No permission is checked:
   * the caller checked its own.
   */
  public <E> long create(UnitOfWork uow, RequestContext rc, EntityDefinition<E> entity, Map<String, Object> body) {
    WriteContext wc = writeContext(rc);
    return insert(uow, entity, body, writes.insert(entity, body, wc, access(rc)), wc, rc);
  }

  /**
   * What GET {path}/new would fill a creatable field with, nulls left out:
   * the field's default, then the resource's own (RecordRules.defaults, such
   * as the company's base currency). For a company's setup profiles, whose
   * rows are what a client would POST after GET /new: a row leaves these out
   * as a user leaves the form's prefilled values. Checks no permission.
   */
  public <E> Map<String, Object> newRecordDefaults(UnitOfWork uow, RequestContext rc, EntityDefinition<E> entity) {
    Map<String, Object> row = new LinkedHashMap<>();
    for (Field<E, ?> f : entity.readableFields(access(rc))) {
      if (f.isCreatable()) {
        row.put(f.name(), f.defaultValue());
      }
    }
    catalog.forEntity(entity).map(Resource::rules).ifPresent(rules -> rules.defaults(uow, rc)
        .forEach((field, value) -> {
          if (row.containsKey(field)) {
            row.put(field, value);
          }
        }));
    row.values().removeIf(java.util.Objects::isNull);
    return row;
  }

  /**
   * Changes a record exactly as PATCH {path}/{id} with {@code patch} would
   * (field checks, the resource's rules and locks, references, the event and
   * its audit entry), in the caller's transaction, at the version the record
   * has in it: for a company's setup profiles, which change only rows they
   * just created (docs/ARCHITECTURE.md §34). No permission is checked: the
   * caller checked its own. 404 when the record isn't there.
   */
  public <E> void update(UnitOfWork uow, RequestContext rc, EntityDefinition<E> entity, long id,
      Map<String, Object> patch) {
    Map<String, Object> current = plainRow(uow, entity, id, rc).orElseThrow(() -> notFound(entity));
    Long version = entity.versionField() == null ? null
        : FieldType.LONG.coerce(current.get(entity.versionField().name()));
    WriteContext wc = writeContext(rc);
    SQLWrite<E> update = writes.update(entity, id, version, patch, wc, access(rc));
    Set<String> changed = update.values().keySet().stream().map(f -> f.name())
        .collect(java.util.stream.Collectors.toSet());
    enforceRules(uow, entity, id, patch.keySet(), rc, false);
    validateUpdate(uow, entity, id, update, rc);
    var before = writer.update(uow, update, id, rc.companyId());
    eventBus.publish(uow, new EntityChanged.Updated(entity.name(), id, rc.companyId(), rc.userId(),
        rc.requestId(), wc.now(), changed, FieldChanges.updated(before, update.values())));
  }

  private <E> long insert(UnitOfWork uow, EntityDefinition<E> entity, Map<String, Object> body, SQLWrite<E> checked,
      WriteContext wc, RequestContext rc) {
    SQLWrite<E> insert = assignOnCreate(uow, entity, body, checked, wc, rc);
    validateWrite(uow, entity, byName(insert.values()), rc);
    long id = writer.insert(uow, insert, rc.companyId());
    eventBus.publish(uow, new EntityChanged.Created(entity.name(), id, rc.companyId(), rc.userId(),
        rc.requestId(), wc.now(), FieldChanges.created(insert.values())));
    return id;
  }

  /**
   * What the resource's RecordRules say, enforced before a write (the same
   * rules _meta shows): 409 RECORD_LOCKED when the record can't be changed
   * (deleted) in its state, 422 LOCKED on each changed field its state
   * freezes. Nothing without rules, or when the record doesn't exist (the
   * write answers 404 itself).
   */
  void enforceRules(UnitOfWork uow, EntityDefinition<?> entity, long id, Set<String> changedFields,
      RequestContext rc, boolean deleting) {
    enforceRules(uow, entity, id, changedFields, rc, deleting,
        catalog.forEntity(entity).map(Resource::rules).orElse(null));
  }

  /**
   * The same under {@code rules}, not the resource's: a document its module
   * writes while its resource is read-only (a live cart, §33.4).
   */
  void enforceRules(UnitOfWork uow, EntityDefinition<?> entity, long id, Set<String> changedFields,
      RequestContext rc, boolean deleting, RecordRules rules) {
    if (rules == null) {
      return;
    }
    Optional<Map<String, Object>> current = plainRow(uow, entity, id, rc);
    if (current.isEmpty()) {
      return;
    }
    Map<String, Object> row = current.get();
    if (deleting ? !rules.canDelete(uow, rc, row) : !rules.canUpdate(uow, rc, row)) {
      throw new ConflictException("RECORD_LOCKED", entity.name() + " " + id + " can't be "
          + (deleting ? "deleted" : "changed") + " in its current state");
    }
    if (!deleting) {
      Set<String> locked = rules.locked(uow, rc, row);
      List<FieldError> errors = new ArrayList<>();
      for (String field : changedFields) {
        if (locked.contains(RecordRules.ALL) || locked.contains(field)) {
          errors.add(new FieldError(field, "LOCKED", "can't be changed in the record's current state"));
        }
      }
      if (!errors.isEmpty()) {
        throw new ValidationFailedException("Validation failed", errors);
      }
    }
  }

  /**
   * The resource's RecordRules.validateWrite on the record as it would be
   * saved: 422 VALIDATION_FAILED with its errors. Nothing without rules.
   */
  private void validateWrite(UnitOfWork uow, EntityDefinition<?> entity, Map<String, Object> record,
      RequestContext rc) {
    RecordRules rules = catalog.forEntity(entity).map(Resource::rules).orElse(null);
    if (rules == null) {
      return;
    }
    List<FieldError> errors = new ArrayList<>();
    rules.validateWrite(uow, rc, Collections.unmodifiableMap(record),
        Validation.into(errors));
    if (!errors.isEmpty()) {
      throw new ValidationFailedException("Validation failed", errors);
    }
  }

  /**
   * The insert with the values the resource's RecordRules.assignOnCreate fills
   * for fields the body left out or null; {@code checked} itself when there
   * are none.
   */
  private <E> SQLWrite<E> assignOnCreate(UnitOfWork uow, EntityDefinition<E> entity, Map<String, Object> body,
      SQLWrite<E> checked, WriteContext wc, RequestContext rc) {
    RecordRules rules = catalog.forEntity(entity).map(Resource::rules).orElse(null);
    if (rules == null) {
      return checked;
    }
    Map<String, Object> assigned = new LinkedHashMap<>(
        rules.assignOnCreate(uow, rc, Collections.unmodifiableMap(byName(checked.values()))));
    assigned.keySet().removeIf(name -> body.get(name) != null);
    if (assigned.isEmpty()) {
      return checked;
    }
    Map<String, Object> rest = new LinkedHashMap<>(body);
    rest.keySet().removeAll(assigned.keySet()); // the nulls they replace
    return writes.insert(entity, rest, wc, access(rc), assigned);
  }

  /** validateWrite on the current row with the patch applied; nothing when the row is gone (the write 404s). */
  private <E> void validateUpdate(UnitOfWork uow, EntityDefinition<E> entity, long id, SQLWrite<E> update,
      RequestContext rc) {
    if (catalog.forEntity(entity).map(Resource::rules).isEmpty()) {
      return;
    }
    plainRow(uow, entity, id, rc).ifPresent(current -> {
      Map<String, Object> record = new LinkedHashMap<>(current);
      record.putAll(byName(update.values()));
      validateWrite(uow, entity, record, rc);
    });
  }

  /** Field values by API name; keeps nulls (a field set to null). */
  private static Map<String, Object> byName(Map<? extends Field<?, ?>, Object> values) {
    Map<String, Object> out = new LinkedHashMap<>();
    values.forEach((f, v) -> out.put(f.name(), v));
    return out;
  }

  /** The row as this caller sees it, without _refs and _meta. */
  <E> Optional<Map<String, Object>> plainRow(UnitOfWork uow, EntityDefinition<E> entity, long id,
      RequestContext rc) {
    QuerySpec byId = new QuerySpec(new FilterNode.Condition(entity.id().name(), Operator.EQUALS, id),
        List.of(), 1, 0);
    return queries.listAsMaps(uow, translator.translate(entity, byId, rc.companyId(), access(rc))).stream()
        .findFirst();
  }

  /** Adds _refs to rows (for DocumentEndpoints' lines). */
  void attachReferences(UnitOfWork uow, EntityDefinition<?> entity, List<Map<String, Object>> rows,
      RequestContext rc) {
    references.attach(uow, entity, rows, rc);
  }

  /**
   * For a 409 VERSION_CONFLICT: attaches the record as the caller now sees it
   * ("current" in the response), read in a transaction of its own after the
   * failed one; any other error is returned as is. For hand-written writes too:
   * {@code catch (ErpException e) { throw entities.withCurrent(e, rc, Account.DEF, id); }}.
   */
  public ErpException withCurrent(ErpException e, RequestContext rc, EntityDefinition<?> entity, long id) {
    if (VERSION_CONFLICT.equals(e.code()) && e.current() == null) {
      read(rc, entity, id).ifPresent(e::withCurrent);
    }
    return e;
  }

  private static final String VERSION_CONFLICT = "VERSION_CONFLICT";

  // ---- internals ----

  private RequestContext authorize(Context ctx, String permission) {
    RequestContext rc = RequestContexts.require(ctx);
    permissions.require(rc, permission);
    return rc;
  }

  /** Field and action labels for a history, in the reader's language. */
  private AuditHistory.Labels labels(EntityDefinition<?> entity, Language language) {
    return new AuditHistory.Labels() {
      @Override
      public String field(String name) {
        return messages.label(language, name, LabelKeys.field(entity.name(), name));
      }

      @Override
      public String action(String action) {
        return messages.label(language, action, LabelKeys.auditAction(action));
      }
    };
  }

  private static FieldAccess access(RequestContext rc) {
    return FieldAccess.forPermissions(rc::hasPermission);
  }

  private WriteContext writeContext(RequestContext rc) {
    return new WriteContext(rc.companyId(), rc.userId(), clock.instant());
  }

  /**
   * The row as this caller sees it (same company, live, readable fields only),
   * with its references' titles (_refs) and what the caller may do with it
   * (_meta, when the entity is a resource).
   */
  <E> Optional<Map<String, Object>> row(UnitOfWork uow, EntityDefinition<E> entity, long id,
      RequestContext rc) {
    QuerySpec byId = new QuerySpec(new FilterNode.Condition(entity.id().name(), Operator.EQUALS, id),
        List.of(), 1, 0);
    SQLQuery<E> query = translator.translate(entity, byId, rc.companyId(), access(rc));
    List<Map<String, Object>> rows = queries.listAsMaps(uow, query);
    references.attach(uow, entity, rows, rc);
    Optional<Resource> resource = catalog.forEntity(entity);
    for (Map<String, Object> row : rows) {
      resource.ifPresent(r -> row.put("_meta", recordMeta.describe(uow, r, fieldsOnly(row), rc)));
    }
    return rows.stream().findFirst();
  }

  /** The row without _refs / _meta: what rules and confirmation texts see. */
  private static Map<String, Object> fieldsOnly(Map<String, Object> row) {
    Map<String, Object> out = new LinkedHashMap<>(row);
    out.keySet().removeIf(k -> k.startsWith("_"));
    return out;
  }


  /** A malformed id can't match a row: 404, like any unknown id. */
  private static long idParam(Context ctx, EntityDefinition<?> entity) {
    return RequestParams.id(ctx, () -> notFound(entity));
  }

  /** The "version" the client last read, from the PATCH body or DELETE's ?version=. */
  private static Long version(Object raw) {
    if (raw == null) {
      throw ValidationFailedException.field("version", "REQUIRED", "the version you last read is required");
    }
    try {
      return FieldType.LONG.coerce(raw);
    } catch (IllegalArgumentException e) {
      throw ValidationFailedException.field("version", "INVALID_VALUE", "must be an integer");
    }
  }

  private static ResourceNotFoundException notFound(EntityDefinition<?> entity) {
    return new ResourceNotFoundException("NOT_FOUND", entity.name() + " not found");
  }
}
