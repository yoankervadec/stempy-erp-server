package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository.LedgerRow;
import com.lesconstructionssapete.stempyerpserver.modules.sales.LedgerApplications;
import com.lesconstructionssapete.stempyerpserver.modules.sales.LedgerApplications.Applied;
import com.lesconstructionssapete.stempyerpserver.modules.sales.LedgerApplications.Ask;
import com.lesconstructionssapete.stempyerpserver.modules.sales.LedgerApplications.Open;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * Applies a customer ledger entry to others of the same customer
 * (docs/ARCHITECTURE.md §33.15 step 7): the oldest due date first, or as
 * asked (LedgerApplications). The entries are locked in the order of their
 * ids before anything is read for good; each application is recorded and
 * both open amounts move toward zero. Returns what was applied, possibly
 * nothing (nothing open the other way: what is left stays open).
 */
public class ApplyLedgerEntryOperation implements Operation<ApplyLedgerEntryOperation.Input, List<Applied>> {

  /**
   * @param asks     null: the oldest due date first; else exactly these
   *                 (refused whole on {@code path}: 422)
   * @param decimals the base currency's, for the amounts asked
   */
  public record Input(long companyId, long entryId, List<Ask> asks, LocalDate date, int decimals, String path,
      Instant at, long userId) {
  }

  private final CustomerLedgerRepository ledger;

  public ApplyLedgerEntryOperation(CustomerLedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public List<Applied> execute(UnitOfWork uow, Input in) {
    LedgerRow first = ledger.rows(uow, in.companyId(), List.of(in.entryId()), false).stream().findFirst()
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "customerLedgerEntry not found"));
    // what to lock: the entry and every one it may settle
    Set<Long> ids = new LinkedHashSet<>();
    ids.add(first.id());
    if (in.asks() == null) {
      ids.addAll(ledger.openIds(uow, in.companyId(), first.customerId(), first.openAmount().signum() < 0));
    } else {
      in.asks().stream().map(Ask::entryId).filter(Objects::nonNull).forEach(ids::add);
    }
    Map<Long, Open> locked = new HashMap<>();
    Map<Long, LedgerRow> rows = new HashMap<>();
    for (LedgerRow r : ledger.rows(uow, in.companyId(), ids, true)) {
      locked.put(r.id(), r.open());
      rows.put(r.id(), r);
    }
    Open source = locked.get(first.id());
    if (source.open().signum() == 0) {
      throw new ConflictException("NOTHING_OPEN", "The entry has nothing open left to apply");
    }
    List<Applied> plan;
    if (in.asks() == null) {
      plan = LedgerApplications.oldestFirst(source, locked.values().stream().toList());
    } else {
      Validation v = Validation.check();
      plan = LedgerApplications.asked(source, in.asks(), locked, in.decimals(), in.path(), v);
      v.throwIfInvalid();
    }
    WriteContext ctx = new WriteContext(in.companyId(), in.userId(), in.at());
    BigDecimal sourceOpen = source.open();
    for (Applied a : plan) {
      LedgerRow target = rows.get(a.target());
      ledger.updateOpen(uow, ctx, target.id(), LedgerApplications.settled(target.openAmount(), a.amount()));
      ledger.insertApplication(uow, ctx, source.customerId(), source.id(), target.id(), a.amount(), in.date());
      sourceOpen = LedgerApplications.settled(sourceOpen, a.amount());
    }
    if (!plan.isEmpty()) {
      ledger.updateOpen(uow, ctx, source.id(), sourceOpen);
    }
    return plan;
  }
}
