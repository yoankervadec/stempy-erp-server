package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository.LedgerRow;
import com.lesconstructionssapete.stempyerpserver.modules.sales.LedgerApplications;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * A customer order's deposits applied to an invoice of its sales orders
 * (docs/ARCHITECTURE.md §33.8, §33.15 step 9e): its open DEPOSIT entries,
 * the oldest first, each settling the invoice's entry as far as both still
 * have open; each application recorded on the deposit (the entry) against
 * the invoice (the entry applied to). The deposits are locked in order of
 * their ids, the invoice's entry is the caller's (written in its
 * transaction). Returns what was applied, above zero or zero.
 */
public class ApplyDepositsOperation implements Operation<ApplyDepositsOperation.Input, BigDecimal> {

  /** @param invoiceOpen what the invoice's entry has open, above zero */
  public record Input(long companyId, long customerOrderId, long invoiceEntryId, BigDecimal invoiceOpen,
      LocalDate date, Instant at, long userId) {
  }

  private final CustomerLedgerRepository ledger;

  public ApplyDepositsOperation(CustomerLedgerRepository ledger) {
    this.ledger = ledger;
  }

  @Override
  public BigDecimal execute(UnitOfWork uow, Input in) {
    BigDecimal left = in.invoiceOpen();
    BigDecimal applied = BigDecimal.ZERO;
    if (left.signum() <= 0) {
      return applied;
    }
    WriteContext ctx = new WriteContext(in.companyId(), in.userId(), in.at());
    for (LedgerRow d : ledger.openDeposits(uow, in.companyId(), in.customerOrderId(), true)) {
      if (left.signum() == 0) {
        break;
      }
      if (d.openAmount().signum() >= 0) {
        continue; // a deposit is open below zero
      }
      BigDecimal amount = left.min(d.openAmount().abs());
      ledger.updateOpen(uow, ctx, d.id(), LedgerApplications.settled(d.openAmount(), amount));
      ledger.insertApplication(uow, ctx, d.customerId(), d.id(), in.invoiceEntryId(), amount, in.date());
      left = left.subtract(amount);
      applied = applied.add(amount);
    }
    if (applied.signum() > 0) {
      ledger.updateOpen(uow, ctx, in.invoiceEntryId(), in.invoiceOpen().subtract(applied));
    }
    return applied;
  }
}
