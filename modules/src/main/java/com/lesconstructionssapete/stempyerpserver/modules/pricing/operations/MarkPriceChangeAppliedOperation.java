package com.lesconstructionssapete.stempyerpserver.modules.pricing.operations;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PriceChange;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Writes that a change took effect: each line's replaced price and change in
 * percent, the header APPLIED, audited. The caller holds its lock.
 */
public class MarkPriceChangeAppliedOperation implements Operation<MarkPriceChangeAppliedOperation.Input, Void> {

  public static final String APPLIED = "APPLIED";

  /** A line as applied; {@code replaced} null when the product had no price (or is gone). */
  public record AppliedLine(BigDecimal replaced, BigDecimal changePercent) {
  }

  /** @param lines line id -> as applied */
  public record Input(long companyId, long changeId, Map<Long, AppliedLine> lines, Instant at, long userId,
      String requestId) {
  }

  private final PricingRepository prices;
  private final AuditLog audit;

  public MarkPriceChangeAppliedOperation(PricingRepository prices, AuditLog audit) {
    this.prices = prices;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    if (prices.markApplied(uow, new WriteContext(in.companyId(), in.userId(), in.at()), in.changeId()) != 1) {
      throw new IllegalStateException("Price change " + in.changeId() + " changed while it was being applied");
    }
    in.lines().forEach((id, l) -> prices.markLineApplied(uow, id, l.replaced(), l.changePercent()));
    audit.record(uow, new AuditEntry(PriceChange.DEF.name(), in.changeId(), in.companyId(), APPLIED, in.userId(),
        in.requestId(), in.at(), Map.of(PriceChange.STATUS.name(), new FieldChange("APPROVED", "APPLIED"))));
    return null;
  }
}
