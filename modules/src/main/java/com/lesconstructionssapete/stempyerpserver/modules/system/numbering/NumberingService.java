package com.lesconstructionssapete.stempyerpserver.modules.system.numbering;

import java.time.Clock;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.dto.CounterView;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.dto.DocumentTypeView;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.operations.CheckSeriesCodeTakenOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.operations.CreateSeriesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.operations.DeleteSeriesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.operations.FindSeriesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.operations.ListCountersOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.operations.SetNextNumberOperation;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.operations.UpdateSeriesOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentType;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentTypes;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.Mode;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.NumberPattern;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The numbering admin API's rules (orchestrator), docs/ARCHITECTURE.md §21.7.
 *
 * <ul>
 * <li>Series of the request's company only; another company's are 404.
 * Reading needs numbering.series.read, changing numbering.series.manage.</li>
 * <li>A pattern must parse against its document type's parameters, and a
 * gaplessRequired type only accepts GAPLESS series.</li>
 * <li>The default can't be switched off directly: make another series the
 * default instead (an unset default would bring the type's built-in default
 * back on the next number).</li>
 * </ul>
 *
 * Series are read through the generic routes (NumberSeries); as their
 * RecordRules this says what a series' state allows: once it has a counter
 * (used), its pattern, mode and start value are locked, and it can't be
 * deleted; nor can the default. The writes below check the same again.
 */
public class NumberingService implements RecordRules {

  public static final String READ = "numbering.series.read";
  public static final String MANAGE = "numbering.series.manage";

  private final UnitOfWorkFactory uowFactory;
  private final DocumentTypes types;
  private final PermissionChecker permissions;
  private final Clock clock;
  private final FindSeriesOperation findSeries;
  private final CreateSeriesOperation createSeries;
  private final UpdateSeriesOperation updateSeries;
  private final DeleteSeriesOperation deleteSeries;
  private final ListCountersOperation listCounters;
  private final SetNextNumberOperation setNextNumber;
  private final CheckSeriesCodeTakenOperation codeTaken;

  public NumberingService(UnitOfWorkFactory uowFactory, DocumentTypes types, PermissionChecker permissions,
      Clock clock, FindSeriesOperation findSeries,
      CreateSeriesOperation createSeries, UpdateSeriesOperation updateSeries, DeleteSeriesOperation deleteSeries,
      ListCountersOperation listCounters,
      SetNextNumberOperation setNextNumber, CheckSeriesCodeTakenOperation codeTaken) {
    this.uowFactory = uowFactory;
    this.types = types;
    this.permissions = permissions;
    this.clock = clock;
    this.findSeries = findSeries;
    this.createSeries = createSeries;
    this.updateSeries = updateSeries;
    this.deleteSeries = deleteSeries;
    this.listCounters = listCounters;
    this.setNextNumber = setNextNumber;
    this.codeTaken = codeTaken;
  }

  // ---- document types ----

  public List<DocumentTypeView> documentTypes(RequestContext rc) {
    permissions.require(rc, READ);
    return types.all().stream()
        .sorted(Comparator.comparing(DocumentType::key))
        .map(t -> new DocumentTypeView(t.key(), t.description(), t.parameters(), t.isGaplessRequired(),
            t.defaultSeries() == null ? null
                : new DocumentTypeView.DefaultSeriesView(t.defaultSeries().code(), t.defaultSeries().pattern(),
                    t.defaultSeries().mode())))
        .toList();
  }

  // ---- series ----

  /** Creates a series (POST /numbering/series): its id. */
  public long createSeries(RequestContext rc, JsonNode body) {
    permissions.require(rc, MANAGE);
    SeriesForm.Result form = newSeries(body);
    Instant now = clock.instant();
    return uowFactory.execute(uow -> insert(uow, rc, form, now));
  }

  /**
   * A series from a setup profile's {@code number-series} file
   * (docs/ARCHITECTURE.md §34), in the setup's transaction: the POST's body and
   * checks, no permission (setup holds them all).
   */
  public void createSeriesForSetup(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
    insert(uow, ctx.rc(), newSeries(row), clock.instant());
  }

  /**
   * "documentType/code" of {@code row} when the company has, or had, that
   * series (codes are never reused): setup skips it.
   */
  public Optional<String> existingSeriesForSetup(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
    JsonNode type = row.get(NumberSeries.DOCUMENT_TYPE.name());
    JsonNode code = row.get(NumberSeries.CODE.name());
    if (type == null || !type.isTextual() || code == null || !code.isTextual()) {
      return Optional.empty();
    }
    return codeTaken.execute(uow, new CheckSeriesCodeTakenOperation.Input(ctx.companyId(), type.textValue(),
        code.textValue())) ? Optional.of(type.textValue() + "/" + code.textValue()) : Optional.empty();
  }

  private long insert(UnitOfWork uow, RequestContext rc, SeriesForm.Result form, Instant now) {
    return createSeries.execute(uow, new CreateSeriesOperation.Input(rc.companyId(), form.documentType(),
        form.fields(), form.defaultGiven(), rc.userId(), rc.requestId(), now));
  }

  /** A new series' body, checked against its document type. */
  private SeriesForm.Result newSeries(JsonNode body) {
    SeriesForm.Result form = SeriesForm.apply(body, null);
    var v = Validation.check();
    Optional<DocumentType> type = types.find(form.documentType());
    if (type.isEmpty()) {
      v.add("documentType", "UNKNOWN_DOCUMENT_TYPE", "no document type '" + form.documentType()
          + "' on this server (see GET /numbering/document-types)",
          Validation.params("documentType", form.documentType()));
    } else {
      checkAgainstType(v, type.get(), form.fields());
    }
    v.throwIfInvalid();
    return form;
  }

  /** Changes a series (PATCH /numbering/series/{id}, { version, field: value }). */
  public void updateSeries(RequestContext rc, long id, JsonNode body) {
    permissions.require(rc, MANAGE);
    StoredSeries current = visibleSeries(rc, id);
    SeriesForm.Result form = SeriesForm.apply(body, current.fields());
    var v = Validation.check();
    if (current.fields().isDefault() && !form.fields().isDefault()) {
      v.add("isDefault", "CANNOT_UNSET", "make another series the default instead");
    }
    SeriesFields before = current.fields();
    SeriesFields after = form.fields();
    boolean shapeChanged = !before.pattern().equals(after.pattern()) || before.mode() != after.mode();
    // Check what changed only: a series whose type was removed from the server can still be described or disabled.
    if (shapeChanged) {
      types.find(current.documentType()).ifPresentOrElse(t -> checkAgainstType(v, t, after),
          () -> v.add("documentType", "UNKNOWN_DOCUMENT_TYPE", "no module on this server declares "
              + current.documentType() + ": its pattern and mode can't be checked",
              Validation.params("documentType", current.documentType())));
    }
    v.throwIfInvalid();

    Instant now = clock.instant();
    uowFactory.run(uow -> updateSeries.execute(uow, new UpdateSeriesOperation.Input(id, form.version(), after,
        rc.userId(), rc.requestId(), now)));
  }

  /**
   * Soft-deletes an unused series that isn't the default (DeleteSeriesOperation).
   *
   * @param version the version last read ({@code ?version=}), required
   */
  public void deleteSeries(RequestContext rc, long id, Integer version) {
    permissions.require(rc, MANAGE);
    if (version == null) {
      throw ValidationFailedException.field("version", "REQUIRED", "send ?version= with the version you last read");
    }
    visibleSeries(rc, id);
    Instant now = clock.instant();
    uowFactory.run(uow -> deleteSeries.execute(uow,
        new DeleteSeriesOperation.Input(id, version, rc.userId(), rc.requestId(), now)));
  }

  // ---- counters ----

  public List<CounterView> counters(RequestContext rc, long id) {
    StoredSeries s = visibleSeries(rc, id);
    Optional<NumberPattern> pattern = pattern(s);
    return uowFactory.executeReadOnly(uow -> listCounters.execute(uow, id)).stream()
        .map(c -> view(c, pattern))
        .toList();
  }

  /**
   * Moves one counter so its next number is {@code nextNumber} (to continue an
   * old system's numbering), creating it if needed: the setNext action.
   */
  public void setNextNumber(RequestContext rc, long id, JsonNode body) {
    permissions.require(rc, MANAGE);
    StoredSeries s = visibleSeries(rc, id);
    SeriesForm.SetNext form = SeriesForm.setNext(body);
    NumberPattern pattern = pattern(s).orElseThrow(() -> new IllegalStateException("Number series " + id
        + " has a pattern its document type " + s.documentType() + " doesn't accept (or the type is gone)"));
    String scope = pattern.apply(form.params()).scope(); // ValidationFailedException: params.NAME

    Instant now = clock.instant();
    uowFactory.execute(uow -> setNextNumber.execute(uow, new SetNextNumberOperation.Input(id, s.companyId(), scope,
        form.nextNumber(), rc.userId(), rc.requestId(), now)));
  }

  /**
   * Whether the setNext action applies to a series as the generic routes show
   * it: its type is on this server and has no parameters (the action takes
   * only nextNumber; a series with parameters is moved with POST
   * .../counters/set-next and its params).
   */
  public boolean canSetNextWithoutParams(Map<String, Object> row) {
    return row.get(NumberSeries.DOCUMENT_TYPE.name()) instanceof String key
        && types.find(key).map(t -> t.parameters().isEmpty()).orElse(false);
  }

  // ---- what a series' state allows (RecordRules) ----

  @Override
  public Set<String> locked(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return stored(uow, row).filter(StoredSeries::used)
        .map(used -> Set.of(NumberSeries.PATTERN.name(), NumberSeries.MODE.name(), NumberSeries.START_VALUE.name()))
        .orElse(Set.of());
  }

  @Override
  public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return stored(uow, row).map(s -> !s.used() && !s.fields().isDefault()).orElse(true);
  }

  private Optional<StoredSeries> stored(UnitOfWork uow, Map<String, Object> row) {
    return row.get("id") instanceof Number id ? findSeries.execute(uow, id.longValue()) : Optional.empty();
  }

  // ---- rules ----

  /**
   * Another company's series is 404: its existence is not revealed. The
   * permission comes first, so a caller without it learns nothing either
   * (docs/ARCHITECTURE.md §16.4).
   */
  private StoredSeries visibleSeries(RequestContext rc, long id) {
    permissions.require(rc, READ);
    StoredSeries s = uowFactory.executeReadOnly(uow -> findSeries.execute(uow, id))
        .filter(found -> found.companyId() == rc.companyId())
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "Number series " + id + " not found"));
    return s;
  }

  private static void checkAgainstType(Validation v, DocumentType type, SeriesFields f) {
    if (f.pattern() != null) {
      try {
        NumberPattern.parse(f.pattern(), type.parameters());
      } catch (IllegalArgumentException e) {
        v.add("pattern", "INVALID_PATTERN", e.getMessage());
      }
    }
    if (type.isGaplessRequired() && f.mode() == Mode.GAPS_ALLOWED) {
      v.add("mode", "GAPLESS_REQUIRED", type.key() + " must be numbered without gaps",
          Validation.params("documentType", type.key()));
    }
  }

  /** The stored pattern, if its type is registered and still accepts it. */
  private Optional<NumberPattern> pattern(StoredSeries s) {
    return types.find(s.documentType()).flatMap(t -> {
      try {
        return Optional.of(NumberPattern.parse(s.fields().pattern(), t.parameters()));
      } catch (IllegalArgumentException e) {
        return Optional.empty();
      }
    });
  }

  // ---- views ----

  private static CounterView view(StoredCounter c, Optional<NumberPattern> pattern) {
    Map<String, String> params = scopeValues(c.scope());
    long next = c.lastNumber() + 1;
    String formatted = pattern.map(p -> {
      try {
        return p.apply(params).format(next);
      } catch (RuntimeException e) {
        return null; // values that no longer fit the pattern: shown without a sample
      }
    }).orElse(null);
    return new CounterView(c.scope(), params, c.lastNumber(), next, formatted, c.updatedAt());
  }

  /** {@code STORE_NO=012;TERMINAL_NO=03} -> {STORE_NO=012, TERMINAL_NO=03}. */
  static Map<String, String> scopeValues(String scope) {
    Map<String, String> values = new LinkedHashMap<>();
    if (scope.isEmpty()) {
      return values;
    }
    for (String entry : scope.split(";")) {
      int eq = entry.indexOf('=');
      if (eq > 0) {
        values.put(entry.substring(0, eq), entry.substring(eq + 1));
      }
    }
    return values;
  }
}
