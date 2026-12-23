package com.lesconstructionssapete.stempyerpserver.modules.inventory;

/** What a reservation holds (docs/ARCHITECTURE.md §30.5). */
public enum SupplyType {
  /** Stock on hand at the reservation's location; its supply id is the location's id. */
  ON_HAND
  // later: TRANSFER_LINE (a transfer on its way), PURCHASE_LINE (a purchase on its way)
}
