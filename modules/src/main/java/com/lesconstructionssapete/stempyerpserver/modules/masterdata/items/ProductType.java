package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

/** What a product is for stock (docs/ARCHITECTURE.md §30.2): only INVENTORY products have stock. */
public enum ProductType {
  /** Counted: on hand per location, costed, reserved. */
  INVENTORY,
  /** Bought and sold, never counted (a special order, a consumable). */
  NON_INVENTORY,
  /** Labour, delivery, installation. */
  SERVICE
}
