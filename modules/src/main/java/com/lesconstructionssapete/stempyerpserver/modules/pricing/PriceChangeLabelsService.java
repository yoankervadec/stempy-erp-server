package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductUnits;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.LabelKeys;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.Code128;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.CompanyHeaders;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfFormats;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfPages;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentPrint;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * A price change's shelf labels (docs/ARCHITECTURE.md §32.4), its PDF
 * (GET /pricing/price-changes/{id}/pdf, and bulk print): a sheet of labels to
 * cut, three across, one per line in line order, each with the product's
 * name, the new price in large type, the product number as a Code 128 barcode
 * and in text, and the date the price takes effect. The template is
 * pdf/price-labels.html.
 *
 * <p>
 * The price is the sales unit's (what a shelf sells by), converted from the
 * price unit's to the cent; when the two differ, each says its unit and the
 * price unit's follows in small type: "4.53 / PC", then "0.85 / FBM"
 * (§33.17).
 *
 * <p>
 * Only an approved or applied change prints (409 NOT_APPROVED_YET): a draft's
 * prices may still change, and a cancelled change's never take effect. The
 * same rule makes _meta.can.print false (PriceChangeService.canPrint).
 */
public class PriceChangeLabelsService implements DocumentPrint {

  private static final String CHANGE = PriceChange.DEF.name();

  private final DocumentEndpoints documents;
  private final Document changes;
  private final ItemsApi items;
  private final UnitOfWorkFactory uowFactory;

  PriceChangeLabelsService(DocumentEndpoints documents, Document changes, ItemsApi items,
      UnitOfWorkFactory uowFactory) {
    this.documents = documents;
    this.changes = changes;
    this.items = items;
    this.uowFactory = uowFactory;
  }

  @Override
  public Printed print(RequestContext rc, long id, Context c) {
    Map<String, Object> doc = documents.read(rc, changes, id);
    if (!PriceChangeService.printable(doc)) {
      throw new ConflictException("NOT_APPROVED_YET",
          "Shelf labels print once the price change is approved, and not for a cancelled one");
    }
    PdfFormats f = c.formats();
    String number = (String) doc.get(PriceChange.CHANGE_NO.name());
    String title = c.label("Shelf labels", "priceChange.print.title") + " " + number;
    String date = f.date((LocalDate) doc.get(PriceChange.EFFECTIVE_DATE.name()));

    List<Map<String, Object>> lines = lines(doc);
    List<Long> productIds = lines.stream()
        .map(l -> ((Number) l.get(PriceChangeLine.PRODUCT_ID.name())).longValue()).toList();
    record Loaded(Map<Long, ProductInfo> products, Map<Long, ProductUnits> units) {
    }
    Loaded loaded = uowFactory.executeReadOnly(uow -> new Loaded(items.products(uow, rc.companyId(), productIds),
        items.units(uow, rc.companyId(), productIds)));
    Map<Long, ProductInfo> products = loaded.products();

    String from = c.label("Price as of", "priceChange.print.from");
    List<Map<String, Object>> labels = new ArrayList<>();
    for (Map<String, Object> line : lines) {
      ProductInfo p = products.get(((Number) line.get(PriceChangeLine.PRODUCT_ID.name())).longValue());
      if (p == null) {
        continue; // deleted since: nothing to put on a shelf
      }
      Map<String, Object> m = new HashMap<>();
      m.put("name", p.name());
      m.put("productNo", p.productNo());
      BigDecimal newPrice = (BigDecimal) line.get(PriceChangeLine.NEW_PRICE.name());
      ProductUnits u = loaded.units().get(p.id());
      if (u == null || u.salesUnitId() == u.priceUnitId()) {
        m.put("price", f.price(newPrice, p.currencyCode()));
        m.put("priceUnit", false);
      } else {
        m.put("price", f.price(u.priceIn(u.sales(), newPrice), p.currencyCode()) + " / " + u.sales().code());
        m.put("priceUnit", f.price(newPrice, p.currencyCode()) + " / " + u.price().code());
      }
      // the primary barcode, which the scanner and the supplier's packaging share; else the product number
      String code = p.primaryBarcode() != null ? p.primaryBarcode() : p.productNo();
      m.put("barcode", Code128.svg(code).orElse(""));
      m.put("code", p.primaryBarcode() == null ? false : p.primaryBarcode());
      m.put("from", from + " " + date);
      labels.add(m);
    }

    List<PdfPages.Detail> details = new ArrayList<>();
    details.add(new PdfPages.Detail(c.label(PriceChange.EFFECTIVE_DATE.name(),
        LabelKeys.field(CHANGE, PriceChange.EFFECTIVE_DATE.name())), date));
    String description = (String) doc.get(PriceChange.DESCRIPTION.name());
    if (description != null && !description.isBlank()) {
      details.add(new PdfPages.Detail(c.label(PriceChange.DESCRIPTION.name(),
          LabelKeys.field(CHANGE, PriceChange.DESCRIPTION.name())), description));
    }
    details.add(new PdfPages.Detail(c.label("Labels", "priceChange.print.count"), f.integer(labels.size())));

    String body = c.pages().template("pdf/price-labels.html").execute(Map.of("labels", labels));
    CompanyHeaders.Header company = c.company();
    String printed = c.label("printed", "pdf.printed") + " " + f.timestamp(c.printedAt());
    PdfPages.Page page = new PdfPages.Page(c.language(), title, company == null ? null : company.name(), details,
        title, company == null ? printed : company.name() + " · " + printed, false, body,
        company == null ? null : company.logo());
    return new Printed(title, page);
  }

  @SuppressWarnings("unchecked")
  private static List<Map<String, Object>> lines(Map<String, Object> doc) {
    return doc.get(PriceChange.LINES_REL.name()) instanceof List<?> list ? (List<Map<String, Object>>) list
        : List.of();
  }
}
