package com.lesconstructionssapete.stempyerpserver.platform.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.samskivert.mustache.MustacheException;

/** The shared PDF page (docs/ARCHITECTURE.md §29.3) and its formats; rendering is in GotenbergRendererTest. */
class PdfPagesTest {

  private final PdfPages pages = new PdfPages(Messages.load(PdfPagesTest.class.getClassLoader(), List.of("platform")));

  private PdfPages.Page page(String title, String runningTop, boolean landscape, PdfPages.Logo logo) {
    return new PdfPages.Page(Language.FR, title, "Sapete & fils",
        List.of(new PdfPages.Detail("Du", "1 janvier 2026"), new PdfPages.Detail("Compte", "<1010>")),
        runningTop, "Sapete · imprimé par yoan", landscape, "<table><tr><td>body</td></tr></table>", logo);
  }

  @Test
  void aPageCarriesItsFontsLanguageTitleDetailsAndBody() {
    PdfDocument doc = pages.document(page("Balance de vérification", "Balance", false, null));
    String html = doc.html();

    assertEquals(List.of("NotoSans-Bold.ttf", "NotoSans-Regular.ttf"), doc.files().keySet().stream().sorted().toList());
    assertTrue(doc.files().get("NotoSans-Regular.ttf").length > 100_000);
    assertTrue(html.contains("<html lang=\"fr\">"), html);
    assertTrue(html.contains("<h1>Balance de vérification</h1>"), html);
    assertTrue(html.contains("Sapete &amp; fils"), html); // values are escaped
    assertTrue(html.contains("<dt>Compte</dt><dd>&lt;1010&gt;</dd>"), html);
    assertTrue(html.contains("<table><tr><td>body</td></tr></table>"), html); // the body is the caller's HTML
    assertTrue(html.contains("size: Letter;"), html);
    assertTrue(html.contains("content: \"Page \" counter(page) \" de \" counter(pages)"), html);
    assertFalse(html.contains("<img"), "no logo");
  }

  @Test
  void aLandscapePageWithALogo() {
    PdfDocument doc = pages.document(page("T", "R", true, new PdfPages.Logo("logo.png", new byte[] { 1, 2 })));

    assertTrue(doc.html().contains("size: Letter landscape;"), doc.html());
    assertTrue(doc.html().contains("<img src=\"logo.png\""), doc.html());
    assertEquals(2, doc.files().get("logo.png").length);
  }

  @Test
  void aRunningTextCanNeverLeaveItsCssString() {
    String nasty = "Q1 \"report\" \\ </style><script>x</script>; } @page {";
    PdfDocument doc = pages.document(page("T", nasty, false, null));

    assertFalse(doc.html().contains("</style><script>"), doc.html());
    assertEquals("\"a\\\"b\\\\c \\3c /style\\3e  \\3b  \\7d \"", PdfPages.cssString("a\"b\\c </style> ; }"));
  }

  @Test
  void aTemplateRefusesAMissingValueAndABadFileName() {
    assertThrows(MustacheException.class, () -> pages.template("pdf/page.html").execute(Map.of("lang", "fr")));
    assertThrows(IllegalArgumentException.class, () -> new PdfDocument("<p>", Map.of("../etc/passwd", new byte[0])));
    assertThrows(IllegalArgumentException.class, () -> new PdfDocument("<p>", Map.of("index.html", new byte[0])));
  }

  @Test
  void formatsFollowTheLanguage() {
    PdfFormats fr = new PdfFormats(Language.FR);
    PdfFormats en = new PdfFormats(Language.EN);

    assertEquals("-1 234,50 $", fr.money(new BigDecimal("-1234.5"), "CAD"));
    assertEquals("1 234,50 $ US", fr.money(new BigDecimal("1234.5"), "USD"));
    assertEquals("$1,234.50", en.money(new BigDecimal("1234.5"), "CAD"));
    assertEquals("1 235 ¥", fr.money(new BigDecimal("1234.5"), "JPY")); // no decimals, half up
    assertEquals("1 234,500", fr.number(new BigDecimal("1234.5"), 3));
    assertEquals("1,234.5678", en.number(new BigDecimal("1234.5678"), 2)); // never drops decimals it has
    assertEquals("3 décembre 2026", fr.date(LocalDate.of(2026, 12, 3)));
    assertEquals("December 3, 2026", en.date(LocalDate.of(2026, 12, 3)));
    assertEquals("2026-12-03", fr.shortDate(LocalDate.of(2026, 12, 3)));
    assertEquals("2026-12-03 23:45 UTC", fr.timestamp(Instant.parse("2026-12-03T23:45:06Z")));
    assertEquals("", fr.money(null, "CAD"));
  }

  @Test
  void momentsAreShownInTheReadersZoneWithItsAbbreviation() {
    ZoneId toronto = ZoneId.of("America/Toronto");
    Instant winter = Instant.parse("2026-12-03T23:45:06Z");
    Instant summer = Instant.parse("2026-07-03T23:45:06Z");

    // a no-break space before the zone, which follows daylight saving time
    assertEquals("2026-12-03 18:45\u00a0HNE", new PdfFormats(Language.FR, toronto).timestamp(winter));
    assertEquals("2026-07-03 19:45\u00a0HAE", new PdfFormats(Language.FR, toronto).timestamp(summer));
    assertEquals("2026-12-03 18:45\u00a0EST", new PdfFormats(Language.EN, toronto).timestamp(winter));
  }
}
