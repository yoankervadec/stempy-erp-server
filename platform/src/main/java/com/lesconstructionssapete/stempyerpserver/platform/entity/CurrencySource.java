package com.lesconstructionssapete.stempyerpserver.platform.entity;

/**
 * Where a money field's currency comes from (docs/ARCHITECTURE.md §5.4),
 * declared with Field.money(...):
 * <ul>
 * <li>the company's base currency: {@code money()} (both parts null);</li>
 * <li>a currency id on the same row: {@code money(CURRENCY_ID)} ({@code parent}
 * null);</li>
 * <li>a currency id on the row a many-to-one relation points at:
 * {@code money(ORDER_REL, Order.CURRENCY_ID)}, for a document's lines in their
 * header's currency.</li>
 * </ul>
 *
 * @param parent the many-to-one relation to the row holding the currency; null
 *               for the row itself
 * @param field  the field holding a currencies id (on this entity, or on the
 *               parent's); null for the company's base currency
 */
public record CurrencySource(Relation<?, ?> parent, Field<?, Long> field) {

  static final CurrencySource COMPANY = new CurrencySource(null, null);

  public boolean isCompany() {
    return field == null;
  }

  public boolean isParent() {
    return parent != null;
  }

  /** The currency field as /meta and filters name it ("currencyId", "order.currencyId"); null for the company. */
  public String path() {
    if (field == null) {
      return null;
    }
    return parent == null ? field.name() : parent.name() + "." + field.name();
  }
}
