package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Public API of the inventory module, published in the ServiceRegistry
 * (docs/ARCHITECTURE.md §30.4). Other modules move stock through it, in the
 * transaction that posts their document, as they post to the GL:
 *
 * <pre>
 * PostingResult moved = inventory.post(uow, rc, PostingRequest.of(invoiceDate, "sales.invoice", invoiceId, invoiceNo)
 *     .movement(Movement.of(EntryType.SALE, productId, locationId, new BigDecimal("-2")).sourceLine(lineId)));
 * BigDecimal cogs = moved.movements().get(0).cost().negate();
 * </pre>
 *
 * <ul>
 * <li>Quantities in the product's base unit, signed: incoming above zero,
 * outgoing below, as the entry type says. At most 4 decimals.</li>
 * <li>Costs in the company's base currency. Outgoing stock goes out at the
 * location's average cost; incoming stock comes in at the movement's unit
 * cost, else the cost of the entry it applies to (a return), else the
 * location's average, else the product's fallback cost (§30.7).</li>
 * <li>Only live INVENTORY products of the company, at enabled live
 * locations of the company.</li>
 * <li>Negative stock follows the location's policy, else the company's
 * (its inventory setup; WARN without one): BLOCK is 409 INSUFFICIENT_STOCK,
 * WARN a warning in the result, ALLOW nothing.</li>
 * <li>No GL entry is posted: the caller posts its own with the costs
 * returned (§30.9), then names it with {@link #recordJournalEntry}.</li>
 * <li>No permission is checked: the calling module checked its own. Entries
 * are recorded as created by {@code rc.userId()}.</li>
 * </ul>
 */
public interface InventoryApi {

  /**
   * Validates and writes the movements in {@code uow}: they commit or roll
   * back with the caller's document. The balances involved are locked in
   * (product, location) order until the commit, so two postings sharing
   * products wait for each other instead of deadlocking.
   *
   * @throws com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException
   *         every problem with the request, as {@code movements[i].field}
   * @throws com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException
   *         INSUFFICIENT_STOCK (params product, location, onHand, quantity) at
   *         a location that blocks negative stock; NO_COST (params product,
   *         location) when outgoing stock has neither an average nor a
   *         fallback cost
   */
  PostingResult post(UnitOfWork uow, RequestContext rc, PostingRequest request);

  /**
   * Sets what a document's lines want held (§30.5): every line that should
   * hold stock, with the quantity it still wants at its location (base unit;
   * 0, or a line left out, wants nothing). Nothing is reserved here: the
   * allocation job ({@code inventory.reservations.allocate}, every minute)
   * decides what each line holds, oldest order first, from the stock nobody
   * holds. A new line, or one whose product, location or quantity changed,
   * is PENDING until then; see {@link #demandLines}. A line wanting less, or
   * gone, keeps what it held until the job's run.
   *
   * <p>The caller holds its own document's lock, so two calls for one demand
   * don't interleave. Call it again after posting part of a line, with what
   * it still wants. No permission is checked.
   *
   * <pre>
   * inventory.demand(uow, rc, DemandRequest.of("sales.order", orderId, orderNo, orderCreatedAt)
   *     .line(Want.of(lineId, productId, locationId, new BigDecimal("12"))));
   * </pre>
   *
   * @throws com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException
   *         {@code demandType} REQUIRED; {@code demandNo} TOO_LONG;
   *         {@code orderedAt} REQUIRED; {@code lines} TOO_MANY;
   *         {@code lines[i].lineId} DUPLICATE_LINE; {@code lines[i].quantity}
   *         REQUIRED, TOO_SMALL (below zero), at most 4 decimals;
   *         {@code lines[i].productId} NOT_FOUND, NOT_AN_INVENTORY_PRODUCT;
   *         {@code lines[i].locationId} NOT_FOUND, LOCATION_DISABLED (a new
   *         or changed line)
   */
  void demand(UnitOfWork uow, RequestContext rc, DemandRequest request);

  /**
   * The document wants nothing more: deleted, cancelled or closed. What its
   * lines hold is freed at the allocation job's next run.
   */
  void release(UnitOfWork uow, RequestContext rc, String demandType, long demandId);

  /** What each line of the document wants and holds now, by line id; read without locks. */
  List<LineDemand> demandLines(UnitOfWork uow, long companyId, String demandType, long demandId);

  /**
   * The GL entry that carries the value of these entries (from
   * {@link PostedMovement#entryId()}), in the caller's transaction: what
   * reconciles the ledger to the GL.
   */
  void recordJournalEntry(UnitOfWork uow, long companyId, Collection<Long> entryIds, long journalEntryId);

  /**
   * What each product has at each site, and when more can be there if that
   * isn't enough (§30.5, §30.6), read without locks: a POS cart, a product's
   * page. A site's stock is the sum over its enabled sellable locations;
   * {@code available} is on hand less reserved, below zero when stock was
   * sold below zero. The ETA is computed for the asked quantity at the
   * request's work date. No permission is checked.
   *
   * <pre>
   * Availability a = inventory.availability(uow, rc, AvailabilityRequest.at(storeId)
   *     .product(drillId, new BigDecimal("2")).product(bitsId, BigDecimal.ONE));
   * </pre>
   *
   * @throws com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException
   *         {@code products} REQUIRED or TOO_MANY; {@code products[i].productId}
   *         NOT_FOUND, NOT_AN_INVENTORY_PRODUCT, DUPLICATE_PRODUCT;
   *         {@code products[i].quantity} as a movement's; {@code siteId}
   *         NOT_FOUND
   */
  Availability availability(UnitOfWork uow, RequestContext rc, AvailabilityRequest request);

  /**
   * The company's live sites among {@code siteIds}, enabled or not, by id; an
   * unknown or deleted one is absent. Staff (a store employees work at) and
   * devices (a workstation's store) check that a site is a store; the POS
   * sign-in names the store.
   */
  Map<Long, SiteInfo> sites(UnitOfWork uow, long companyId, Collection<Long> siteIds);

  /**
   * A site as other modules see it (§30.3).
   *
   * @param kind      the SiteKind's name, for messages
   * @param isStore   kind STORE: sells to customers, a POS store
   * @param defaultLocationId where its stock is taken from when nothing else says; null: none set
   * @param provinceCode      its address's province (ISO 3166-2 without the country: QC); null: none
   * @param countryCode       its address's country (CA)
   */
  record SiteInfo(long id, String code, String name, String kind, boolean isStore, boolean isEnabled,
      Long defaultLocationId, String provinceCode, String countryCode) {

    /** Where a sale made here is supplied, as the tax rules name it ("CA-QC"); null outside Canada or without a province. */
    public String placeOfSupply() {
      return "CA".equals(countryCode) && provinceCode != null ? "CA-" + provinceCode : null;
    }
  }

  /**
   * The company's live locations among {@code locationIds}, enabled or not, by
   * id; an unknown or deleted one is absent. Sales checks the location an
   * invoice's stock leaves from (§30.8).
   */
  Map<Long, LocationInfo> locations(UnitOfWork uow, long companyId, Collection<Long> locationIds);

  /**
   * A location as other modules see it (§30.3).
   *
   * @param purpose    the LocationPurpose's name (STOCK, DISPLAY, DEFECTIVE, ...)
   * @param isSellable counts in its site's availability: stock may be sold from it
   */
  record LocationInfo(long id, String code, long siteId, String purpose, boolean isSellable, boolean isEnabled) {
  }

  /**
   * Where the site's stock may be sold from: its enabled, sellable
   * locations, by code. The till picks a customer order line's source among
   * its store's (§33.15 step 9g).
   */
  List<SellableLocation> sellableLocations(UnitOfWork uow, long companyId, long siteId);

  /** A location stock may be sold from. */
  record SellableLocation(long id, String code, String name) {
  }

  /**
   * The accounts stock of each product category posts to (§30.9): the
   * category's in the inventory setup, else the setup's. Every category asked
   * is in the answer; an account is null where neither sets one (or there is
   * no setup), which the caller reports as INVENTORY_SETUP_INCOMPLETE.
   */
  Map<Long, StockAccounts> stockAccounts(UnitOfWork uow, long companyId, Collection<Long> productCategoryIds);

  /** @param cogsAccountId cost of goods sold */
  record StockAccounts(Long inventoryAccountId, Long cogsAccountId) {
  }

  /** What a movement is; its sign follows from it, except for a count. */
  enum EntryType {
    /** Opening balance: incoming, at the cost given. */
    OPENING(1),
    POSITIVE_ADJ(1),
    NEGATIVE_ADJ(-1),
    /** A physical count's difference: either sign. */
    COUNT(0),
    SALE(-1),
    SALE_RETURN(1),
    TRANSFER_OUT(-1),
    TRANSFER_IN(1);

    private final int sign;

    EntryType(int sign) {
      this.sign = sign;
    }

    /** 1 incoming, -1 outgoing, 0 either. */
    public int sign() {
      return sign;
    }
  }

  // ---- request ----

  /**
   * @param sourceType the posting module's document type, e.g.
   *                   "inventory.journal", "sales.invoice"
   * @param sourceId   the source document's id
   * @param sourceNo   the source document's number, shown in the ledger
   */
  record PostingRequest(LocalDate postingDate, String sourceType, Long sourceId, String sourceNo,
      List<Movement> movements) {

    public PostingRequest {
      movements = List.copyOf(Objects.requireNonNull(movements, "movements"));
    }

    public static PostingRequest of(LocalDate postingDate, String sourceType, Long sourceId, String sourceNo) {
      return new PostingRequest(postingDate, sourceType, sourceId, sourceNo, List.of());
    }

    public PostingRequest movement(Movement movement) {
      List<Movement> more = new ArrayList<>(movements);
      more.add(Objects.requireNonNull(movement, "movement"));
      return new PostingRequest(postingDate, sourceType, sourceId, sourceNo, more);
    }
  }

  /**
   * One movement of a product at a location.
   *
   * @param quantity         signed, base unit
   * @param unitCost         incoming only, base currency, at most 6 decimals:
   *                         null for the cost of {@code appliesToEntryId}, or
   *                         the location's average, or the product's fallback
   * @param appliesToEntryId a return: the outgoing entry (same product) it
   *                         brings back, whose unit cost it reuses
   * @param sourceLineId     the source document's line, if it has lines
   * @param reservedFor      outgoing only: the demand line whose reservation
   *                         at this location it takes (§30.5). That
   *                         reservation gives up what the movement took, at
   *                         most what it holds
   */
  record Movement(EntryType type, long productId, long locationId, BigDecimal quantity, BigDecimal unitCost,
      Long appliesToEntryId, Long sourceLineId, DemandLine reservedFor) {

    public Movement {
      Objects.requireNonNull(type, "type");
    }

    public Movement(EntryType type, long productId, long locationId, BigDecimal quantity, BigDecimal unitCost,
        Long appliesToEntryId, Long sourceLineId) {
      this(type, productId, locationId, quantity, unitCost, appliesToEntryId, sourceLineId, null);
    }

    public static Movement of(EntryType type, long productId, long locationId, BigDecimal quantity) {
      return new Movement(type, productId, locationId, quantity, null, null, null, null);
    }

    public Movement unitCost(BigDecimal cost) {
      return new Movement(type, productId, locationId, quantity, cost, appliesToEntryId, sourceLineId, reservedFor);
    }

    public Movement appliesTo(Long entryId) {
      return new Movement(type, productId, locationId, quantity, unitCost, entryId, sourceLineId, reservedFor);
    }

    public Movement sourceLine(Long lineId) {
      return new Movement(type, productId, locationId, quantity, unitCost, appliesToEntryId, lineId, reservedFor);
    }

    public Movement reservedFor(String demandType, long demandId, long lineId) {
      return new Movement(type, productId, locationId, quantity, unitCost, appliesToEntryId, sourceLineId,
          new DemandLine(demandType, demandId, lineId));
    }
  }

  /** A line of a document that reserves stock (§30.5): sales.order, later transfer lines. */
  record DemandLine(String demandType, long demandId, long lineId) {

    public DemandLine {
      Objects.requireNonNull(demandType, "demandType");
    }
  }

  // ---- result ----

  /**
   * @param movements           one per requested movement, in the request's order
   * @param warnings            what the caller should tell the user: stock
   *                            that went below zero at a location that warns
   * @param reservationWarnings stock that orders held, taken by the posting:
   *                            the allocation job's next run cuts the newest
   *                            orders there (§30.5)
   */
  record PostingResult(List<PostedMovement> movements, List<StockWarning> warnings,
      List<ReservationWarning> reservationWarnings) {

    public PostingResult {
      movements = List.copyOf(movements);
      warnings = List.copyOf(warnings);
      reservationWarnings = List.copyOf(reservationWarnings);
    }

    public PostingResult(List<PostedMovement> movements, List<StockWarning> warnings) {
      this(movements, warnings, List.of());
    }
  }

  /**
   * @param cost          what the location's value changed by, signed and
   *                      rounded: below zero for outgoing stock (its cost of
   *                      goods sold, negated)
   * @param adjustment    signed, zero unless this incoming stock filled stock
   *                      sold below zero at another cost: the difference,
   *                      for the cost of goods sold
   * @param whileNegative the movement took stock below zero, costed in part
   *                      at an estimate
   */
  record PostedMovement(long entryId, long productId, long locationId, BigDecimal quantity, BigDecimal cost,
      BigDecimal adjustment, boolean whileNegative) {
  }

  /**
   * Stock went below zero (code NEGATIVE_STOCK).
   *
   * @param index  the movement, in the request's order
   * @param onHand what is left at the location, below zero
   */
  record StockWarning(String code, int index, long productId, long locationId, BigDecimal onHand) {
  }

  /**
   * The movement left less on hand than the orders there hold (code
   * RESERVED_STOCK_TAKEN): it took stock they held.
   *
   * @param index    the movement, in the request's order
   * @param quantity what it took of their stock, base unit
   */
  record ReservationWarning(String code, int index, long productId, long locationId, BigDecimal quantity) {
  }

  // ---- availability ----

  /**
   * @param siteId   one site; null: every enabled site of the company
   * @param products each product once, with the quantity wanted (above zero,
   *                 base unit, at most 4 decimals)
   */
  record AvailabilityRequest(Long siteId, List<Ask> products) {

    public AvailabilityRequest {
      products = List.copyOf(Objects.requireNonNull(products, "products"));
    }

    /** @param siteId null: every enabled site */
    public static AvailabilityRequest at(Long siteId) {
      return new AvailabilityRequest(siteId, List.of());
    }

    public AvailabilityRequest product(long productId, BigDecimal quantity) {
      List<Ask> more = new ArrayList<>(products);
      more.add(new Ask(productId, quantity));
      return new AvailabilityRequest(siteId, more);
    }
  }

  record Ask(long productId, BigDecimal quantity) {
  }

  /**
   * @param workDate the date the ETAs start from
   * @param rows     per product in the request's order, then per site by
   *                 code
   */
  record Availability(LocalDate workDate, List<SiteAvailability> rows) {

    public Availability {
      rows = List.copyOf(rows);
    }
  }

  /**
   * One product at one site. Quantities in the product's base unit.
   *
   * @param quantity    what was asked
   * @param incoming    on its way to the site: zero until transfers and
   *                    purchasing exist (§30.11 step 7)
   * @param isAvailable available covers the quantity
   * @param eta         when the quantity can be at the site; null when it is
   *                    available, or when nothing says
   */
  record SiteAvailability(long productId, String productNo, long siteId, String siteCode, BigDecimal quantity,
      BigDecimal onHand, BigDecimal reserved, BigDecimal available, BigDecimal incoming, boolean isAvailable,
      Eta eta) {
  }

  /**
   * @param source       what the date comes from
   * @param fromSiteId   a TRANSFER: the site the stock comes from
   * @param fromSiteCode its code
   */
  record Eta(LocalDate date, EtaSource source, Long fromSiteId, String fromSiteCode) {
  }

  /** Where an ETA comes from (§30.6), best first. */
  enum EtaSource {
    /** A dated incoming supply: a purchase order, a transfer in transit (not yet built). */
    SUPPLY,
    /** Brought from another site: the trip, after that site's own ETA if it is short too. */
    TRANSFER,
    /** The expected restock date the user entered for the site. */
    MANUAL,
    /** Bought: the work date plus the site's purchase lead time. */
    LEAD_TIME
  }

  // ---- reservations ----

  /**
   * @param demandType the reserving module's document type (sales.order, ...)
   * @param demandNo   its number, shown on the demand lines; null: none yet
   * @param orderedAt  when the document was ordered: the oldest is served first
   * @param lines      the lines that should hold stock, each once
   */
  record DemandRequest(String demandType, long demandId, String demandNo, Instant orderedAt, List<Want> lines) {

    public DemandRequest {
      lines = List.copyOf(Objects.requireNonNull(lines, "lines"));
    }

    public static DemandRequest of(String demandType, long demandId, String demandNo, Instant orderedAt) {
      return new DemandRequest(demandType, demandId, demandNo, orderedAt, List.of());
    }

    public DemandRequest line(Want line) {
      List<Want> more = new ArrayList<>(lines);
      more.add(Objects.requireNonNull(line, "line"));
      return new DemandRequest(demandType, demandId, demandNo, orderedAt, more);
    }
  }

  /** @param quantity what the line still wants held, base unit, 0 or more */
  record Want(long lineId, long productId, long locationId, BigDecimal quantity) {

    public static Want of(long lineId, long productId, long locationId, BigDecimal quantity) {
      return new Want(lineId, productId, locationId, quantity);
    }
  }

  /**
   * @param quantity  what it wants
   * @param reserved  what it holds now
   * @param backorder what it wants and doesn't hold: quantity less reserved, never below zero
   * @param status    PENDING until the allocation job decides for it, then
   *                  RESERVED or BACKORDERED
   */
  record LineDemand(long lineId, long productId, long locationId, BigDecimal quantity, BigDecimal reserved,
      BigDecimal backorder, DemandStatus status) {

    /** All it wants is reserved: none on backorder (§33.15 step 9e: a customer order's line is ready). */
    public boolean fullyReserved() {
      return status == DemandStatus.RESERVED && backorder.signum() == 0;
    }
  }
}
