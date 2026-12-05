package com.lesconstructionssapete.stempyerpserver.platform.pdf;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

import org.apache.pdfbox.io.IOUtils;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.multipdf.PDFMergerUtility;

/**
 * Joins rendered PDFs into one, in the order given (docs/ARCHITECTURE.md
 * §29.8, bulk print). Each document is rendered on its own first, so it keeps
 * its own page numbers ("Page 1 of 2") and running header and footer; one HTML
 * of several documents would number its pages across all of them.
 *
 * In the JVM with PDFBox, in memory: Gotenberg's image is Chromium only and
 * its PDF-manipulation routes are off (§29.7). A bulk print is a few dozen
 * one- or two-page documents, so memory is not a concern.
 */
public final class PdfMerger {

  private PdfMerger() {
  }

  /** One PDF of {@code pdfs}, in order; a single one comes back as is. */
  public static byte[] merge(List<byte[]> pdfs) {
    if (pdfs.isEmpty()) {
      throw new IllegalArgumentException("Nothing to merge");
    }
    if (pdfs.size() == 1) {
      return pdfs.getFirst();
    }
    PDFMergerUtility merger = new PDFMergerUtility();
    for (byte[] pdf : pdfs) {
      merger.addSource(new RandomAccessReadBuffer(pdf));
    }
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    merger.setDestinationStream(out);
    try {
      merger.mergeDocuments(IOUtils.createMemoryOnlyStreamCache());
    } catch (IOException e) {
      // the renderer's own output, so not the caller's fault: a 500
      throw new IllegalStateException("Could not merge " + pdfs.size() + " PDFs", e);
    }
    return out.toByteArray();
  }
}
