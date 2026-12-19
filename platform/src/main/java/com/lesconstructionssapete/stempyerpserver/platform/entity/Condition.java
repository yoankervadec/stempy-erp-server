package com.lesconstructionssapete.stempyerpserver.platform.entity;

import java.util.EnumSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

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
 * The operators are the clients' (Operator), and a field takes those its
 * FieldType allows, as in a client's filter; LIKE patterns are left to
 * clients. Values are bound through the field's FieldType, never written into
 * the SQL.
 */
public sealed interface Condition<E> {

  /** The operators of {@link Compare}: IN and IS_NULL have their own conditions. */
  Set<Operator> COMPARISONS = EnumSet.of(Operator.EQUALS, Operator.NOT_EQUALS, Operator.GREATER_THAN,
      Operator.GREATER_THAN_OR_EQUALS, Operator.LESS_THAN, Operator.LESS_THAN_OR_EQUALS, Operator.CONTAINS,
      Operator.STARTS_WITH);

  /**
   * A column against one value. NOT_EQUALS is null-safe (a NULL column differs
   * from any value); CONTAINS and STARTS_WITH match the text literally.
   */
  record Compare<E, V>(Field<E, V> field, Operator op, V value) implements Condition<E> {
    public Compare {
      Objects.requireNonNull(field, "field");
      Objects.requireNonNull(op, "op");
      if (!COMPARISONS.contains(op)) {
        throw new IllegalArgumentException(op + " is not a comparison");
      }
      allowed(field, op);
      Objects.requireNonNull(value, () -> field.name() + ": compare with null through isNull() / isNotNull()");
    }
  }

  /** The column is one of the values; never true for an empty list. */
  record In<E, V>(Field<E, V> field, List<V> values) implements Condition<E> {
    public In {
      Objects.requireNonNull(field, "field");
      allowed(field, Operator.IN);
      values = List.copyOf(values); // refuses null values
    }
  }

  record IsNull<E>(Field<E, ?> field, boolean isNull) implements Condition<E> {
    public IsNull {
      Objects.requireNonNull(field, "field");
      allowed(field, Operator.IS_NULL);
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

  /** The FieldType's rule, as for a client's filter (operator_not_allowed). */
  private static void allowed(Field<?, ?> field, Operator op) {
    if (!field.type().operators().contains(op)) {
      throw new IllegalArgumentException(field.name() + ": '" + op.wire() + "' is not allowed on "
          + field.type().name() + " fields");
    }
  }
}
