package com.lesconstructionssapete.stempyerpserver.modules.devices;

/** The paper a receipt printer takes (docs/ARCHITECTURE.md §36.2). */
public enum ReceiptPrinterWidth {
  MM_58(32),
  MM_80(48);

  private final int columns;

  ReceiptPrinterWidth(int columns) {
    this.columns = columns;
  }

  /** The characters a line holds in the printer's standard font (12 by 24 dots). */
  public int columns() {
    return columns;
  }

  /** The columns of a stored width; null for none or an unknown one. */
  static Integer columnsOf(String stored) {
    if (stored == null) {
      return null;
    }
    for (ReceiptPrinterWidth w : values()) {
      if (w.name().equals(stored)) {
        return w.columns;
      }
    }
    return null;
  }
}
