package com.lesconstructionssapete.stempyerpserver.modules.pricing.operations;

import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PriceChange;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.Approved;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/** Writes a change's approval (number, who, when) and audits it APPROVED. The caller holds its lock. */
public class MarkPriceChangeApprovedOperation implements Operation<MarkPriceChangeApprovedOperation.Input, Void> {

  public static final String APPROVED = "APPROVED";

  public record Input(Approved approved, String requestId) {
  }

  private final PricingRepository prices;
  private final AuditLog audit;

  public MarkPriceChangeApprovedOperation(PricingRepository prices, AuditLog audit) {
    this.prices = prices;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    Approved a = in.approved();
    if (prices.markApproved(uow, a) != 1) {
      throw new IllegalStateException("Price change " + a.id() + " changed while it was being approved under its lock");
    }
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(PriceChange.CHANGE_NO.name(), new FieldChange(null, a.changeNo()));
    changes.put(PriceChange.STATUS.name(), new FieldChange("DRAFT", "APPROVED"));
    audit.record(uow, new AuditEntry(PriceChange.DEF.name(), a.id(), a.companyId(), APPROVED, a.userId(),
        in.requestId(), a.at(), changes));
    return null;
  }
}
