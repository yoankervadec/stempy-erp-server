package com.lesconstructionssapete.stempyerpserver.platform.entity;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Pattern;

import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;

/**
 * One persisted attribute of an entity: API name, column, type,
 * accessors,declarative validation, query capabilities and permissions. Created
 * through EntityDef; configured fluently while the entity class initializes,
 * then treated as immutable.
 */
public final class Field<E, V> {

  private final String name;
  private final String column;
  private final FieldType<V> type;
  private final Function<E, V> getter;
  private final BiConsumer<E, V> setter;

  private boolean required;
  private boolean filterable = true;
  private boolean sortable = true;
  private boolean creatable = true;
  private boolean updatable = true;
  private boolean unique;
  private boolean internal;
  private boolean id;
  private boolean version;
  private Integer maxLength;
  private BigDecimal min;
  private BigDecimal max;
  private Pattern pattern;
  private String readPermission;
  private String writePermission;
  private DecimalKind decimalKind;
  private Integer scale;
  private Format format;
  private CurrencySource currency;
  private boolean rounded;
  private Boolean quickEntry;
  private Supplier<? extends EntityDefinition<?>> references;
  private V defaultValue;
  private List<String> values;

  Field(
      String name,
      String column,
      FieldType<V> type,
      Function<E, V> getter,
      BiConsumer<E, V> setter) {
    this.name = name;
    this.column = column;
    this.type = type;
    this.getter = getter;
    this.setter = setter;
  }

  // ---- fluent configuration ----

  public Field<E, V> required() {
    this.required = true;
    return this;
  }

  /**
   * Refused in QUERY filters (NOT_FILTERABLE). Every field is filterable
   * unless it says so.
   */
  public Field<E, V> notFilterable() {
    this.filterable = false;
    return this;
  }

  /**
   * Refused in QUERY sorts (NOT_SORTABLE). Every field is sortable unless it
   * says so.
   */
  public Field<E, V> notSortable() {
    this.sortable = false;
    return this;
  }

  /**
   * Never written by clients, on create or update (still readable). For values
   * the server sets: audit columns, computed totals.
   */
  public Field<E, V> readOnly() {
    this.creatable = false;
    this.updatable = false;
    return this;
  }

  /** Set when the row is created, never changed afterwards. */
  public Field<E, V> immutable() {
    this.updatable = false;
    return this;
  }

  /**
   * No two live rows of the company (of the table, for a global table) share
   * this value, matching the database's unique key, which ends with live_key
   * on a soft-deleted table: a deleted row's value is free again. Checked
   * before writing, so the client gets a field error instead of a constraint
   * violation.
   */
  public Field<E, V> unique() {
    this.unique = true;
    return this;
  }

  /**
   * Mapped from the database but never exposed: not readable, filterable,
   * sortable or patchable.
   */
  public Field<E, V> internal() {
    this.internal = true;
    this.filterable = false;
    this.sortable = false;
    this.creatable = false;
    this.updatable = false;
    return this;
  }

  public Field<E, V> maxLength(int maxLength) {
    this.maxLength = maxLength;
    return this;
  }

  public Field<E, V> min(String min) {
    this.min = new BigDecimal(min);
    return this;
  }

  public Field<E, V> max(String max) {
    this.max = new BigDecimal(max);
    return this;
  }

  /** Whole-value regular expression for string fields. */
  public Field<E, V> pattern(String regex) {
    this.pattern = Pattern.compile(regex);
    return this;
  }

  public Field<E, V> readPermission(String permission) {
    this.readPermission = permission;
    return this;
  }

  public Field<E, V> writePermission(String permission) {
    this.writePermission = permission;
    return this;
  }

  // ---- UI hints (docs/ARCHITECTURE.md §23.4) ----

  /**
   * Decimals a value may have, for a decimal field: what clients show and
   * accept, and a rule, so a value with more is refused (TOO_MANY_DECIMALS).
   * At most the kind's scale (the column's), which is checked anyway.
   * Undeclared: clients show 2 and the kind's scale is the rule.
   */
  public Field<E, V> scale(int scale) {
    requireType(FieldType.DECIMAL, "scale");
    if (scale < 0 || scale > decimalKind.scale()) {
      throw new IllegalArgumentException(name + ": scale must be 0 to " + decimalKind.scale() + " for a "
          + decimalKind + " field");
    }
    this.scale = scale;
    return this;
  }

  /**
   * An amount in the company's base currency (docs/ARCHITECTURE.md §5.4). A
   * hint for clients, and the currency Draft.money(...) and rounded() use.
   */
  public Field<E, V> money() {
    return money(CurrencySource.COMPANY);
  }

  /** An amount in the currency this row's {@code currencyField} (a currencies id) names. */
  public Field<E, V> money(Field<E, Long> currencyField) {
    return money(new CurrencySource(null, Objects.requireNonNull(currencyField, "currencyField")));
  }

  /**
   * An amount in the currency of the row {@code parent} (a many-to-one
   * relation of this entity) points at, held in that row's
   * {@code currencyField}: a document's lines in their header's currency.
   */
  public <P> Field<E, V> money(Relation<E, P> parent, Field<P, Long> currencyField) {
    return money(new CurrencySource(Objects.requireNonNull(parent, "parent"),
        Objects.requireNonNull(currencyField, "currencyField")));
  }

  private Field<E, V> money(CurrencySource source) {
    requireType(FieldType.DECIMAL, "money");
    this.format = Format.MONEY;
    this.currency = source;
    return this;
  }

  /**
   * A real amount (a total, a tax, a balance, a limit), not a unit price: it
   * has at most the decimals of its currency (2 for CAD, 0 for JPY). Checked
   * on every generic write, in the transaction, since the currency may be on
   * the stored row or its parent (422 TOO_MANY_DECIMALS, with the currency).
   * Declare money(...) first.
   */
  public Field<E, V> rounded() {
    if (format != Format.MONEY) {
      throw new IllegalStateException(name + ": rounded() needs money(...) first");
    }
    this.rounded = true;
    return this;
  }

  /** A percentage, stored as such (5.25 is 5.25 %). */
  public Field<E, V> percent() {
    requireType(FieldType.DECIMAL, "percent");
    this.format = Format.PERCENT;
    return this;
  }

  /**
   * Whether Enter stops on this field when walking a form or a line quickly
   * (§23.15). Undeclared, clients stop on every editable field except
   * multi-line texts: {@code false} skips a field rarely filled (an address's
   * second line), {@code true} makes a multi-line text a stop. Tab still
   * reaches every field. A hint only.
   */
  public Field<E, V> quickEntry(boolean stop) {
    this.quickEntry = stop;
    return this;
  }

  /** Text edited in a text area. */
  public Field<E, V> multiline() {
    requireType(FieldType.STRING, "multiline");
    this.format = Format.MULTILINE;
    return this;
  }

  /**
   * This integer holds the id of a row of {@code target}, though no relation
   * is declared (no join needed). A many-to-one relation whose foreign key is
   * this field's column says the same without this.
   */
  public Field<E, V> references(Supplier<? extends EntityDefinition<?>> target) {
    requireType(FieldType.LONG, "references");
    this.references = Objects.requireNonNull(target, "target");
    return this;
  }

  /**
   * The value a new record starts with, e.g. isEnabled true: shown by GET
   * {path}/new, and written by a create that leaves the field out. The
   * schema has no column defaults (docs/ARCHITECTURE.md §35.1), so a NOT NULL
   * column that a create may leave out needs one here.
   */
  public Field<E, V> defaultValue(V value) {
    this.defaultValue = Objects.requireNonNull(value, "value");
    return this;
  }

  /** Null when none is declared. */
  public V defaultValue() {
    return defaultValue;
  }

  /**
   * The values a string field may hold, known only once the server starts
   * (the declared document types, job types): an enum whose values aren't a
   * Java enum. Shown in /meta as type "enum" with its values, each labelled
   * "{resource}.value.{field}.{value}" (LabelKeys.fieldValue, part of the
   * startup check); a write of another value is 422 INVALID_VALUE. Rows
   * already holding a value no longer in the list are still read as they
   * are. Set before the entity's routes are registered.
   */
  public Field<E, V> oneOf(Collection<String> allowed) {
    requireType(FieldType.STRING, "oneOf");
    if (allowed.isEmpty()) {
      throw new IllegalArgumentException(name + ": oneOf needs at least one value");
    }
    this.values = List.copyOf(allowed);
    return this;
  }

  /**
   * Undoes oneOf: the field takes any value of its type again. For a module
   * whose list turned out empty on this start, since the field is static and
   * may still hold the list of an earlier start in the same JVM.
   */
  public Field<E, V> anyValue() {
    this.values = null;
    return this;
  }

  /** The values oneOf allows; empty when the field takes any value of its type. */
  public List<String> values() {
    return values == null ? List.of() : values;
  }

  private void requireType(FieldType<?> expected, String hint) {
    if (type != expected) {
      throw new IllegalStateException(name + ": " + hint + "() needs a " + expected.name() + " field, not "
          + type.name());
    }
  }

  Field<E, V> decimalKind(DecimalKind kind) {
    requireType(FieldType.DECIMAL, "decimalKind");
    this.decimalKind = Objects.requireNonNull(kind, "kind");
    return this;
  }

  Field<E, V> markId() {
    this.id = true;
    this.creatable = false;
    this.updatable = false;
    return this;
  }

  Field<E, V> markVersion() {
    this.version = true;
    this.creatable = false;
    this.updatable = false;
    return this;
  }

  // ---- accessors ----

  public String name() {
    return name;
  }

  public String column() {
    return column;
  }

  public FieldType<V> type() {
    return type;
  }

  public boolean isRequired() {
    return required;
  }

  public boolean isFilterable() {
    return filterable;
  }

  public boolean isSortable() {
    return sortable;
  }

  public boolean isCreatable() {
    return creatable;
  }

  public boolean isUpdatable() {
    return updatable;
  }

  public boolean isUnique() {
    return unique;
  }

  public boolean isInternal() {
    return internal;
  }

  public boolean isId() {
    return id;
  }

  public boolean isVersion() {
    return version;
  }

  /** Null when unbounded. */
  public Integer maxLength() {
    return maxLength;
  }

  /** Null when unbounded. */
  public BigDecimal min() {
    return min;
  }

  /** Null when unbounded. */
  public BigDecimal max() {
    return max;
  }

  public String readPermission() {
    return readPermission;
  }

  /** The declared scale, null when undeclared. */
  public Integer scale() {
    return scale;
  }

  /** What a decimal field holds, which fixes its column type; null for any other type. */
  public DecimalKind decimalKind() {
    return decimalKind;
  }

  /** Null when the type says it all. */
  public Format format() {
    return format;
  }

  /** Where a money field's currency comes from; null for a field that isn't money. */
  public CurrencySource currency() {
    return currency;
  }

  /** A money amount with at most its currency's decimals (rounded()). */
  public boolean isRounded() {
    return rounded;
  }

  /** Whether Enter stops on this field (quickEntry(...)); null when undeclared. */
  public Boolean quickEntry() {
    return quickEntry;
  }

  /** The entity this field's value points at, when declared with references(). */
  public Optional<EntityDefinition<?>> referencedEntity() {
    return references == null ? Optional.empty() : Optional.of(references.get());
  }

  public String writePermission() {
    return writePermission;
  }

  // ---- typed conditions (platform.query.Select / Update) ----
  // Each operator must be one the field's type allows (FieldType.operators),
  // as in a client's filter; otherwise IllegalArgumentException.

  public Condition<E> eq(V value) {
    return new Condition.Compare<>(this, Operator.EQUALS, value);
  }

  /** Null-safe: a row whose column is NULL counts as different. */
  public Condition<E> ne(V value) {
    return new Condition.Compare<>(this, Operator.NOT_EQUALS, value);
  }

  public Condition<E> gt(V value) {
    return new Condition.Compare<>(this, Operator.GREATER_THAN, value);
  }

  public Condition<E> ge(V value) {
    return new Condition.Compare<>(this, Operator.GREATER_THAN_OR_EQUALS, value);
  }

  public Condition<E> lt(V value) {
    return new Condition.Compare<>(this, Operator.LESS_THAN, value);
  }

  public Condition<E> le(V value) {
    return new Condition.Compare<>(this, Operator.LESS_THAN_OR_EQUALS, value);
  }

  /** A text field containing {@code text}, taken literally (% and _ match themselves). */
  public Condition<E> contains(V text) {
    return new Condition.Compare<>(this, Operator.CONTAINS, text);
  }

  /** A text field starting with {@code text}, taken literally. */
  public Condition<E> startsWith(V text) {
    return new Condition.Compare<>(this, Operator.STARTS_WITH, text);
  }

  /** Never true for an empty collection. */
  public Condition<E> in(Collection<? extends V> values) {
    return new Condition.In<>(this, List.copyOf(values));
  }

  public Condition<E> isNull() {
    return new Condition.IsNull<>(this, true);
  }

  public Condition<E> isNotNull() {
    return new Condition.IsNull<>(this, false);
  }

  // ---- behaviour ----

  public V get(E entity) {
    return getter.apply(entity);
  }

  void readInto(E entity, ResultSet rs) throws SQLException {
    setter.accept(entity, type.read(rs, column));
  }

  /**
   * Declarative checks only (required, length, pattern, range). Business rules
   * live in operations.
   */
  public void validate(V value, List<FieldError> errors) {
    Validation v = Validation.into(errors);
    if (required) {
      v.required(name, value);
    }
    if (value instanceof String s) {
      if (maxLength != null) {
        v.maxLength(name, s, maxLength);
      }
      if (pattern != null) {
        v.matches(name, s, pattern);
      }
      if (values != null && !values.contains(s)) {
        v.add(name, "INVALID_VALUE", "must be one of " + values, Validation.params("values", values));
      }
    }
    if (value instanceof Number n && (min != null || max != null)) {
      BigDecimal d = value instanceof BigDecimal bd ? bd : new BigDecimal(n.toString());
      if (min != null) {
        v.min(name, d, min);
      }
      if (max != null) {
        v.max(name, d, max);
      }
    }
    if (decimalKind != null && value instanceof BigDecimal d) {
      v.maxScale(name, d, scale != null ? scale : decimalKind.scale());
    }
  }


}
