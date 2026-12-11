package com.lesconstructionssapete.stempyerpserver.platform.entity;

/**
 * What a decimal field holds, which fixes its column type (docs/ARCHITECTURE.md §35.6, decided
 * 2026-12-11): four column types for six kinds. Every decimal field of an
 * entity is declared with one (EntityDefinition.amount(...), unitPrice(...)...),
 * the schema convention test checks its column against it, and a value with
 * more decimals than the column is refused (TOO_MANY_DECIMALS) instead of being
 * rounded by the database. A field may declare a smaller scale(n) as its own
 * rule, never a larger one.
 */
public enum DecimalKind {
  /** A real amount: a total, a tax, a balance, a limit. Rounded to its currency's decimals with rounded(). */
  AMOUNT(19, 4),
  /** A price for one unit, not rounded to the currency. */
  UNIT_PRICE(19, 4),
  /** A quantity, in the product's unit. */
  QUANTITY(19, 4),
  /** A cost for one unit: a pack of 1,000 screws at 12.35 is 0.01235 each. */
  UNIT_COST(19, 6),
  /** A percentage, stored as such (5.25 is 5.25 %): discounts, margins, tax and commission rates. */
  PERCENT(9, 6),
  /** Units of the company's base currency for one unit of another. */
  EXCHANGE_RATE(20, 10);

  private final int precision;
  private final int scale;

  DecimalKind(int precision, int scale) {
    this.precision = precision;
    this.scale = scale;
  }

  public int precision() {
    return precision;
  }

  /** The column's decimals: the most a value of this kind may have. */
  public int scale() {
    return scale;
  }

  /** The column type, as information_schema.COLUMNS.COLUMN_TYPE gives it: {@code decimal(19,4)}. */
  public String columnType() {
    return "decimal(" + precision + "," + scale + ")";
  }
}
