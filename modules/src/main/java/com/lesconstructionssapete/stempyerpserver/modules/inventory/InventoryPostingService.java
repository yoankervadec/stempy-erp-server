package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.Movement;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.PostedMovement;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.PostingRequest;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.PostingResult;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.ReservationWarning;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.StockWarning;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository.BalanceRow;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository.EntryCost;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository.LocationRow;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.AddReservedOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.ConsumeReservationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindCompanyPolicyOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindEntryCostOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindPostingLocationsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.LinkJournalEntryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.LockBalanceOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.WriteMovementOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.shared.Money;

/**
 * Posting stock movements (orchestrator), docs/ARCHITECTURE.md §30.4.
 * Published through InventoryApi (InventoryApiService); works in the caller's
 * UnitOfWork.
 *
 * Order of a posting:
 * <ol>
 * <li>the request's shape: dates, signs, decimals;</li>
 * <li>products, locations and the entries returns apply to, read without
 * locks; every problem so far as one ValidationFailedException;</li>
 * <li>the balances, created if missing and locked in (product, location)
 * order;</li>
 * <li>every movement costed in the request's order (Costing), the negative
 * stock policy checked: nothing is written before all of them pass;</li>
 * <li>the entries, their value entries and the balances written; a
 * movement for a reserved line (Movement.reservedFor) gives up that line's
 * reservation there, and one leaving less on hand than the orders hold is a
 * RESERVED_STOCK_TAKEN warning (§30.5).</li>
 * </ol>
 */
public class InventoryPostingService {

  static final int MAX_MOVEMENTS = 1000;
  /** DECIMAL(19,4) holds 15 integer digits. */
  static final BigDecimal MAX_QUANTITY = new BigDecimal("999999999999999");
  static final BigDecimal MAX_UNIT_COST = new BigDecimal("9999999999999");

  private final ItemsApi items;
  private final CompanyApi company;
  private final Clock clock;
  private final FindPostingLocationsOperation findLocations;
  private final FindEntryCostOperation findEntryCost;
  private final LockBalanceOperation lockBalance;
  private final WriteMovementOperation writeMovement;
  private final FindCompanyPolicyOperation findCompanyPolicy;
  private final LinkJournalEntryOperation linkJournalEntry;
  private final ConsumeReservationOperation consumeReservation;
  private final AddReservedOperation addReserved;

  public InventoryPostingService(ItemsApi items, CompanyApi company, Clock clock,
      FindPostingLocationsOperation findLocations, FindEntryCostOperation findEntryCost,
      LockBalanceOperation lockBalance, WriteMovementOperation writeMovement,
      FindCompanyPolicyOperation findCompanyPolicy, LinkJournalEntryOperation linkJournalEntry,
      ConsumeReservationOperation consumeReservation, AddReservedOperation addReserved) {
    this.items = items;
    this.company = company;
    this.clock = clock;
    this.findLocations = findLocations;
    this.findEntryCost = findEntryCost;
    this.lockBalance = lockBalance;
    this.writeMovement = writeMovement;
    this.findCompanyPolicy = findCompanyPolicy;
    this.linkJournalEntry = linkJournalEntry;
    this.consumeReservation = consumeReservation;
    this.addReserved = addReserved;
  }

  /** InventoryApi.recordJournalEntry. */
  public void recordJournalEntry(UnitOfWork uow, long companyId, Collection<Long> entryIds, long journalEntryId) {
    linkJournalEntry.execute(uow, new LinkJournalEntryOperation.Input(companyId, entryIds, journalEntryId));
  }

  /** The policy of a location: its own, else the company's setup's, else WARN. */
  static NegativeStockPolicy policy(NegativeStockPolicy own, Optional<NegativeStockPolicy> company) {
    return own != null ? own : company.orElse(NegativeStockPolicy.WARN);
  }

  private record Key(long productId, long locationId) {
  }

  private static final Comparator<Key> LOCK_ORDER =
      Comparator.comparingLong(Key::productId).thenComparingLong(Key::locationId);

  /** A movement costed, ready to write. */
  private record Costed(Movement movement, BigDecimal quantity, Costing.Result result, long balanceId) {
  }

  /** InventoryApi.post. */
  public PostingResult post(UnitOfWork uow, RequestContext rc, PostingRequest request) {
    Objects.requireNonNull(uow, "uow");
    Objects.requireNonNull(request, "request");
    long companyId = rc.companyId();
    var v = Validation.check();
    checkShape(v, request);
    List<Movement> movements = request.movements();

    Set<Long> productIds = new LinkedHashSet<>();
    Set<Long> locationIds = new LinkedHashSet<>();
    movements.forEach(m -> {
      productIds.add(m.productId());
      locationIds.add(m.locationId());
    });
    Map<Long, ProductInfo> products = items.products(uow, companyId, productIds);
    Map<Long, LocationRow> locations = findLocations.execute(uow,
        new FindPostingLocationsOperation.Input(companyId, locationIds));
    Map<Integer, EntryCost> appliesTo = new HashMap<>();
    for (int i = 0; i < movements.size(); i++) {
      Movement m = movements.get(i);
      String at = "movements[" + i + "].";
      ProductInfo product = products.get(m.productId());
      if (product == null) {
        v.add(at + "productId", "NOT_FOUND", "no product " + m.productId());
      } else if (!product.isInventory()) {
        v.add(at + "productId", "NOT_AN_INVENTORY_PRODUCT", product.productNo() + " isn't stocked",
            Validation.params("type", product.type()));
      }
      LocationRow location = locations.get(m.locationId());
      if (location == null) {
        v.add(at + "locationId", "NOT_FOUND", "no location " + m.locationId());
      } else if (!location.isEnabled()) {
        v.add(at + "locationId", "LOCATION_DISABLED", "the location is disabled");
      }
      if (m.appliesToEntryId() != null) {
        int index = i;
        checkAppliesTo(uow, v, companyId, m, at).ifPresent(e -> appliesTo.put(index, e));
      }
    }
    v.throwIfInvalid();

    int digits = company.baseCurrency(uow, companyId).getDefaultFractionDigits();
    Map<Key, BalanceRow> rows = new HashMap<>();
    Map<Key, Costing.State> states = new HashMap<>();
    TreeSet<Key> keys = new TreeSet<>(LOCK_ORDER);
    movements.forEach(m -> keys.add(new Key(m.productId(), m.locationId())));
    for (Key k : keys) {
      BalanceRow row = lockBalance.execute(uow,
          new LockBalanceOperation.Input(companyId, k.productId(), k.locationId(), rc.userId(),
              clock.instant()));
      rows.put(k, row);
      states.put(k, new Costing.State(row.onHand(), row.value(), row.averageCost()));
    }

    Optional<NegativeStockPolicy> companyPolicy = findCompanyPolicy.execute(uow, companyId);
    List<Costed> costed = new ArrayList<>();
    List<StockWarning> warnings = new ArrayList<>();
    for (int i = 0; i < movements.size(); i++) {
      Movement m = movements.get(i);
      Key k = new Key(m.productId(), m.locationId());
      Costing.State s = states.get(k);
      ProductInfo product = products.get(m.productId());
      BigDecimal quantity = m.quantity().stripTrailingZeros();
      Costing.Result r;
      if (quantity.signum() > 0) {
        r = Costing.incoming(s, quantity, incomingCost(m, s, product, appliesTo.get(i), quantity, digits), digits);
      } else {
        BigDecimal out = quantity.negate();
        BigDecimal estimate = s.averageCost() != null ? s.averageCost() : product.unitCost();
        if (estimate == null && s.onHand().compareTo(out) < 0) {
          throw noCost(product, m);
        }
        r = Costing.outgoing(s, out, estimate, digits);
        if (r.after().onHand().signum() < 0) {
          NegativeStockPolicy policy = policy(locations.get(m.locationId()).negativePolicy(), companyPolicy);
          if (policy == NegativeStockPolicy.BLOCK) {
            throw (ConflictException) new ConflictException("INSUFFICIENT_STOCK", product.productNo()
                + ": " + s.onHand().stripTrailingZeros().toPlainString() + " on hand, "
                + out.toPlainString() + " asked")
                .param("product", product.productNo()).param("location", m.locationId())
                .param("onHand", s.onHand().stripTrailingZeros().toPlainString())
                .param("quantity", out.toPlainString());
          }
          if (policy != NegativeStockPolicy.ALLOW) {
            warnings.add(new StockWarning("NEGATIVE_STOCK", i, m.productId(), m.locationId(),
                r.after().onHand().stripTrailingZeros()));
          }
        }
      }
      states.put(k, r.after());
      costed.add(new Costed(m, quantity, r, rows.get(k).id()));
    }

    Instant now = clock.instant();
    List<PostedMovement> posted = new ArrayList<>();
    // what the orders hold at each (product, location), followed as reserved lines give theirs up (§30.5)
    Map<Key, BigDecimal> reserved = new HashMap<>();
    Map<Key, BigDecimal> onHand = new HashMap<>();
    keys.forEach(k -> {
      reserved.put(k, rows.get(k).reserved());
      onHand.put(k, rows.get(k).onHand());
    });
    List<ReservationWarning> taken = new ArrayList<>();
    for (int i = 0; i < costed.size(); i++) {
      Costed c = costed.get(i);
      Movement m = c.movement();
      Costing.Result r = c.result();
      Key k = new Key(m.productId(), m.locationId());
      BigDecimal shortBefore = shortOf(reserved.get(k), onHand.get(k));
      if (m.reservedFor() != null) {
        BigDecimal given = consumeReservation.execute(uow, new ConsumeReservationOperation.Input(companyId,
            new Allocation.Key(m.reservedFor().demandType(), m.reservedFor().demandId(), m.reservedFor().lineId()),
            m.locationId(), c.quantity().negate(), now, rc.userId()));
        reserved.put(k, reserved.get(k).subtract(given));
      }
      long entryId = writeMovement.execute(uow, new WriteMovementOperation.Input(companyId, m.productId(),
          m.locationId(), m.type(), c.quantity(), request.postingDate(), request.sourceType(),
          request.sourceId(), request.sourceNo(), m.sourceLineId(), m.appliesToEntryId(), r.whileNegative(),
          r.direct(), r.adjustment(), c.balanceId(), r.after().onHand(), r.after().value(),
          r.after().averageCost(), now, rc.userId()));
      onHand.put(k, r.after().onHand());
      BigDecimal more = shortOf(reserved.get(k), onHand.get(k)).subtract(shortBefore);
      if (more.signum() > 0) {
        taken.add(new ReservationWarning("RESERVED_STOCK_TAKEN", i, m.productId(), m.locationId(),
            more.stripTrailingZeros()));
      }
      posted.add(new PostedMovement(entryId, m.productId(), m.locationId(), c.quantity(), r.direct(),
          r.adjustment(), r.whileNegative()));
    }
    for (Key k : keys) {
      BigDecimal given = rows.get(k).reserved().subtract(reserved.get(k));
      if (given.signum() != 0) {
        addReserved.execute(uow, new AddReservedOperation.Input(rows.get(k).id(), given.negate(), now));
      }
    }
    return new PostingResult(posted, warnings, taken);
  }

  /** How much of what the orders hold isn't on hand. */
  private static BigDecimal shortOf(BigDecimal reserved, BigDecimal onHand) {
    return reserved.subtract(onHand.max(BigDecimal.ZERO)).max(BigDecimal.ZERO);
  }

  /**
   * What incoming stock comes in at, rounded: its own unit cost, the cost of
   * the entry it brings back, the location's average, the product's fallback
   * (§30.7).
   */
  private static BigDecimal incomingCost(Movement m, Costing.State s, ProductInfo product, EntryCost appliesTo,
      BigDecimal quantity, int digits) {
    if (m.unitCost() != null) {
      return Costing.round(quantity.multiply(m.unitCost()), digits);
    }
    if (appliesTo != null) {
      BigDecimal out = appliesTo.quantity().negate();
      BigDecimal cost = appliesTo.cost().negate();
      // The whole entry back: exactly what it cost; part of it: its share.
      return quantity.compareTo(out) == 0 ? cost
          : Costing.round(quantity.multiply(cost).divide(out, 12, Money.ROUNDING), digits);
    }
    BigDecimal unit = s.averageCost() != null ? s.averageCost() : product.unitCost();
    if (unit == null) {
      throw noCost(product, m);
    }
    return Costing.round(quantity.multiply(unit), digits);
  }

  private static ConflictException noCost(ProductInfo product, Movement m) {
    return (ConflictException) new ConflictException("NO_COST", product.productNo()
        + " has no cost at this location: set the product's unit cost")
        .param("product", product.productNo()).param("location", m.locationId());
  }

  private Optional<EntryCost> checkAppliesTo(UnitOfWork uow, Validation v, long companyId, Movement m, String at) {
    String field = at + "appliesToEntryId";
    Optional<EntryCost> found = findEntryCost.execute(uow,
        new FindEntryCostOperation.Input(companyId, m.appliesToEntryId()));
    if (found.isEmpty()) {
      v.add(field, "NOT_FOUND", "no inventory entry " + m.appliesToEntryId());
      return Optional.empty();
    }
    EntryCost e = found.get();
    if (e.productId() != m.productId()) {
      v.add(field, "ANOTHER_PRODUCT", "the entry is of another product");
    } else if (e.quantity().signum() > 0) {
      v.add(field, "NOT_OUTGOING", "only outgoing stock can be brought back");
    } else if (m.quantity() != null && m.quantity().compareTo(e.quantity().negate()) > 0) {
      v.add(at + "quantity", "MORE_THAN_ENTRY", "more than the entry took out",
          Validation.params("quantity", e.quantity().negate().stripTrailingZeros().toPlainString()));
    } else {
      return found;
    }
    return Optional.empty();
  }

  private static void checkShape(Validation v, PostingRequest r) {
    v.required("postingDate", r.postingDate());
    v.required("sourceType", r.sourceType());
    if (r.sourceType() != null) {
      v.maxLength("sourceType", r.sourceType(), 100);
    }
    if (r.sourceNo() != null) {
      v.maxLength("sourceNo", r.sourceNo(), 50);
    }
    if (r.movements().isEmpty()) {
      v.add("movements", "REQUIRED", "at least one movement");
    } else if (r.movements().size() > MAX_MOVEMENTS) {
      v.add("movements", "TOO_MANY", "at most " + MAX_MOVEMENTS + " movements",
          Validation.params("max", MAX_MOVEMENTS));
    }
    for (int i = 0; i < r.movements().size(); i++) {
      Movement m = r.movements().get(i);
      String at = "movements[" + i + "].";
      BigDecimal q = m.quantity();
      if (q == null) {
        v.add(at + "quantity", "REQUIRED", "required");
        continue;
      }
      if (q.signum() == 0) {
        v.add(at + "quantity", "ZERO", "a movement moves something");
        continue;
      }
      v.maxScale(at + "quantity", q, 4);
      v.max(at + "quantity", q.abs(), MAX_QUANTITY);
      int sign = m.type().sign();
      if (sign != 0 && sign != q.signum()) {
        v.add(at + "quantity", sign > 0 ? "MUST_BE_POSITIVE" : "MUST_BE_NEGATIVE",
            m.type() + (sign > 0 ? " brings stock in" : " takes stock out"));
      }
      boolean incoming = q.signum() > 0;
      if (m.unitCost() != null) {
        if (!incoming) {
          v.add(at + "unitCost", "NOT_INCOMING", "outgoing stock goes out at the average cost");
        } else {
          v.min(at + "unitCost", m.unitCost(), BigDecimal.ZERO);
          v.max(at + "unitCost", m.unitCost(), MAX_UNIT_COST);
          v.maxScale(at + "unitCost", m.unitCost(), Costing.COST_SCALE);
        }
      }
      if (m.appliesToEntryId() != null && !incoming) {
        v.add(at + "appliesToEntryId", "NOT_INCOMING", "only incoming stock brings an entry back");
      }
      if (m.reservedFor() != null) {
        if (incoming) {
          v.add(at + "reservedFor", "NOT_OUTGOING", "only outgoing stock takes a reservation");
        }
        v.maxLength(at + "reservedFor.demandType", m.reservedFor().demandType(), 100);
      }
    }
  }
}
