package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository.ApplicationRow;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository.LedgerRow;
import com.lesconstructionssapete.stempyerpserver.modules.sales.LedgerApplications;
import com.lesconstructionssapete.stempyerpserver.modules.sales.LedgerEntryType;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * Undoes applications in the customer ledger (docs/ARCHITECTURE.md §33.15
 * step 7): one ({@code applicationId}), or every one in force on either side
 * of an entry ({@code entryId}). Each gives both its entries back what it
 * settled and stays, marked unapplied. The entries are locked first, in the
 * order of their ids, then the applications, as ApplyLedgerEntryOperation
 * does. A payment's reversal holds its payment for good: ENTRY_REVERSED; a
 * deposit its customer order's invoice (§33.15 step 9e): DEPOSIT_APPLIED.
 * Returns how many were undone.
 */
public class UnapplyLedgerOperation implements Operation<UnapplyLedgerOperation.Input, Integer> {

  /**
   * Exactly one of {@code entryId} and {@code applicationId}.
   *
   * @param noneIsFine an entry with nothing applied undoes nothing (a payment
   *                   reversed with nothing applied); else NOTHING_APPLIED
   */
  public record Input(long companyId, Long entryId, Long applicationId, boolean noneIsFine, Instant at,
      long userId) {

    public Input {
      if ((entryId == null) == (applicationId == null)) {
        throw new IllegalArgumentException("An entry or an application, not both");
      }
    }
  }

  private final CustomerLedgerRepository ledger;

  public UnapplyLedgerOperation(CustomerLedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Integer execute(UnitOfWork uow, Input in) {
    long companyId = in.companyId();
    // what to lock, read first without locks
    Set<Long> entryIds = new LinkedHashSet<>();
    if (in.applicationId() != null) {
      ApplicationRow a = ledger.application(uow, companyId, in.applicationId(), false)
          .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "customerLedgerApplication not found"));
      entryIds.add(a.entryId());
      entryIds.add(a.appliedToEntryId());
    } else {
      if (ledger.rows(uow, companyId, List.of(in.entryId()), false).isEmpty()) {
        throw new ResourceNotFoundException("NOT_FOUND", "customerLedgerEntry not found");
      }
      entryIds.add(in.entryId());
      for (ApplicationRow a : ledger.applicationsOf(uow, companyId, in.entryId(), false)) {
        entryIds.add(a.entryId());
        entryIds.add(a.appliedToEntryId());
      }
    }
    Map<Long, LedgerRow> entries = new HashMap<>();
    ledger.rows(uow, companyId, entryIds, true).forEach(r -> entries.put(r.id(), r));
    // read again under the entries' locks: nothing changes them now
    List<ApplicationRow> undo;
    if (in.applicationId() != null) {
      ApplicationRow a = ledger.application(uow, companyId, in.applicationId(), true).orElseThrow();
      if (!a.inForce()) {
        throw new ConflictException("ALREADY_UNAPPLIED", "The application was already undone");
      }
      undo = List.of(a);
    } else {
      undo = ledger.applicationsOf(uow, companyId, in.entryId(), true);
      if (undo.isEmpty()) {
        if (in.noneIsFine()) {
          return 0;
        }
        throw new ConflictException("NOTHING_APPLIED", "The entry has no application to undo");
      }
      // one applied between the first read and the locks names an entry not locked yet
      Set<Long> more = new LinkedHashSet<>();
      undo.forEach(a -> List.of(a.entryId(), a.appliedToEntryId()).stream()
          .filter(id -> !entries.containsKey(id)).forEach(more::add));
      if (!more.isEmpty()) {
        ledger.rows(uow, companyId, more, true).forEach(r -> entries.put(r.id(), r));
      }
    }
    for (ApplicationRow a : undo) {
      if (reversal(entries.get(a.entryId())) || reversal(entries.get(a.appliedToEntryId()))) {
        throw new ConflictException("ENTRY_REVERSED",
            "A reversed payment stays applied to its reversal; the payment can't be applied again");
      }
      if (deposit(entries.get(a.entryId())) || deposit(entries.get(a.appliedToEntryId()))) {
        throw new ConflictException("DEPOSIT_APPLIED", "A deposit stays applied to its customer order's invoice:"
            + " its GL entry moved it out of the deposits account");
      }
    }
    WriteContext ctx = new WriteContext(companyId, in.userId(), in.at());
    Map<Long, BigDecimal> open = new HashMap<>();
    entries.values().forEach(e -> open.put(e.id(), e.openAmount()));
    for (ApplicationRow a : undo) {
      for (long id : List.of(a.entryId(), a.appliedToEntryId())) {
        LedgerRow e = entries.get(id);
        open.put(id, LedgerApplications.unsettled(open.get(id), e.amount(), a.amount()));
      }
      ledger.markUnapplied(uow, ctx, a.id());
    }
    open.forEach((id, amount) -> {
      if (amount.compareTo(entries.get(id).openAmount()) != 0) {
        ledger.updateOpen(uow, ctx, id, amount);
      }
    });
    return undo.size();
  }

  private static boolean deposit(LedgerRow e) {
    return e != null && e.type() == LedgerEntryType.DEPOSIT;
  }

  private static boolean reversal(LedgerRow e) {
    return e != null && e.type() == LedgerEntryType.PAYMENT_REVERSAL;
  }
}
