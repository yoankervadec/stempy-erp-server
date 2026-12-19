package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.math.BigDecimal;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository.NewEntry;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository.OpenEntry;
import com.lesconstructionssapete.stempyerpserver.modules.sales.LedgerApplications;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * Writes a customer ledger entry (docs/ARCHITECTURE.md §33.6), applied to
 * another when it names one: as much as both have open of opposite signs is
 * taken off both (a payment of 10 on an invoice open for 10 leaves both at
 * 0; a credit note larger than what is left of its invoice stays open for
 * the rest), and the application recorded (§33.15 step 7). The entry
 * applied to is locked first. Returns the new entry's id.
 * {@code entry.openAmount()} is ignored: it is worked out here.
 */
public class RecordLedgerEntryOperation implements Operation<NewEntry, Long> {

  private final CustomerLedgerRepository ledger;

  public RecordLedgerEntryOperation(CustomerLedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public Long execute(UnitOfWork uow, NewEntry in) {
    BigDecimal open = in.amount();
    BigDecimal applied = BigDecimal.ZERO;
    WriteContext ctx = new WriteContext(in.companyId(), in.userId(), in.at());
    if (in.appliedToEntryId() != null) {
      OpenEntry target = ledger.lock(uow, in.companyId(), in.appliedToEntryId())
          .orElseThrow(() -> new IllegalStateException("No ledger entry " + in.appliedToEntryId()));
      if (target.customerId() != in.customerId()) {
        throw new IllegalStateException("Ledger entry " + target.id() + " is another customer's");
      }
      applied = applied(in.amount(), target.openAmount());
      if (applied.signum() != 0) {
        ledger.updateOpen(uow, ctx, target.id(), LedgerApplications.settled(target.openAmount(), applied));
        open = LedgerApplications.settled(in.amount(), applied);
      }
    }
    long id = ledger.insert(uow, new NewEntry(in.companyId(), in.customerId(), in.entryDate(), in.dueDate(),
        in.type(), in.amount(), open, in.sourceType(), in.sourceId(), in.sourceNo(), in.customerOrderId(),
        in.appliedToEntryId(), in.at(), in.userId()));
    if (applied.signum() != 0) {
      ledger.insertApplication(uow, ctx, in.customerId(), id, in.appliedToEntryId(), applied, in.entryDate());
    }
    return id;
  }

  /** What one entry settles of the other: the smaller of the two, when their signs are opposite; else 0. */
  static BigDecimal applied(BigDecimal amount, BigDecimal targetOpen) {
    if (amount.signum() == 0 || targetOpen.signum() == 0 || amount.signum() == targetOpen.signum()) {
      return BigDecimal.ZERO;
    }
    return amount.abs().min(targetOpen.abs());
  }
}
