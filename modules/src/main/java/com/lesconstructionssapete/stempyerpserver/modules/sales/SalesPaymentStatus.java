package com.lesconstructionssapete.stempyerpserver.modules.sales;

/** Where a back-office payment is in its life (docs/ARCHITECTURE.md §33.15 step 7). */
public enum SalesPaymentStatus {
  /** Numbered, in the books and in the customer ledger. */
  POSTED,
  /** Taken back (a bounced cheque, a mistake): its mirror entry posted, its applications undone. */
  REVERSED
}
