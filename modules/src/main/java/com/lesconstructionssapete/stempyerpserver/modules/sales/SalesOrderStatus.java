package com.lesconstructionssapete.stempyerpserver.modules.sales;

/** Where a sales order is in its life (docs/ARCHITECTURE.md §33.8, §35.9). */
public enum SalesOrderStatus {
  /** Editable until a line posts; its lines not posted reserve at its location (§30.5). */
  OPEN,
  /** Every line posted: moved to PostedSalesOrder. */
  POSTED,
  /** Closed with lines not posted, their reservations released: moved to PostedSalesOrder. */
  CLOSED
}
