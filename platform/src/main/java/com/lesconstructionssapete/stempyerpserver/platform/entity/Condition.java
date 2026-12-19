package com.lesconstructionssapete.stempyerpserver.platform.entity;

import java.util.List;
import java.util.Objects;

/**
 * A typed condition on the rows of entity {@code E}, written by server code
 * (Select, Update in platform.query), never parsed from a client. Built from
 * the entity's fields, so a value of the wrong type or a field of another
 * entity does not compile:
 *
 * <pre>
 * Product.ID.eq(productId)
 * Condition.or(ProductBarcode.IS_PRIMARY.eq(true), ProductBarcode.ID.in(ids))
 * </pre>
 *
 * Values are bound through the field's FieldType, never written into the SQL.
 */
public sealed interface Condition<E> {

  /** A comparison of a column with a value; NE is null-safe (a NULL column differs from any value). */
  enum Comparison {
    EQ("="), NE("<>"), GT(">"), GE(">="), LT("<"), LE("<=");

    private final String sql;

    Comparison(String sql) {
      this.sql = sql;
    }

    public String sql() {
      return sql;
    }
  }

  record Compare<E, V>(Field<E, V> field, Comparison op, V value) implements Condition<E> {
    public Compare {
      Objects.requireNonNull(field, "field");
      Objects.requireNonNull(op, "op");
      Objects.requireNonNull(value, () -> field.name() + ": compare with null through isNull() / isNotNull()");
    }
  }

  /** The column is one of the values; never true for an empty list. */
  record In<E, V>(Field<E, V> field, List<V> values) implements Condition<E> {
    public In {
      Objects.requireNonNull(field, "field");
      values = List.copyOf(values); // refuses null values
    }
  }

  record IsNull<E>(Field<E, ?> field, boolean isNull) implements Condition<E> {
    public IsNull {
      Objects.requireNonNull(field, "field");
    }
  }

  record And<E>(List<Condition<E>> children) implements Condition<E> {
    public And {
      children = List.copyOf(children);
    }
  }

  record Or<E>(List<Condition<E>> children) implements Condition<E> {
    public Or {
      children = List.copyOf(children);
    }
  }

  record Not<E>(Condition<E> child) implements Condition<E> {
    public Not {
      Objects.requireNonNull(child, "child");
    }
  }

  @SafeVarargs
  static <E> Condition<E> and(Condition<E>... children) {
    return new And<>(List.of(children));
  }

  @SafeVarargs
  static <E> Condition<E> or(Condition<E>... children) {
    return new Or<>(List.of(children));
  }

  static <E> Condition<E> not(Condition<E> child) {
    return new Not<>(child);
  }
}
