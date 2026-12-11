package com.lesconstructionssapete.stempyerpserver.modules.tax;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxKind;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxSetupRepository.Table;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.CheckTaxRuleOverlapOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.CreateTaxRowOperation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.FindTaxIdOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.write.References;

/**
 * A company's tax data from its setup profiles (docs/ARCHITECTURE.md §34):
 * one method per file, one row per call. The admin routes (§19.6) check the
 * same rules through the entity declarations and the Tax*Service rules. Every row is checked here, the old CHECK constraints
 * included (§35.1): rates and recoverable shares between 0 and 100, a validity
 * that doesn't end before it starts. Codes are unique per company
 * (ALREADY_EXISTS); references name a row of the company by its code
 * (INVALID_REFERENCE); a rule may not overlap another rule of its
 * jurisdiction and category (OVERLAPPING_RULE), since the engine refuses to
 * choose between two.
 *
 * <pre>
 * tax-jurisdictions  {code, name, parentId: "CA", isEnabled}
 * tax-categories     {code, description, isEnabled}
 * tax-rates          {code, description, jurisdictionId: "CA", taxKind: GST|HST|QST|PST, rate, isCompound,
 *                     recoverablePercent, calculationOrder, validFromDate, validToDate, isEnabled}
 * tax-groups         {code, description, isEnabled, lines: [{taxRateId: "GST_5", sortOrder}]}
 * tax-rules          {jurisdictionId, taxCategoryId, taxGroupId (null: no tax), validFromDate, validToDate,
 *                     isEnabled}
 * </pre>
 */
public class TaxSetupService {

  public static final String JURISDICTIONS = "tax-jurisdictions";
  public static final String CATEGORIES = "tax-categories";
  public static final String RATES = "tax-rates";
  public static final String GROUPS = "tax-groups";
  public static final String RULES = "tax-rules";

  /** Upper-case letters, digits, '_' and '-': CA, CA-QC, GST_5, ZERO_RATED. The entities' code fields use it too. */
  static final String CODE_PATTERN = "[A-Z0-9][A-Z0-9_-]{0,49}";
  private static final Pattern CODE = Pattern.compile(CODE_PATTERN);
  private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

  private final Clock clock;
  private final FindTaxIdOperation findId;
  private final CheckTaxRuleOverlapOperation checkOverlap;
  private final CreateTaxRowOperation create;

  public TaxSetupService(Clock clock, FindTaxIdOperation findId, CheckTaxRuleOverlapOperation checkOverlap,
      CreateTaxRowOperation create) {
    this.clock = clock;
    this.findId = findId;
    this.checkOverlap = checkOverlap;
    this.create = create;
  }

  public void jurisdiction(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
    Reader r = new Reader(row, "code", "name", "parentId", "isEnabled");
    String code = r.code(uow, ctx, Table.JURISDICTION);
    String name = r.text("name", true, 255);
    Long parent = r.reference(uow, ctx, "parentId", Table.JURISDICTION, false);
    boolean enabled = r.bool("isEnabled", true);
    r.v.throwIfInvalid();
    insert(uow, ctx, new CreateTaxRowOperation.Jurisdiction(code, name, parent, enabled));
  }

  public void category(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
    Reader r = new Reader(row, "code", "description", "isEnabled");
    String code = r.code(uow, ctx, Table.CATEGORY);
    String description = r.text("description", false, 255);
    boolean enabled = r.bool("isEnabled", true);
    r.v.throwIfInvalid();
    insert(uow, ctx, new CreateTaxRowOperation.Category(code, description, enabled));
  }

  public void rate(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
    Reader r = new Reader(row, "code", "description", "jurisdictionId", "taxKind", "rate", "isCompound",
        "recoverablePercent", "calculationOrder", "validFromDate", "validToDate", "isEnabled");
    String code = r.code(uow, ctx, Table.RATE);
    String description = r.text("description", false, 255);
    Long jurisdiction = r.reference(uow, ctx, "jurisdictionId", Table.JURISDICTION, true);
    TaxKind kind = r.kind("taxKind");
    BigDecimal rate = r.percent("rate");
    boolean compound = r.bool("isCompound", false);
    BigDecimal recoverable = r.percent("recoverablePercent");
    int order = r.integer("calculationOrder", 0);
    LocalDate from = r.date("validFromDate", true);
    LocalDate to = r.date("validToDate", false);
    r.validity(from, to);
    boolean enabled = r.bool("isEnabled", true);
    r.v.throwIfInvalid();
    insert(uow, ctx, new CreateTaxRowOperation.Rate(code, description, jurisdiction, kind, rate, compound,
        recoverable, order, from, to, enabled));
  }

  public void group(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
    Reader r = new Reader(row, "code", "description", "isEnabled", "lines");
    String code = r.code(uow, ctx, Table.GROUP);
    String description = r.text("description", false, 255);
    boolean enabled = r.bool("isEnabled", true);
    List<CreateTaxRowOperation.GroupLine> lines = new ArrayList<>();
    JsonNode raw = row.path("lines");
    if (!raw.isMissingNode() && !raw.isArray()) {
      r.v.add("lines", "INVALID_TYPE", "must be a list of {taxRateId, sortOrder}");
    }
    Set<Long> rates = new HashSet<>();
    int i = 0;
    for (JsonNode line : raw) {
      String at = "lines[" + i + "].";
      if (!line.isObject()) {
        r.v.add("lines[" + i + "]", "INVALID_TYPE", "must be {taxRateId, sortOrder}");
      } else {
        Reader lr = new Reader((ObjectNode) line, r.v, at, "taxRateId", "sortOrder");
        Long rate = lr.reference(uow, ctx, "taxRateId", Table.RATE, true);
        int sortOrder = lr.integer("sortOrder", i);
        if (rate != null && !rates.add(rate)) {
          r.v.add(at + "taxRateId", "DUPLICATE_RATE", "the group already holds this rate");
        } else if (rate != null) {
          lines.add(new CreateTaxRowOperation.GroupLine(rate, sortOrder));
        }
      }
      i++;
    }
    r.v.throwIfInvalid();
    insert(uow, ctx, new CreateTaxRowOperation.Group(code, description, enabled, lines));
  }

  public void rule(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
    Reader r = new Reader(row, "jurisdictionId", "taxCategoryId", "taxGroupId", "validFromDate", "validToDate",
        "isEnabled");
    Long jurisdiction = r.reference(uow, ctx, "jurisdictionId", Table.JURISDICTION, true);
    Long category = r.reference(uow, ctx, "taxCategoryId", Table.CATEGORY, true);
    Long group = r.reference(uow, ctx, "taxGroupId", Table.GROUP, false);
    LocalDate from = r.date("validFromDate", true);
    LocalDate to = r.date("validToDate", false);
    r.validity(from, to);
    boolean enabled = r.bool("isEnabled", true);
    r.v.throwIfInvalid();
    if (checkOverlap.execute(uow, new CheckTaxRuleOverlapOperation.Input(ctx.companyId(), jurisdiction, category,
        from, to, null))) {
      throw ValidationFailedException.field("validFromDate", "OVERLAPPING_RULE",
          "another rule of this jurisdiction and category applies on some of these days");
    }
    insert(uow, ctx, new CreateTaxRowOperation.Rule(jurisdiction, category, group, from, to, enabled));
  }

  /**
   * The code of {@code row} when the company already has a {@code table} row
   * with it (setup skips it); empty for a new or unreadable code.
   */
  public Optional<String> existingCode(UnitOfWork uow, SetupContext ctx, ObjectNode row, Table table) {
    JsonNode code = row.get("code");
    if (code == null || !code.isTextual()) {
      return Optional.empty();
    }
    return findId.execute(uow, new FindTaxIdOperation.Input(table, ctx.companyId(), code.textValue()))
        .map(id -> code.textValue());
  }

  /**
   * A rule the company already has: one of the same jurisdiction and
   * category on some of the row's days (they could not both apply). Empty
   * when the row is new, or too broken to tell (rule then reports why).
   */
  public Optional<String> existingRule(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
    Optional<Long> jurisdiction = quietId(uow, ctx, row, "jurisdictionId", Table.JURISDICTION);
    Optional<Long> category = quietId(uow, ctx, row, "taxCategoryId", Table.CATEGORY);
    LocalDate from;
    LocalDate to;
    try {
      from = LocalDate.parse(row.path("validFromDate").asText());
      to = row.path("validToDate").isTextual() ? LocalDate.parse(row.path("validToDate").asText()) : null;
    } catch (DateTimeParseException e) {
      return Optional.empty();
    }
    if (jurisdiction.isEmpty() || category.isEmpty()) {
      return Optional.empty();
    }
    boolean overlaps = checkOverlap.execute(uow, new CheckTaxRuleOverlapOperation.Input(ctx.companyId(),
        jurisdiction.get(), category.get(), from, to, null));
    return overlaps ? Optional.of(row.path("jurisdictionId").asText() + "/" + row.path("taxCategoryId").asText()
        + " from " + from) : Optional.empty();
  }

  private Optional<Long> quietId(UnitOfWork uow, SetupContext ctx, ObjectNode row, String field, Table table) {
    JsonNode code = row.get(field);
    return code == null || !code.isTextual() ? Optional.empty()
        : findId.execute(uow, new FindTaxIdOperation.Input(table, ctx.companyId(), code.textValue()));
  }

  private void insert(UnitOfWork uow, SetupContext ctx, CreateTaxRowOperation.Row row) {
    RequestContext rc = ctx.rc();
    create.execute(uow, new CreateTaxRowOperation.Input(rc.companyId(), row, rc.userId(), clock.instant()));
  }

  /** Reads one row's fields, collecting every problem in {@code v}; a field it doesn't know is UNKNOWN_FIELD. */
  private final class Reader {

    final ObjectNode row;
    final Validation v;
    final String at;

    Reader(ObjectNode row, String... known) {
      this(row, Validation.check(), "", known);
    }

    Reader(ObjectNode row, Validation v, String at, String... known) {
      this.row = row;
      this.v = v;
      this.at = at;
      Set<String> fields = Set.of(known);
      for (Iterator<String> it = row.fieldNames(); it.hasNext();) {
        String f = it.next();
        if (!fields.contains(f)) {
          v.add(at + f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
        }
      }
    }

    String code(UnitOfWork uow, SetupContext ctx, Table table) {
      String code = text("code", true, 50);
      if (code == null) {
        return null;
      }
      if (!CODE.matcher(code).matches()) {
        v.add(at + "code", "INVALID_FORMAT", "upper-case letters, digits, '_' and '-'");
      } else if (findId.execute(uow, new FindTaxIdOperation.Input(table, ctx.companyId(), code)).isPresent()) {
        v.add(at + "code", "ALREADY_EXISTS", "is already used");
      }
      return code;
    }

    String text(String field, boolean required, int max) {
      JsonNode n = row.get(field);
      if (n == null || n.isNull()) {
        if (required) {
          v.add(at + field, "REQUIRED", "is required");
        }
        return null;
      }
      if (!n.isTextual() || n.textValue().isBlank()) {
        v.add(at + field, "INVALID_TYPE", "must be a text");
        return null;
      }
      v.maxLength(at + field, n.textValue(), max);
      return n.textValue();
    }

    boolean bool(String field, boolean absent) {
      JsonNode n = row.get(field);
      if (n == null) {
        return absent;
      }
      if (!n.isBoolean()) {
        v.add(at + field, "INVALID_TYPE", "must be true or false");
        return absent;
      }
      return n.booleanValue();
    }

    int integer(String field, int absent) {
      JsonNode n = row.get(field);
      if (n == null) {
        return absent;
      }
      if (!n.isIntegralNumber() || !n.canConvertToInt() || n.intValue() < 0) {
        v.add(at + field, "INVALID_TYPE", "must be a whole number, 0 or more");
        return absent;
      }
      return n.intValue();
    }

    /** A percent between 0 and 100, as a number or a text ("9.975"). */
    BigDecimal percent(String field) {
      JsonNode n = row.get(field);
      BigDecimal value = null;
      if (n == null || n.isNull()) {
        v.add(at + field, "REQUIRED", "is required");
        return null;
      }
      try {
        value = n.isNumber() ? n.decimalValue() : n.isTextual() ? new BigDecimal(n.textValue()) : null;
      } catch (NumberFormatException e) {
        value = null;
      }
      if (value == null) {
        v.add(at + field, "INVALID_TYPE", "must be a number");
        return null;
      }
      v.min(at + field, value, BigDecimal.ZERO).max(at + field, value, HUNDRED).maxScale(at + field, value, 6);
      return value;
    }

    LocalDate date(String field, boolean required) {
      String text = text(field, required, 10);
      if (text == null) {
        return null;
      }
      try {
        return LocalDate.parse(text);
      } catch (DateTimeParseException e) {
        v.add(at + field, "INVALID_FORMAT", "must be a date written YYYY-MM-DD");
        return null;
      }
    }

    void validity(LocalDate from, LocalDate to) {
      if (from != null && to != null && to.isBefore(from)) {
        v.add(at + "validToDate", "BEFORE_START", "must not be before validFromDate");
      }
    }

    TaxKind kind(String field) {
      String text = text(field, true, 32);
      if (text == null) {
        return null;
      }
      try {
        return TaxKind.valueOf(text.toUpperCase(Locale.ROOT));
      } catch (IllegalArgumentException e) {
        v.add(at + field, "INVALID_VALUE", "must be one of " + List.of(TaxKind.values()),
            Validation.params("value", text));
        return null;
      }
    }

    /** The id of the company's row with the code the field gives; null when absent (or unknown, reported). */
    Long reference(UnitOfWork uow, SetupContext ctx, String field, Table table, boolean required) {
      String code = text(field, required, 50);
      if (code == null) {
        return null;
      }
      Long id = findId.execute(uow, new FindTaxIdOperation.Input(table, ctx.companyId(), code)).orElse(null);
      if (id == null) {
        v.add(at + field, References.INVALID_REFERENCE, "no " + table.name().toLowerCase(Locale.ROOT) + " " + code,
            Validation.params("code", code));
      }
      return id;
    }
  }
}
