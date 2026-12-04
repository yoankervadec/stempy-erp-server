package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.time.Instant;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.CompanyHeaders;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfFormats;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfPages;

/**
 * How a module prints one of its records (docs/ARCHITECTURE.md §29.4): an
 * invoice, a credit note. Registered with EntityEndpoints.print(...), which
 * serves GET {path}/{id}/pdf, checks the read permission, picks the language
 * and renders; the module only builds the page (usually from a template of
 * its own through PdfPages.template).
 */
@FunctionalInterface
public interface DocumentPrint {

  /**
   * What the page is printed with.
   *
   * @param language  the page's: the caller's, or the ?language= they asked for
   * @param company   the company's header (name, logo, address, tax numbers); null if it has none
   * @param userName  who prints it; null if unknown
   */
  record Context(Language language, PdfFormats formats, Messages messages, PdfPages pages,
      CompanyHeaders.Header company, String userName, Instant printedAt) {

    public Context {
      Objects.requireNonNull(language, "language");
      Objects.requireNonNull(formats, "formats");
      Objects.requireNonNull(messages, "messages");
      Objects.requireNonNull(pages, "pages");
      Objects.requireNonNull(printedAt, "printedAt");
    }

    /** A text in the page's language: the first key that has one, else the name humanized. */
    public String label(String name, String... keys) {
      return messages.label(language, name, keys);
    }
  }

  /** The page, and the file's name without its extension ("Facture INV-000123"). */
  record Printed(String fileTitle, PdfPages.Page page) {
  }

  /** The record's page; 404 (ResourceNotFoundException) when the caller can't see it. */
  Printed print(RequestContext rc, long id, Context context);
}
