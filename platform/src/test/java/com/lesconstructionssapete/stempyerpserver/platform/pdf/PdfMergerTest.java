package com.lesconstructionssapete.stempyerpserver.platform.pdf;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

import static com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestPdfs.pdf;
import static com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestPdfs.widths;

/** Joining rendered PDFs for bulk print (docs/ARCHITECTURE.md §29.8). */
class PdfMergerTest {

  @Test
  void documentsAreJoinedInTheOrderGivenWithAllTheirPages() throws Exception {
    byte[] merged = PdfMerger.merge(List.of(pdf(2, 300), pdf(1, 400), pdf(3, 500)));

    assertEquals(List.of(300f, 300f, 400f, 500f, 500f, 500f), widths(merged));
  }

  @Test
  void oneDocumentComesBackAsIsAndNoneIsABug() {
    byte[] one = pdf(1, 612);
    assertArrayEquals(one, PdfMerger.merge(List.of(one)));
    assertThrows(IllegalArgumentException.class, () -> PdfMerger.merge(List.of()));
  }

  @Test
  void somethingThatIsNotAPdfFailsAsABug() {
    assertThrows(IllegalStateException.class, () -> PdfMerger.merge(List.of(pdf(1, 612), "oops".getBytes())));
  }
}
