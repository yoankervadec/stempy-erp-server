package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.Allocation.Key;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.DemandRequest;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.LineDemand;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.Want;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository.BalanceRow;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.LedgerRepository.LocationRow;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationRepository.DemandRow;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationRepository.LockedDemand;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationRepository.ReservationRow;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.ReservationRepository.StockKey;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindDemandLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindDemandOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindPostingLocationsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.FindStockKeysOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.LoadAllocationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.LockBalanceOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.WriteAllocationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.WriteDemandOperation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.JobContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Demand and reservations (orchestrator), docs/ARCHITECTURE.md §30.5.
 * Published through InventoryApi (InventoryApiService).
 *
 * Documents say what their lines want ({@link #demand}, in the caller's
 * UnitOfWork); the allocation job ({@link #allocate}, every minute, one run
 * at a time across instances) decides what they hold, one (product,
 * location) per transaction, under its balance's lock. A posting for a
 * reserved line gives up its reservation under the same lock
 * (InventoryPostingService). The job locks the demand lines with SKIP
 * LOCKED, so it never waits for a document being saved: such a line is
 * decided at the next run.
 */
public class ReservationService {

  public static final String ALLOCATE_JOB = "inventory.reservations.allocate";
  static final int MAX_LINES = InventoryPostingService.MAX_MOVEMENTS;

  private final UnitOfWorkFactory uowFactory;
  private final ItemsApi items;
  private final Clock clock;
  private final FindPostingLocationsOperation findLocations;
  private final FindDemandOperation findDemand;
  private final WriteDemandOperation writeDemand;
  private final FindDemandLinesOperation findLines;
  private final FindStockKeysOperation findStockKeys;
  private final LockBalanceOperation lockBalance;
  private final LoadAllocationOperation loadAllocation;
  private final WriteAllocationOperation writeAllocation;

  public ReservationService(UnitOfWorkFactory uowFactory, ItemsApi items, Clock clock,
      FindPostingLocationsOperation findLocations, FindDemandOperation findDemand, WriteDemandOperation writeDemand,
      FindDemandLinesOperation findLines, FindStockKeysOperation findStockKeys, LockBalanceOperation lockBalance,
      LoadAllocationOperation loadAllocation, WriteAllocationOperation writeAllocation) {
    this.uowFactory = uowFactory;
    this.items = items;
    this.clock = clock;
    this.findLocations = findLocations;
    this.findDemand = findDemand;
    this.writeDemand = writeDemand;
    this.findLines = findLines;
    this.findStockKeys = findStockKeys;
    this.lockBalance = lockBalance;
    this.loadAllocation = loadAllocation;
    this.writeAllocation = writeAllocation;
  }

  // ---- the documents' side ----

  /** InventoryApi.demand. */
  public void demand(UnitOfWork uow, RequestContext rc, DemandRequest request) {
    Objects.requireNonNull(request, "request");
    long companyId = rc.companyId();
    var v = Validation.check();
    checkShape(v, request);
    List<Want> lines = request.lines().stream().filter(l -> l.quantity().signum() > 0).toList();

    Set<Long> productIds = new LinkedHashSet<>();
    Set<Long> locationIds = new LinkedHashSet<>();
    lines.forEach(l -> {
      productIds.add(l.productId());
      locationIds.add(l.locationId());
    });
    Map<Long, ProductInfo> products = productIds.isEmpty() ? Map.of() : items.products(uow, companyId, productIds);
    Map<Long, LocationRow> locations = findLocations.execute(uow,
        new FindPostingLocationsOperation.Input(companyId, locationIds));
    var find = new FindDemandOperation.Input(companyId, request.demandType(), request.demandId());
    Map<Long, DemandRow> mine = byLine(findDemand.execute(uow, find));
    Map<Long, DemandRow> existing = existing(mine, find);
    for (int i = 0; i < request.lines().size(); i++) {
      Want l = request.lines().get(i);
      if (l.quantity().signum() == 0) {
        continue;
      }
      String at = "lines[" + i + "].";
      ProductInfo product = products.get(l.productId());
      if (product == null) {
        v.add(at + "productId", "NOT_FOUND", "no product " + l.productId());
      } else if (!product.isInventory()) {
        v.add(at + "productId", "NOT_AN_INVENTORY_PRODUCT", product.productNo() + " isn't stocked",
            Validation.params("type", product.type()));
      }
      LocationRow location = locations.get(l.locationId());
      if (location == null) {
        v.add(at + "locationId", "NOT_FOUND", "no location " + l.locationId());
      } else if (!location.isEnabled() && changed(existing.get(l.lineId()), l)) {
        // a disabled location takes no new demand; a line already there may stay as it is or go
        v.add(at + "locationId", "LOCATION_DISABLED", "the location is disabled");
      }
    }
    v.throwIfInvalid();

    List<WriteDemandOperation.Line> write = new ArrayList<>();
    Set<Long> kept = new HashSet<>();
    for (Want l : lines) {
      DemandRow row = existing.get(l.lineId());
      if (row != null) {
        kept.add(l.lineId());
        // unchanged, as this transaction sees it: a row only others' view has may be one it deleted
        if (mine.containsKey(l.lineId()) && !changed(row, l) && Objects.equals(row.demandNo(), request.demandNo())
            && row.orderedAt().equals(request.orderedAt())) {
          continue;
        }
      }
      write.add(new WriteDemandOperation.Line(row == null ? null : row.id(), l.lineId(), l.productId(),
          l.locationId(), l.quantity(), changed(row, l)));
    }
    List<Long> deleted = existing.values().stream().filter(r -> !kept.contains(r.lineId())).map(DemandRow::id)
        .toList();
    if (!write.isEmpty() || !deleted.isEmpty()) {
      writeDemand.execute(uow, new WriteDemandOperation.Input(companyId, request.demandType(), request.demandId(),
          request.demandNo(), request.orderedAt(), write, deleted, clock.instant(), rc.userId()));
    }
  }

  /** InventoryApi.release. */
  public void release(UnitOfWork uow, RequestContext rc, String demandType, long demandId) {
    demand(uow, rc, DemandRequest.of(demandType, demandId, null, Instant.EPOCH));
  }

  /** InventoryApi.demandLines. */
  public List<LineDemand> demandLines(UnitOfWork uow, long companyId, String demandType, long demandId) {
    return findLines.execute(uow, new FindDemandLinesOperation.Input(companyId, demandType, demandId)).stream()
        .map(r -> new LineDemand(r.lineId(), r.productId(), r.locationId(), plain(r.quantity()),
            plain(r.reserved()), plain(r.quantity().subtract(r.reserved()).max(BigDecimal.ZERO)), r.status()))
        .toList();
  }

  /**
   * The demand's rows by line: this transaction's view ({@code mine}, which
   * has what it wrote), and what others committed after its snapshot was
   * taken (the caller holds its document's lock, so nobody else changes them
   * now). A row only the committed view has may also be one this
   * transaction deleted: WriteDemandOperation inserts it again if so.
   */
  private Map<Long, DemandRow> existing(Map<Long, DemandRow> mine, FindDemandOperation.Input find) {
    Map<Long, DemandRow> out = byLine(uowFactory.autonomous().executeReadOnly(own -> findDemand.execute(own, find)));
    out.putAll(mine);
    return out;
  }

  private static Map<Long, DemandRow> byLine(List<DemandRow> rows) {
    Map<Long, DemandRow> out = new LinkedHashMap<>();
    rows.forEach(r -> out.put(r.lineId(), r));
    return out;
  }

  /** Whether the job is to decide for the line again: new, or wanting something else. */
  private static boolean changed(DemandRow row, Want l) {
    return row == null || row.productId() != l.productId() || row.locationId() != l.locationId()
        || row.quantity().compareTo(l.quantity()) != 0;
  }

  // ---- the allocation job ----

  /**
   * The allocation job: every (product, location) with demand or
   * reservations, in any company, one transaction each.
   */
  public void allocate(JobContext ctx) {
    long userId = ctx.requestContext().userId();
    List<StockKey> keys = uowFactory.executeReadOnly(uow -> findStockKeys.execute(uow, null));
    int changed = 0;
    for (StockKey k : keys) {
      ctx.throwIfCancelled();
      changed += uowFactory.execute(uow -> allocateAt(uow, k, userId));
    }
    ctx.setResultSummary(keys.size() + " location(s) looked at, " + changed + " line(s) decided");
  }

  /** One (product, location): returns how many lines it decided. */
  private int allocateAt(UnitOfWork uow, StockKey k, long userId) {
    Instant now = clock.instant();
    // the balance first, as every writer of reservations there: the lock that orders them
    BalanceRow balance = lockBalance.execute(uow, new LockBalanceOperation.Input(k.companyId(), k.productId(),
        k.locationId(), userId, now));
    LoadAllocationOperation.Output loaded = loadAllocation.execute(uow,
        new LoadAllocationOperation.Input(k.productId(), k.locationId()));

    Map<Key, BigDecimal> held = new HashMap<>();
    loaded.reservations().forEach(r -> held.merge(r.key(), r.quantity(), BigDecimal::add));
    Map<Key, LockedDemand> locked = new HashMap<>();
    loaded.locked().forEach(d -> locked.put(d.key(), d));
    List<Allocation.Line> lines = new ArrayList<>();
    for (Key key : loaded.all()) {
      LockedDemand d = locked.get(key);
      lines.add(new Allocation.Line(key, d == null ? null : d.quantity(), held.getOrDefault(key, BigDecimal.ZERO)));
    }
    Map<Key, BigDecimal> orphaned = new HashMap<>();
    Set<Key> all = new HashSet<>(loaded.all());
    held.forEach((key, q) -> {
      if (!all.contains(key)) {
        orphaned.put(key, q);
      }
    });
    Allocation.Result result = Allocation.allocate(balance.onHand(), lines, orphaned);

    Map<Long, DemandStatus> statuses = new HashMap<>();
    result.status().forEach((key, status) -> {
      LockedDemand d = locked.get(key);
      if (d.status() != status) {
        statuses.put(d.id(), status);
      }
    });
    boolean same = statuses.isEmpty() && result.total().compareTo(balance.reserved()) == 0
        && result.held().entrySet().stream().allMatch(e -> e.getValue().compareTo(
            held.getOrDefault(e.getKey(), BigDecimal.ZERO)) == 0);
    if (!same) {
      List<ReservationRow> current = loaded.reservations();
      writeAllocation.execute(uow, new WriteAllocationOperation.Input(k.companyId(), k.productId(), k.locationId(),
          balance.id(), current, result.held(), statuses, now, userId));
    }
    return statuses.size();
  }

  // ---- helpers ----

  private static void checkShape(Validation v, DemandRequest r) {
    v.required("demandType", r.demandType());
    if (r.demandType() != null) {
      v.maxLength("demandType", r.demandType(), 100);
    }
    if (r.demandNo() != null) {
      v.maxLength("demandNo", r.demandNo(), 50);
    }
    v.required("orderedAt", r.orderedAt());
    if (r.lines().size() > MAX_LINES) {
      v.add("lines", "TOO_MANY", "at most " + MAX_LINES + " lines", Validation.params("max", MAX_LINES));
    }
    Set<Long> seen = new HashSet<>();
    for (int i = 0; i < r.lines().size(); i++) {
      Want l = r.lines().get(i);
      String at = "lines[" + i + "].";
      if (!seen.add(l.lineId())) {
        v.add(at + "lineId", "DUPLICATE_LINE", "each line once");
      }
      if (l.quantity() == null) {
        v.add(at + "quantity", "REQUIRED", "required");
        continue;
      }
      v.min(at + "quantity", l.quantity(), BigDecimal.ZERO);
      v.maxScale(at + "quantity", l.quantity(), 4);
      v.max(at + "quantity", l.quantity(), InventoryPostingService.MAX_QUANTITY);
    }
    v.throwIfInvalid();
  }

  private static BigDecimal plain(BigDecimal d) {
    return d.signum() == 0 ? BigDecimal.ZERO : d.stripTrailingZeros();
  }
}
