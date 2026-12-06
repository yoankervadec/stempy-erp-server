package com.lesconstructionssapete.stempyerpserver.modules.sales;

/**
 * When a commission is earned (docs/ARCHITECTURE.md §33.11): when the invoice
 * or credit note posts. PAID waits for customer payments.
 */
public enum CommissionEarnedOn {
  INVOICED
}
