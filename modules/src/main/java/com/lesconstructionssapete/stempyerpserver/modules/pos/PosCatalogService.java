package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CatalogBarcode;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CatalogChanges;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.CatalogProduct;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * ORCHESTRATOR of the register catalog (docs/ARCHITECTURE.md §33.17): the
 * company's products and barcodes, without prices, for the till to show a
 * scanned line at once. GET /pos/catalog?cursor= gives what changed since
 * the cursor, deleted and disabled rows included, a page at a time; the
 * till asks again with the cursor it got until "complete", then from time
 * to time.
 *
 * The cursor is opaque to the till: a position (changed at, id) in each of
 * the two lists. Once a list is read to its end, its position goes back to
 * the start of its last second, and to OVERLAP before now at the latest, so
 * a row written by a transaction that committed after a later one is still
 * seen: the till gets some rows twice and keeps the last.
 */
public class PosCatalogService {

  static final int PAGE = 1000;
  static final Duration OVERLAP = Duration.ofSeconds(60);
  private static final String PREFIX = "c1";

  private final UnitOfWorkFactory uowFactory;
  private final TillService tills;
  private final ItemsApi items;
  private final Clock clock;

  public PosCatalogService(UnitOfWorkFactory uowFactory, TillService tills, ItemsApi items, Clock clock) {
    this.uowFactory = uowFactory;
    this.tills = tills;
    this.items = items;
    this.clock = clock;
  }

  /** A page: what changed, the cursor to ask from next, and whether both lists were read to their end. */
  public record CatalogPage(List<CatalogProduct> products, List<CatalogBarcode> barcodes, String cursor,
      boolean complete) {
  }

  record Cursor(Instant productsAt, long productsId, Instant barcodesAt, long barcodesId) {

    static final Cursor START = new Cursor(Instant.EPOCH, 0, Instant.EPOCH, 0);

    String encode() {
      return PREFIX + "." + productsAt.getEpochSecond() + "." + productsId + "." + barcodesAt.getEpochSecond()
          + "." + barcodesId;
    }

    /** 422 cursor: INVALID_VALUE for anything this service didn't give. */
    static Cursor decode(String text) {
      if (text == null || text.isBlank()) {
        return START;
      }
      String[] parts = text.strip().split("\\.");
      try {
        if (parts.length == 5 && PREFIX.equals(parts[0])) {
          Cursor c = new Cursor(Instant.ofEpochSecond(Long.parseLong(parts[1])), Long.parseLong(parts[2]),
              Instant.ofEpochSecond(Long.parseLong(parts[3])), Long.parseLong(parts[4]));
          if (c.productsId >= 0 && c.barcodesId >= 0) {
            return c;
          }
        }
      } catch (NumberFormatException | java.time.DateTimeException e) {
        // refused below
      }
      throw ValidationFailedException.field("cursor", "INVALID_VALUE", "is not a cursor this server gave");
    }
  }

  /** GET /pos/catalog?cursor=: a POS session's (403 POS_SESSION_REQUIRED otherwise). */
  public CatalogPage page(RequestContext rc, String cursorText) {
    tills.employee(rc);
    Cursor from = Cursor.decode(cursorText);
    Instant safe = clock.instant().minus(OVERLAP);
    CatalogChanges changes = uowFactory.executeReadOnly(uow -> items.catalogChanges(uow, rc.companyId(),
        from.productsAt(), from.productsId(), from.barcodesAt(), from.barcodesId(), PAGE));
    List<CatalogProduct> products = changes.products();
    List<CatalogBarcode> barcodes = changes.barcodes();
    boolean productsDone = products.size() < PAGE;
    boolean barcodesDone = barcodes.size() < PAGE;
    Instant productsAt = from.productsAt();
    long productsId = from.productsId();
    if (!products.isEmpty()) {
      CatalogProduct last = products.get(products.size() - 1);
      productsAt = last.changedAt();
      productsId = last.id();
    }
    if (productsDone) { // read to its end: from its last second again, or OVERLAP ago if that is later
      productsAt = productsAt.isAfter(safe) ? safe : productsAt;
      productsId = 0;
    }
    Instant barcodesAt = from.barcodesAt();
    long barcodesId = from.barcodesId();
    if (!barcodes.isEmpty()) {
      CatalogBarcode last = barcodes.get(barcodes.size() - 1);
      barcodesAt = last.changedAt();
      barcodesId = last.id();
    }
    if (barcodesDone) { // read to its end: from its last second again, or OVERLAP ago if that is later
      barcodesAt = barcodesAt.isAfter(safe) ? safe : barcodesAt;
      barcodesId = 0;
    }
    // whole seconds: the columns are DATETIME
    Cursor next = new Cursor(seconds(productsAt), productsId, seconds(barcodesAt), barcodesId);
    return new CatalogPage(products, barcodes, next.encode(), productsDone && barcodesDone);
  }

  private static Instant seconds(Instant at) {
    return Instant.ofEpochSecond(at.getEpochSecond());
  }
}
