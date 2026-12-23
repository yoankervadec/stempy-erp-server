package com.lesconstructionssapete.stempyerpserver.modules.sales;

/** Where a sales order is in its life (docs/ARCHITECTURE.md §33.8). */
public enum SalesOrderStatus {
  /** Editable; its lines reserve at its location (§30.5). */
  OPEN
}
