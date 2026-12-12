package com.lesconstructionssapete.stempyerpserver.modules.devices;

/** How a workstation's cash drawer opens (docs/ARCHITECTURE.md §36.2). */
public enum CashDrawer {
  /** No drawer. */
  NONE,
  /** Kicked through the receipt printer (ESC/POS), which must then be set. */
  RECEIPT_PRINTER
}
