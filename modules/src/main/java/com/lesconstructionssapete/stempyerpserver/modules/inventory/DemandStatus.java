package com.lesconstructionssapete.stempyerpserver.modules.inventory;

/** Where a demand line stands with the allocation job (docs/ARCHITECTURE.md §30.5). */
public enum DemandStatus {
  /** New or changed: the job hasn't decided for it yet (within a minute). */
  PENDING,
  /** It holds all it wants. */
  RESERVED,
  /** It holds less than it wants, maybe nothing: the rest is its backorder. */
  BACKORDERED
}
