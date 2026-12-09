package com.lesconstructionssapete.stempyerpserver.modules.inventory;

/**
 * What an inventory value entry is: a movement's own cost (DIRECT), or the
 * correction of a cost taken earlier (ADJUSTMENT). Stored by name.
 */
public enum ValueEntryKind {
  DIRECT, ADJUSTMENT
}
