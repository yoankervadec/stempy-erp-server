package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemRepository;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemRepository.BarcodeRow;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ProductBarcode;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Leaves a product with exactly one primary barcode when it has any
 * (docs/ARCHITECTURE.md §32.8), under the lock of its barcodes: the one
 * {@code primaryId} names if given, else the current one, else the oldest.
 * Each barcode whose flag changes is written by the server and audited
 * (UPDATED, isPrimary).
 */
public class KeepOnePrimaryOperation implements Operation<KeepOnePrimaryOperation.Input, Void> {

  /** @param primaryId the barcode that becomes primary; null to keep the current one (or take the oldest) */
  public record Input(long companyId, long productId, Long primaryId, long userId, String requestId, Instant at) {
  }

  private final ItemRepository items;
  private final AuditLog audit;

  public KeepOnePrimaryOperation(ItemRepository items, AuditLog audit) {
    this.items = items;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    List<BarcodeRow> rows = items.lockBarcodes(uow, in.productId());
    if (rows.isEmpty()) {
      return null;
    }
    long keep = in.primaryId() != null && rows.stream().anyMatch(r -> r.id() == in.primaryId()) ? in.primaryId()
        : rows.stream().filter(BarcodeRow::isPrimary).findFirst().orElse(rows.get(0)).id();
    for (BarcodeRow r : rows) {
      boolean primary = r.id() == keep;
      if (r.isPrimary() != primary) {
        items.setPrimary(uow, r.id(), primary, in.at(), in.userId());
        audit.record(uow, new AuditEntry(ProductBarcode.DEF.name(), r.id(), in.companyId(), AuditEntry.UPDATED,
            in.userId(), in.requestId(), in.at(),
            Map.of(ProductBarcode.IS_PRIMARY.name(), new FieldChange(r.isPrimary(), primary))));
      }
    }
    return null;
  }
}
