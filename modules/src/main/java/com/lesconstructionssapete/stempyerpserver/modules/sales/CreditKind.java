package com.lesconstructionssapete.stempyerpserver.modules.sales;

/**
 * What a credit note's line credits of the invoice line it names
 * (docs/ARCHITECTURE.md §28.7, §33.10).
 */
public enum CreditKind {
  /**
   * Units of the line as they were sold: the amount and the taxes are the
   * server's, pro rata of what remains of the line's, and the last units take
   * exactly what remains.
   */
  RETURN,
  /** Money only (a price adjustment, an allowance): the price as entered, the taxes pro rata, no stock. */
  PRICE
}
