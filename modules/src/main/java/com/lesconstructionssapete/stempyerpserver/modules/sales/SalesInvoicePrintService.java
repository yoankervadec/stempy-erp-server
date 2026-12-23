package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.shared.Money;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.LabelKeys;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.CompanyHeaders;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfFormats;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfPages;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentPrint;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * A sales invoice or credit note as a PDF (docs/ARCHITECTURE.md §29.4,
 * GET /sales/invoices/{id}/pdf), from the document as GET shows it and the
 * template pdf/sales-invoice.html (orchestrator).
 *
 * <ul>
 * <li>First page: the company's logo, legal name, address, contacts and
 * GST/QST numbers; the title ("Facture INV-000123", "Note de crédit
 * CN-000004"); the dates, the customer, its reference, the credited invoice,
 * the currency.</li>
 * <li>Bill to: what the invoice froze at posting (billTo*); a draft has
 * none yet, so it shows the customer's current name and address.</li>
 * <li>The lines, then the subtotal, each tax that applies, the total; the
 * notes.</li>
 * <li>A draft prints "BROUILLON" across every page, a cancelled invoice
 * "ANNULÉE": neither can pass for an issued invoice.</li>
 * </ul>
 */
public class SalesInvoicePrintService implements DocumentPrint {

  private static final String INVOICE = SalesInvoice.DEF.name();
  private static final String LINE = SalesInvoiceLine.DEF.name();

  private final DocumentEndpoints documents;
  private final Document invoices;
  private final CustomersApi customers;
  private final UnitOfWorkFactory uowFactory;

  public SalesInvoicePrintService(DocumentEndpoints documents, Document invoices, CustomersApi customers,
      UnitOfWorkFactory uowFactory) {
    this.documents = documents;
    this.invoices = invoices;
    this.customers = customers;
    this.uowFactory = uowFactory;
  }

  @Override
  public Printed print(RequestContext rc, long id, Context c) {
    Map<String, Object> doc = documents.read(rc, invoices, id);
    PdfFormats f = c.formats();
    String kind = String.valueOf(doc.get(SalesInvoice.KIND.name()));
    String status = String.valueOf(doc.get(SalesInvoice.STATUS.name()));
    String number = (String) doc.get(PostedSalesInvoice.INVOICE_NO.name());
    String currency = refTitle(doc, SalesInvoice.CURRENCY_ID.name());

    String kindLabel = c.label(kind, "enum.InvoiceKind." + kind);
    String draft = c.label("DRAFT", "enum.InvoiceStatus.DRAFT");
    String title = number != null ? kindLabel + " " + number : kindLabel + " (" + draft.toLowerCase(c.language().locale()) + ")";

    List<PdfPages.Detail> details = new ArrayList<>();
    detail(details, c, INVOICE, SalesInvoice.INVOICE_DATE.name(), f.date((LocalDate) doc.get(SalesInvoice.INVOICE_DATE.name())));
    if ("INVOICE".equals(kind)) {
      detail(details, c, INVOICE, SalesInvoice.DUE_DATE.name(), f.date((LocalDate) doc.get(SalesInvoice.DUE_DATE.name())));
    }
    detail(details, c, INVOICE, SalesInvoice.CUSTOMER_ID.name(), refTitle(doc, SalesInvoice.CUSTOMER_ID.name()));
    detail(details, c, INVOICE, SalesInvoice.CUSTOMER_REFERENCE.name(),
        (String) doc.get(SalesInvoice.CUSTOMER_REFERENCE.name()));
    detail(details, c, INVOICE, SalesInvoice.CREDITED_INVOICE_ID.name(),
        refTitle(doc, SalesInvoice.CREDITED_INVOICE_ID.name()));
    detail(details, c, INVOICE, SalesInvoice.CURRENCY_ID.name(), currency);

    Map<String, Object> model = new HashMap<>();
    model.put("billToLabel", c.label("billTo", LabelKeys.field(INVOICE, PostedSalesInvoice.BILL_TO_NAME.name())));
    model.put("billTo", billTo(rc, doc, c.language().locale()));
    model.put("labels", Map.of(
        "description", c.label("description", LabelKeys.field(LINE, SalesInvoiceLine.DESCRIPTION.name())),
        "quantity", c.label("quantity", LabelKeys.field(LINE, SalesInvoiceLine.QUANTITY.name())),
        "unit", c.label("unit", LabelKeys.field(LINE, SalesInvoiceLine.UNIT_OF_MEASURE_ID.name())),
        "unitPrice", c.label("unitPrice", LabelKeys.field(LINE, SalesInvoiceLine.UNIT_PRICE.name())),
        "amount", c.label("amount", LabelKeys.field(LINE, SalesInvoiceLine.LINE_AMOUNT.name()))));
    model.put("lines", lines(doc, f, c.label("discount", "salesInvoice.print.discount"), currency));
    model.put("noLines", c.label("noLines", "salesInvoice.print.noLines"));
    model.put("totals", totals(doc, c, f, currency));
    model.put("exemption", exemption(doc, c));
    String notes = (String) doc.get(SalesInvoice.NOTES.name());
    model.put("notes", notes == null || notes.isBlank() ? false : notes.strip());
    model.put("notesLabel", c.label("notes", LabelKeys.field(INVOICE, SalesInvoice.NOTES.name())));
    String body = c.pages().template("pdf/sales-invoice.html").execute(model);

    CompanyHeaders.Header company = c.company();
    String watermark = switch (status) {
      case "DRAFT" -> draft.toUpperCase(c.language().locale());
      case "CANCELLED" -> c.label("CANCELLED", "enum.InvoiceStatus.CANCELLED").toUpperCase(c.language().locale());
      default -> null;
    };
    String printed = c.label("printed", "pdf.printed") + " " + f.timestamp(c.printedAt());
    PdfPages.Page page = new PdfPages.Page(c.language(), title, company == null ? null : company.name(), details,
        title, company == null ? printed : company.name() + " · " + printed, false, body,
        company == null ? null : company.logo(), companyLines(company, c), watermark);
    return new Printed(title, page);
  }

  /** The address, contacts and tax numbers under the company's name. */
  static List<String> companyLines(CompanyHeaders.Header company, Context c) {
    List<String> out = new ArrayList<>();
    if (company == null) {
      return out;
    }
    out.addAll(company.addressLines());
    List<String> contact = new ArrayList<>();
    if (company.phone() != null) {
      contact.add(company.phone());
    }
    if (company.email() != null) {
      contact.add(company.email());
    }
    if (!contact.isEmpty()) {
      out.add(String.join(" · ", contact));
    }
    List<String> taxes = new ArrayList<>();
    if (company.gstNumber() != null) {
      taxes.add(c.label("gstNumber", "company.field.gstNumber") + " " + company.gstNumber());
    }
    if (company.qstNumber() != null) {
      taxes.add(c.label("qstNumber", "company.field.qstNumber") + " " + company.qstNumber());
    }
    if (!taxes.isEmpty()) {
      out.add(String.join(" · ", taxes));
    }
    return out;
  }

  /**
   * Who is billed: the name and address the invoice froze at posting; a draft
   * has none yet, so the customer's as they are now.
   */
  private List<String> billTo(RequestContext rc, Map<String, Object> doc, Locale locale) {
    String name = (String) doc.get(PostedSalesInvoice.BILL_TO_NAME.name());
    if (name != null) {
      return address(name, (String) doc.get(PostedSalesInvoice.BILL_TO_ADDRESS_LINE1.name()),
          (String) doc.get(PostedSalesInvoice.BILL_TO_ADDRESS_LINE2.name()), (String) doc.get(PostedSalesInvoice.BILL_TO_CITY.name()),
          (String) doc.get(PostedSalesInvoice.BILL_TO_PROVINCE_CODE.name()),
          (String) doc.get(PostedSalesInvoice.BILL_TO_POSTAL_CODE.name()),
          (String) doc.get(PostedSalesInvoice.BILL_TO_COUNTRY_CODE.name()), locale);
    }
    Object customerId = doc.get(SalesInvoice.CUSTOMER_ID.name());
    if (!(customerId instanceof Number n)) {
      return List.of();
    }
    return uowFactory.executeReadOnly(uow -> customers.customer(uow, rc.companyId(), n.longValue()))
        .map(cu -> address(cu.name(), cu.addressLine1(), cu.addressLine2(), cu.city(), cu.provinceCode(),
            cu.postalCode(), cu.countryCode(), locale))
        .orElse(List.of());
  }

  /** The lines of an address, the country by its name in the page's language when it isn't Canada. */
  static List<String> address(String name, String line1, String line2, String city, String province,
      String postal, String country, Locale locale) {
    List<String> out = new ArrayList<>();
    for (String s : new String[] { name, line1, line2 }) {
      if (s != null && !s.isBlank()) {
        out.add(s.strip());
      }
    }
    List<String> place = new ArrayList<>();
    for (String s : new String[] { city, province, postal }) {
      if (s != null && !s.isBlank()) {
        place.add(s.strip());
      }
    }
    if (!place.isEmpty()) {
      out.add(String.join(" ", place));
    }
    if (country != null && !country.isBlank() && !"CA".equals(country)) {
      String shown = Locale.of("", country).getDisplayCountry(locale);
      out.add(shown.isBlank() ? country : shown);
    }
    return out;
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> lines(Map<String, Object> doc, PdfFormats f, String discountLabel,
      String currency) {
    List<Map<String, Object>> out = new ArrayList<>();
    Object raw = doc.get(SalesInvoice.LINES_REL.name());
    if (!(raw instanceof List<?> list)) {
      return out;
    }
    for (Object o : list) {
      Map<String, Object> line = (Map<String, Object>) o;
      Map<String, Object> m = new HashMap<>();
      m.put("description", text(line.get(SalesInvoiceLine.DESCRIPTION.name())));
      m.put("quantity", f.number((BigDecimal) line.get(SalesInvoiceLine.QUANTITY.name()), 0));
      m.put("unit", text(refTitle(line, SalesInvoiceLine.UNIT_OF_MEASURE_ID.name())));
      m.put("unitPrice", f.number((BigDecimal) line.get(SalesInvoiceLine.UNIT_PRICE.name()), 2));
      m.put("amount", f.number((BigDecimal) line.get(SalesInvoiceLine.LINE_AMOUNT.name()), 2));
      m.put("discount", discount(line, f, discountLabel, currency));
      out.add(m);
    }
    return out;
  }

  /**
   * Under a discounted line, what came off it (its own discount and its share
   * of the invoice's), "Remise 10 % : -30,00"; null for a line without.
   */
  private static String discount(Map<String, Object> line, PdfFormats f, String label, String currency) {
    if (!(line.get(SalesInvoiceLine.QUANTITY.name()) instanceof BigDecimal quantity)
        || !(line.get(SalesInvoiceLine.UNIT_PRICE.name()) instanceof BigDecimal price)
        || !(line.get(SalesInvoiceLine.LINE_AMOUNT.name()) instanceof BigDecimal amount)) {
      return null;
    }
    java.util.Currency cur;
    try {
      cur = java.util.Currency.getInstance(currency);
    } catch (IllegalArgumentException | NullPointerException e) {
      return null; // not an ISO code: no line can be computed in it
    }
    int digits = cur.getDefaultFractionDigits();
    BigDecimal off = Money.of(price, cur).times(quantity).rounded().amount().subtract(amount);
    if (off.signum() <= 0) {
      return null;
    }
    String percent = line.get(SalesInvoiceLine.DISCOUNT_PERCENT.name()) instanceof BigDecimal p && p.signum() > 0
        ? " " + f.number(p, 0) + " %"
        : "";
    return label + percent + " : -" + f.number(off, digits);
  }

  /**
   * The document's tax exemption under its totals (§19.7): its type, the
   * certificate's number and whose it is, when not the customer's; false
   * when there is none.
   */
  private static Object exemption(Map<String, Object> doc, Context c) {
    String code = SalesInvoice.TAX_EXEMPTION_CODE.name();
    if (doc.get(code) == null) {
      return false;
    }
    List<String> parts = new ArrayList<>();
    parts.add(c.label(code, LabelKeys.field(INVOICE, code)) + " : " + refTitle(doc, code));
    for (String field : List.of(SalesInvoice.TAX_EXEMPTION_NUMBER.name(), SalesInvoice.TAX_EXEMPTION_HOLDER.name())) {
      if (doc.get(field) instanceof String v && !v.isBlank()) {
        parts.add(c.label(field, LabelKeys.field(INVOICE, field)) + " : " + v);
      }
    }
    return String.join(" · ", parts);
  }

  /** The subtotal, each tax that isn't zero, the total. */
  private static List<Map<String, Object>> totals(Map<String, Object> doc, Context c, PdfFormats f, String currency) {
    List<Map<String, Object>> out = new ArrayList<>();
    out.add(total(c, f, currency, SalesInvoice.SUBTOTAL.name(), doc, false));
    for (var tax : List.of(SalesInvoice.GST_AMOUNT, SalesInvoice.HST_AMOUNT, SalesInvoice.QST_AMOUNT,
        SalesInvoice.PST_AMOUNT)) {
      Object v = doc.get(tax.name());
      if (v instanceof BigDecimal d && d.signum() != 0) {
        out.add(total(c, f, currency, tax.name(), doc, false));
      }
    }
    out.add(total(c, f, currency, SalesInvoice.TOTAL.name(), doc, true));
    return out;
  }

  private static Map<String, Object> total(Context c, PdfFormats f, String currency, String field,
      Map<String, Object> doc, boolean grand) {
    return Map.of("label", c.label(field, LabelKeys.field(INVOICE, field)),
        "amount", f.money((BigDecimal) doc.get(field), currency), "grand", grand);
  }

  private static void detail(List<PdfPages.Detail> out, Context c, String resource, String field, String value) {
    if (value != null && !value.isBlank()) {
      out.add(new PdfPages.Detail(c.label(field, LabelKeys.field(resource, field)), value));
    }
  }

  private static String refTitle(Map<String, Object> row, String field) {
    if (row.get("_refs") instanceof Map<?, ?> refs && refs.get(field) instanceof Map<?, ?> ref
        && ref.get("title") != null) {
      return String.valueOf(ref.get("title"));
    }
    Object v = row.get(field);
    return v == null ? null : String.valueOf(v);
  }

  private static String text(Object v) {
    return v == null ? "" : String.valueOf(v);
  }
}
