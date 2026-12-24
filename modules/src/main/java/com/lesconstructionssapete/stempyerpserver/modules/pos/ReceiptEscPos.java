package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.util.Base64;

import com.lesconstructionssapete.stempyerpserver.shared.EscPos;

/**
 * A receipt's layout as the printer's bytes (docs/ARCHITECTURE.md §33.14),
 * pure: the whole job, so the client only hands it to the printer. The
 * drawer's kick first, so it opens while the paper prints; then the elements
 * in order, the barcode as wide as the paper lets it; then the cut.
 */
final class ReceiptEscPos {

  private ReceiptEscPos() {
  }

  /** A job that only opens the drawer: nothing printed, nothing cut. */
  static String kick() {
    return Base64.getEncoder().encodeToString(EscPos.start().kickDrawer().bytes());
  }

  /** The job, base64. */
  static String of(ReceiptLayout.Layout layout, boolean kickDrawer) {
    EscPos job = EscPos.start();
    if (kickDrawer) {
      job.kickDrawer();
    }
    for (ReceiptLayout.Element e : layout.elements()) {
      if ("barcode".equals(e.type())) {
        job.barcode128(e.text(), layout.columns() * EscPos.DOTS_PER_COLUMN);
      } else {
        job.line(e.text(), e.bold(), e.large());
      }
    }
    return Base64.getEncoder().encodeToString(job.cut().bytes());
  }
}
