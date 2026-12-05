package com.lesconstructionssapete.stempyerpserver.platform.testsupport;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;

/** Real, tiny PDFs for tests that join them (bulk print, docs/ARCHITECTURE.md §29.8). */
public final class TestPdfs {

  private TestPdfs() {
  }

  /** A PDF of {@code pages} pages, each {@code width} points wide, so a test can tell documents apart. */
  public static byte[] pdf(int pages, float width) {
    try (PDDocument doc = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
      for (int i = 0; i < pages; i++) {
        doc.addPage(new PDPage(new PDRectangle(width, 792)));
      }
      doc.save(out);
      return out.toByteArray();
    } catch (IOException e) {
      throw new IllegalStateException(e);
    }
  }

  /** Each page's width, in order. */
  public static List<Float> widths(byte[] pdf) throws IOException {
    try (PDDocument doc = Loader.loadPDF(pdf)) {
      List<Float> out = new ArrayList<>();
      doc.getPages().forEach(p -> out.add(p.getMediaBox().getWidth()));
      return out;
    }
  }
}
