package com.lesconstructionssapete.stempyerpserver.modules.sales;

/** What a sales register entry records (docs/ARCHITECTURE.md §28.12). */
public enum RegisterSourceType {
  /** A completed POS transaction: a sale, a pickup, a deposit, a return, any mix of them (§33.4). */
  POS_TRANSACTION,
  /** A sales order posted outside the POS (§33.8). */
  SALES_ORDER,
  /** A back-office invoice or credit note posted. */
  SALES_INVOICE
}
