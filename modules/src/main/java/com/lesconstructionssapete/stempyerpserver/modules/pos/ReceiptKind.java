package com.lesconstructionssapete.stempyerpserver.modules.pos;

/**
 * What a printed receipt is (docs/ARCHITECTURE.md §33.14): the RECEIPT with
 * its prices, or a GIFT receipt without them. Each kind has its own original;
 * the later prints of a kind are copies.
 */
public enum ReceiptKind {
  RECEIPT, GIFT
}
