package com.lesconstructionssapete.stempyerpserver.modules.pos;

/**
 * What a printed receipt is (docs/ARCHITECTURE.md §33.14): the RECEIPT with
 * its prices, or a GIFT receipt without them. Each kind has its own original;
 * the later prints of a kind are copies. A QUOTE is a saved quote's printout
 * (§33.15 step 9c): never a copy, since a quote may change between prints.
 */
public enum ReceiptKind {
  RECEIPT, GIFT, QUOTE
}
