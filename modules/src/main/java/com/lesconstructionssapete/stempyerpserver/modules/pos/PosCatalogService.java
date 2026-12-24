package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CatalogBarcode;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CatalogCategory;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CatalogChanges;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CatalogPosition;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CatalogProduct;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CatalogRow;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CatalogUnit;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductUnits;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi.Price;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * ORCHESTRATOR of the register catalog (docs/ARCHITECTURE.md §33.17): the
 * company's products with today's price, their barcodes and their
 * categories, for the till to show a scanned line at once and a product list
 * to browse. GET /pos/catalog?cursor= gives what changed since the cursor,
 * deleted and disabled rows included, a page at a time; the till asks again
 * with the cursor it got until "complete", then from time to time.
 *
 * The prices are for display: the cart prices its lines itself. A price
 * change taking effect writes the product (ItemsApi.setCurrentPrice), which
 * is what brings the product in the next page.
 *
 * The cursor is opaque to the till: a position (changed at, id) in each of
 * the three lists. Once a list is read to its end, its position goes back to
 * the start of its last second, and to OVERLAP before now at the latest, so
 * a row written by a transaction that committed after a later one is still
 * seen: the till gets some rows twice and keeps the last.
 */
public class PosCatalogService {

  static final int PAGE = 1000;
  static final Duration OVERLAP = Duration.ofSeconds(60);
  private static final String PREFIX = "c2";
  /** The cursors given before prices and categories were in the catalog: they start again from the beginning. */
  private static final String FORMER_PREFIX = "c1";

  private final UnitOfWorkFactory uowFactory;
  private final TillService tills;
  private final ItemsApi items;
  private final PricingApi pricing;
  private final CompanyApi company;
  private final Clock clock;

  public PosCatalogService(UnitOfWorkFactory uowFactory, TillService tills, ItemsApi items, PricingApi pricing,
      CompanyApi company, Clock clock) {
    this.uowFactory = uowFactory;
    this.tills = tills;
    this.items = items;
    this.pricing = pricing;
    this.company = company;
    this.clock = clock;
  }

  /** A page: what changed, the cursor to ask from next, and whether every list was read to its end. */
  public record CatalogPage(List<ProductView> products, List<CatalogBarcode> barcodes,
      List<CatalogCategory> categories, String cursor, boolean complete) {
  }

  /**
   * A product as ItemsApi.CatalogProduct describes it, with its price.
   *
   * @param type      INVENTORY, NON_INVENTORY or SERVICE
   * @param unitPrice today's price of one of salesUnitId, before taxes, as a
   *                  new cart line takes it (its listPrice); null for a
   *                  deleted product, or one priced in another currency than
   *                  the carts'
   */
  public record ProductView(long id, String productNo, String name, String type, long productCategoryId,
      long unitOfMeasureId, String unitCode, long salesUnitId, BigDecimal unitPrice, List<CatalogUnit> units,
      String taxCategoryCode, boolean isEnabled, boolean isDeleted, Instant changedAt) {
  }

  record Cursor(CatalogPosition products, CatalogPosition barcodes, CatalogPosition categories) {

    private static final CatalogPosition FIRST = new CatalogPosition(Instant.EPOCH, 0);
    static final Cursor START = new Cursor(FIRST, FIRST, FIRST);

    String encode() {
      return PREFIX + text(products) + text(barcodes) + text(categories);
    }

    private static String text(CatalogPosition p) {
      return "." + p.changedAt().getEpochSecond() + "." + p.id();
    }

    /** 422 cursor: INVALID_VALUE for anything this service didn't give. */
    static Cursor decode(String text) {
      if (text == null || text.isBlank()) {
        return START;
      }
      String[] parts = text.strip().split("\\.");
      try {
        if (parts.length == 7 && PREFIX.equals(parts[0])) {
          return new Cursor(position(parts, 1), position(parts, 3), position(parts, 5));
        }
        if (parts.length == 5 && FORMER_PREFIX.equals(parts[0])) {
          position(parts, 1);
          position(parts, 3);
          return START;
        }
      } catch (NumberFormatException | DateTimeException e) {
        // refused below
      }
      throw invalid();
    }

    private static CatalogPosition position(String[] parts, int at) {
      long id = Long.parseLong(parts[at + 1]);
      if (id < 0) {
        throw invalid();
      }
      return new CatalogPosition(Instant.ofEpochSecond(Long.parseLong(parts[at])), id);
    }

    private static ValidationFailedException invalid() {
      return ValidationFailedException.field("cursor", "INVALID_VALUE", "is not a cursor this server gave");
    }
  }

  /** GET /pos/catalog?cursor=: a POS session's (403 POS_SESSION_REQUIRED otherwise). */
  public CatalogPage page(RequestContext rc, String cursorText) {
    tills.employee(rc);
    Cursor from = Cursor.decode(cursorText);
    Instant safe = clock.instant().minus(OVERLAP);
    return uowFactory.executeReadOnly(uow -> {
      CatalogChanges changes = items.catalogChanges(uow, rc.companyId(), from.products(), from.barcodes(),
          from.categories(), PAGE);
      Cursor next = new Cursor(next(from.products(), changes.products(), safe),
          next(from.barcodes(), changes.barcodes(), safe), next(from.categories(), changes.categories(), safe));
      return new CatalogPage(priced(uow, rc, changes.products()), changes.barcodes(), changes.categories(),
          next.encode(),
          isEnd(changes.products()) && isEnd(changes.barcodes()) && isEnd(changes.categories()));
    });
  }

  private static boolean isEnd(List<? extends CatalogRow> rows) {
    return rows.size() < PAGE;
  }

  /** Where the list goes on: after its last row; read to its end, from that second again, or OVERLAP ago if later. */
  private static CatalogPosition next(CatalogPosition from, List<? extends CatalogRow> rows, Instant safe) {
    CatalogPosition last = rows.isEmpty() ? from
        : new CatalogPosition(rows.getLast().changedAt(), rows.getLast().id());
    if (isEnd(rows)) {
      last = new CatalogPosition(last.changedAt().isAfter(safe) ? safe : last.changedAt(), 0);
    }
    // whole seconds: the columns are DATETIME
    return new CatalogPosition(Instant.ofEpochSecond(last.changedAt().getEpochSecond()), last.id());
  }

  /** The products with the price a new cart line would take today (CartCalculationService: the same reads). */
  private List<ProductView> priced(UnitOfWork uow, RequestContext rc, List<CatalogProduct> products) {
    if (products.isEmpty()) {
      return List.of();
    }
    List<Long> ids = products.stream().filter(p -> !p.isDeleted()).map(CatalogProduct::id).toList();
    Map<Long, ProductUnits> units = ids.isEmpty() ? Map.of() : items.units(uow, rc.companyId(), ids);
    Map<Long, Price> prices = pricing.prices(uow, rc.companyId(), ids, rc.today());
    Long currencyId = company.baseCurrencyId(uow, rc.companyId()).orElse(null);
    return products.stream().map(p -> {
      BigDecimal unitPrice = null;
      ProductUnits u = units.get(p.id());
      if (u != null && currencyId != null && currencyId == p.currencyId()) {
        Price dated = prices.get(p.id());
        unitPrice = u.priceIn(u.sales(), dated != null ? dated.unitPrice() : p.unitAmount());
      }
      return new ProductView(p.id(), p.productNo(), p.name(), String.valueOf(p.type()), p.productCategoryId(), p.unitOfMeasureId(),
          p.unitCode(), p.salesUnitId(), unitPrice, p.units(), p.taxCategoryCode(), p.isEnabled(), p.isDeleted(),
          p.changedAt());
    }).toList();
  }
}
