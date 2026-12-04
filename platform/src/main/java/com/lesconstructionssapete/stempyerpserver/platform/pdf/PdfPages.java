package com.lesconstructionssapete.stempyerpserver.platform.pdf;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.samskivert.mustache.Mustache;
import com.samskivert.mustache.Template;

/**
 * The page every PDF shares (docs/ARCHITECTURE.md §29.3): Letter, portrait or
 * landscape; the embedded fonts (Noto Sans, OFL); on the first page the
 * company's logo and name, the title and "label: value" details; on every
 * page a running title at the top right, a running line (company, printed at,
 * by whom) and "Page X de Y" at the bottom, as CSS margin boxes. The body is
 * HTML the caller built, usually from a template of its own (template(...)):
 * escaping its values is the template's job, and JMustache does it.
 *
 * Templates are classpath resources (pdf/page.html), loaded once; a
 * template's partials ({{> name}}) are resolved next to it. A missing value is
 * an error, not an empty string.
 */
public final class PdfPages {

  private static final String FONTS = "pdf/fonts/";
  private static final List<String> FONT_FILES = List.of("NotoSans-Regular.ttf", "NotoSans-Bold.ttf");

  /** A labelled value on the first page (a report's parameter). */
  public record Detail(String label, String value) {
  }

  /** The company's logo, sent with the page as {@code fileName} (logo.png, logo.jpg). */
  public record Logo(String fileName, byte[] bytes) {
  }

  /**
   * One page to build.
   *
   * @param company       the company's name, under the title; null for none
   * @param runningTop    every page's top right (a report's title and period)
   * @param runningBottom every page's bottom left (company, printed at, by whom)
   * @param bodyHtml      already escaped HTML, after the first page's head
   * @param companyLines  under the company's name on the first page: its address and contacts (documents)
   * @param watermark     across every page, faint ("BROUILLON", "ANNULÉE"); null for none
   */
  public record Page(Language language, String title, String company, List<Detail> details, String runningTop,
      String runningBottom, boolean landscape, String bodyHtml, Logo logo, List<String> companyLines,
      String watermark) {

    public Page {
      Objects.requireNonNull(language, "language");
      Objects.requireNonNull(title, "title");
      details = List.copyOf(details);
      Objects.requireNonNull(bodyHtml, "bodyHtml");
      companyLines = companyLines == null ? List.of() : List.copyOf(companyLines);
    }

    /** A page without company lines or watermark (reports, lists). */
    public Page(Language language, String title, String company, List<Detail> details, String runningTop,
        String runningBottom, boolean landscape, String bodyHtml, Logo logo) {
      this(language, title, company, details, runningTop, runningBottom, landscape, bodyHtml, logo, List.of(), null);
    }
  }

  private final Messages messages;
  private final Mustache.Compiler compiler;
  private final Map<String, byte[]> fonts;
  private final Map<String, Template> templates = new ConcurrentHashMap<>();

  public PdfPages(Messages messages) {
    this.messages = Objects.requireNonNull(messages, "messages");
    this.compiler = Mustache.compiler().escapeHTML(true).withLoader(PdfPages::resource);
    Map<String, byte[]> loaded = new LinkedHashMap<>();
    for (String f : FONT_FILES) {
      loaded.put(f, bytes(FONTS + f));
    }
    this.fonts = Map.copyOf(loaded);
  }

  /** The page as a document for a PdfRenderer: its HTML, the fonts and the logo. */
  public PdfDocument document(Page page) {
    Map<String, Object> model = new HashMap<>();
    model.put("lang", page.language().code());
    model.put("title", page.title());
    model.put("company", page.company() == null ? false : page.company());
    model.put("companyLines", page.companyLines());
    model.put("watermark", page.watermark() == null ? false : page.watermark());
    model.put("hasDetails", !page.details().isEmpty());
    model.put("details", page.details());
    model.put("logo", page.logo() == null ? false : page.logo().fileName());
    model.put("pageSize", page.landscape() ? "Letter landscape" : "Letter");
    model.put("runningTop", cssString(page.runningTop() == null ? "" : page.runningTop()));
    model.put("runningBottom", cssString(page.runningBottom() == null ? "" : page.runningBottom()));
    model.put("pageCounter", cssString(messages.label(page.language(), "Page", "pdf.page") + " ")
        + " counter(page) " + cssString(" " + messages.label(page.language(), "of", "pdf.of") + " ")
        + " counter(pages)");
    model.put("body", page.bodyHtml());
    Map<String, byte[]> files = new LinkedHashMap<>(fonts);
    if (page.logo() != null) {
      files.put(page.logo().fileName(), page.logo().bytes());
    }
    return new PdfDocument(template("pdf/page.html").execute(model), files);
  }

  /** A template from the classpath ({@code pdf/report.html}), compiled once. */
  public Template template(String resource) {
    return templates.computeIfAbsent(resource, r -> {
      try (Reader reader = resource(r)) {
        return compiler.compile(reader);
      } catch (IOException e) {
        throw new UncheckedIOException(e);
      }
    });
  }

  /**
   * A CSS string literal ({@code content: "..."}) for any text: quotes and
   * backslashes escaped, and every character that could end the style
   * element or the declaration ({@code < > & ; { }}, controls) written as a
   * CSS escape.
   */
  static String cssString(String text) {
    StringBuilder out = new StringBuilder(text.length() + 2).append('"');
    for (int i = 0; i < text.length(); i++) {
      char ch = text.charAt(i);
      if (ch == '"' || ch == '\\') {
        out.append('\\').append(ch);
      } else if (ch < 0x20 || ch == 0x7f || "<>&;{}".indexOf(ch) >= 0) {
        out.append('\\').append(Integer.toHexString(ch)).append(' ');
      } else {
        out.append(ch);
      }
    }
    return out.append('"').toString();
  }

  private static Reader resource(String name) {
    String path = name.endsWith(".html") ? name : "pdf/" + name + ".html";
    InputStream in = PdfPages.class.getClassLoader().getResourceAsStream(path);
    if (in == null) {
      throw new IllegalStateException("Missing PDF template " + path);
    }
    return new InputStreamReader(in, StandardCharsets.UTF_8);
  }

  private static byte[] bytes(String path) {
    try (InputStream in = PdfPages.class.getClassLoader().getResourceAsStream(path)) {
      if (in == null) {
        throw new IllegalStateException("Missing PDF resource " + path);
      }
      return in.readAllBytes();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }
}
