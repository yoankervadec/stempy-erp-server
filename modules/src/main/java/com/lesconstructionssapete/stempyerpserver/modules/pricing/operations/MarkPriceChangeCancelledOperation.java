package com.lesconstructionssapete.stempyerpserver.modules.pricing.operations;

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

/** Calls off an approved change and audits it CANCELLED. The caller holds its lock. */
public class MarkPriceChangeCancelledOperation implements Operation<MarkPriceChangeCancelledOperation.Input, Void> {

  public static final String CANCELLED = "CANCELLED";

  public record Input(long companyId, long changeId, Instant at, long userId, String requestId) {
  }

  private final PricingRepository prices;
  private final AuditLog audit;

  public MarkPriceChangeCancelledOperation(PricingRepository prices, AuditLog audit) {
    this.prices = prices;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    if (prices.markCancelled(uow, new WriteContext(in.companyId(), in.userId(), in.at()), in.changeId()) != 1) {
      throw new IllegalStateException("Price change " + in.changeId() + " changed while it was being cancelled");
    }
    audit.record(uow, new AuditEntry(PriceChange.DEF.name(), in.changeId(), in.companyId(), CANCELLED, in.userId(),
        in.requestId(), in.at(), Map.of(PriceChange.STATUS.name(), new FieldChange("APPROVED", "CANCELLED"))));
    return null;
  }
}
