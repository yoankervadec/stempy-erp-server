package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;

/**
 * One input of a ResourceAction (docs/ARCHITECTURE.md §23.9), described in
 * GET /meta like a field so the client builds the action's dialog: a reversal's
 * posting date, a reason. The action's route still validates what it gets.
 *
 * <pre>
 * ActionParam.date("postingDate").required()
 * ActionParam.string("description").maxLength(255)
 * ActionParam.reference("accountId", () -> Account.DEF)
 * ActionParam.string("password").required().secret()
 * ActionParam.string("accountNo").lookup(() -> Account.DEF, "accountNo")
 * </pre>
 */
public final class ActionParam {

  private final String name;
  private final FieldType<?> type;
  private final Supplier<? extends EntityDefinition<?>> references;
  private boolean required;
  private boolean secret;
  private boolean defaultWorkDate;
  private Integer maxLength;
  private BigDecimal min;
  private BigDecimal max;
  private Supplier<? extends EntityDefinition<?>> lookupTarget;
  private String lookupField;
  private final List<LookupCondition> lookupWhere = new ArrayList<>();

  private ActionParam(String name, FieldType<?> type, Supplier<? extends EntityDefinition<?>> references) {
    if (name == null || !name.matches("[a-z][A-Za-z0-9]*")) {
      throw new IllegalArgumentException("Invalid action parameter name: " + name);
    }
    this.name = name;
    this.type = Objects.requireNonNull(type, "type");
    this.references = references;
  }

  public static ActionParam string(String name) {
    return new ActionParam(name, FieldType.STRING, null);
  }

  public static ActionParam integer(String name) {
    return new ActionParam(name, FieldType.LONG, null);
  }

  public static ActionParam decimal(String name) {
    return new ActionParam(name, FieldType.DECIMAL, null);
  }

  public static ActionParam bool(String name) {
    return new ActionParam(name, FieldType.BOOLEAN, null);
  }

  public static ActionParam date(String name) {
    return new ActionParam(name, FieldType.DATE, null);
  }

  /**
   * A JSON object (FieldType.JSON): the client edits it as JSON, the action's
   * route checks what it may hold (a job's parameters).
   */
  public static ActionParam json(String name) {
    return new ActionParam(name, FieldType.JSON, null);
  }

  public static <V extends Enum<V>> ActionParam enumeration(String name, Class<V> type) {
    return new ActionParam(name, FieldType.enumOf(type), null);
  }

  /** The id of a record of {@code target} (a picker, when the caller can read that resource). */
  public static ActionParam reference(String name, Supplier<? extends EntityDefinition<?>> target) {
    return new ActionParam(name, FieldType.LONG, Objects.requireNonNull(target, "target"));
  }

  /**
   * A date the form starts at the session's work date (§23.15 C13): /meta
   * says "default": "workDate" and the client fills it in from GET /auth/me
   * (a date in /meta would go stale when the work date changes).
   */
  public ActionParam defaultWorkDate() {
    if (type != FieldType.DATE) {
      throw new IllegalStateException(name + ": only a date defaults to the work date");
    }
    this.defaultWorkDate = true;
    return this;
  }

  public boolean defaultsToWorkDate() {
    return defaultWorkDate;
  }

  public ActionParam required() {
    this.required = true;
    return this;
  }

  public ActionParam maxLength(int maxLength) {
    this.maxLength = maxLength;
    return this;
  }

  public ActionParam min(String min) {
    this.min = new BigDecimal(min);
    return this;
  }

  public ActionParam max(String max) {
    this.max = new BigDecimal(max);
    return this;
  }

  /**
   * A value the client must not show or keep: a password. Sent as "secret"
   * in GET /meta so the client masks the input. Strings only.
   */
  public ActionParam secret() {
    if (type != FieldType.STRING) {
      throw new IllegalArgumentException(name + ": only a string parameter can be secret");
    }
    this.secret = true;
    return this;
  }

  /**
   * This string names a record of {@code target} by one of its fields (an
   * account by its number): sent as "lookup": {"resource", "field"} in GET
   * /meta, so the client offers a picker that fills the field's value, when
   * the caller can read the resource and the field. The value stays a string;
   * the route still looks it up and reports what it can't find.
   */
  public ActionParam lookup(Supplier<? extends EntityDefinition<?>> target, String field) {
    if (type != FieldType.STRING) {
      throw new IllegalArgumentException(name + ": only a string parameter can look up a record");
    }
    this.lookupTarget = Objects.requireNonNull(target, "target");
    this.lookupField = Objects.requireNonNull(field, "field");
    return this;
  }

  /**
   * One condition narrowing a lookup's picker: the target's {@code field} (a
   * path, through many-to-one relations: "dimension.code") equals another
   * parameter's value ({@code param}) or a fixed {@code value}.
   */
  public record LookupCondition(String field, String param, Object value) {
  }

  /**
   * Narrows the picker to records whose {@code path} equals another
   * parameter's value: a dimension value within the dimension chosen. Without
   * that parameter's value, the client leaves this condition out.
   */
  public ActionParam lookupWhere(String path, String param) {
    return addLookupCondition(path, Objects.requireNonNull(param, "param"), null);
  }

  /** Narrows the picker to records whose {@code path} equals {@code value}: accounts that aren't headings. */
  public ActionParam lookupWhereValue(String path, Object value) {
    if (!(value instanceof String || value instanceof Boolean || value instanceof Number)) {
      throw new IllegalArgumentException(name + ": a lookup value is a string, number or boolean");
    }
    return addLookupCondition(path, null, value);
  }

  private ActionParam addLookupCondition(String path, String param, Object value) {
    if (lookupTarget == null) {
      throw new IllegalStateException(name + ": lookupWhere(...) follows lookup(...)");
    }
    if (path == null || !path.matches("[a-z][A-Za-z0-9]*(\\.[a-z][A-Za-z0-9]*)*")) {
      throw new IllegalArgumentException(name + ": invalid lookup path " + path);
    }
    lookupWhere.add(new LookupCondition(path, param, value));
    return this;
  }

  /** The record a lookup(...) parameter names; empty without one. */
  public Optional<EntityDefinition<?>> lookupEntity() {
    return lookupTarget == null ? Optional.empty() : Optional.of(lookupTarget.get());
  }

  public String lookupField() {
    return lookupField;
  }

  public List<LookupCondition> lookupWhere() {
    return List.copyOf(lookupWhere);
  }

  /**
   * Fails on a lookup whose field isn't a filterable string of its target, or
   * whose narrowing names a parameter not among {@code params}.
   */
  void checkLookup(String owner, List<ActionParam> params) {
    if (lookupTarget == null) {
      return;
    }
    EntityDefinition<?> target = lookupTarget.get();
    Field<?, ?> f = target.field(lookupField).orElseThrow(() -> new IllegalStateException(
        owner + "." + name + ": " + target.name() + " has no field " + lookupField));
    if (f.type() != FieldType.STRING || !f.isFilterable() || f.isInternal()) {
      throw new IllegalStateException(owner + "." + name + ": lookup field " + target.name() + "." + lookupField
          + " must be a filterable string");
    }
    for (LookupCondition c : lookupWhere) {
      if (!filterablePath(target, c.field())) {
        throw new IllegalStateException(owner + "." + name + ": lookupWhere path " + c.field()
            + " is not a filterable field of " + target.name() + " or of a many-to-one relation");
      }
      if (c.param() != null && params.stream().noneMatch(p -> p != this && p.name().equals(c.param()))) {
        throw new IllegalStateException(owner + "." + name + ": lookupWhere names no parameter " + c.param());
      }
    }
  }

  private static boolean filterablePath(EntityDefinition<?> entity, String path) {
    int dot = path.indexOf('.');
    if (dot < 0) {
      return entity.field(path).map(f -> f.isFilterable() && !f.isInternal()).orElse(false);
    }
    return entity.relation(path.substring(0, dot))
        .filter(r -> r.kind() == Relation.Kind.MANY_TO_ONE)
        .map(r -> filterablePath(r.target(), path.substring(dot + 1)))
        .orElse(false);
  }

  public boolean isSecret() {
    return secret;
  }

  public String name() {
    return name;
  }

  public FieldType<?> type() {
    return type;
  }

  public Optional<EntityDefinition<?>> referencedEntity() {
    return references == null ? Optional.empty() : Optional.of(references.get());
  }

  public boolean isRequired() {
    return required;
  }

  public Integer maxLength() {
    return maxLength;
  }

  public BigDecimal min() {
    return min;
  }

  public BigDecimal max() {
    return max;
  }
}
