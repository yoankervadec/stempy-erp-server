package com.lesconstructionssapete.stempyerpserver.platform.pdf;

import com.lesconstructionssapete.stempyerpserver.platform.error.ServiceUnavailableException;

/**
 * Turns a page into a PDF (docs/ARCHITECTURE.md §29). A platform service:
 * GotenbergRenderer on a server, a fake in tests that only look at the HTML.
 */
public interface PdfRenderer {

  /** The code of the 503 a renderer answers when it can't render now. */
  String UNAVAILABLE = "PDF_UNAVAILABLE";

  /**
   * The PDF's bytes; throws ServiceUnavailableException (503
   * PDF_UNAVAILABLE) when the renderer is down, busy or too slow.
   */
  byte[] render(PdfDocument document);

  /** For a server started without PDF settings (a CLI command): every render is 503. */
  static PdfRenderer unconfigured() {
    return document -> {
      throw new ServiceUnavailableException(UNAVAILABLE, "No PDF renderer is configured on this server");
    };
  }
}
