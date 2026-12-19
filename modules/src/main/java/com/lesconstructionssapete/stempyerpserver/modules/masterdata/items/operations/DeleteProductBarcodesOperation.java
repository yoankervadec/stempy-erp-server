package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.operations;

import java.time.Instant;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemRepository;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ProductBarcode;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * Soft-deletes a deleted product's barcodes, audited (DELETED), so a scan no
 * longer finds them and another product may take them.
 */
public class DeleteProductBarcodesOperation implements Operation<DeleteProductBarcodesOperation.Input, Void> {

  public record Input(long companyId, long productId, long userId, String requestId, Instant at) {
  }

  private final ItemRepository items;
  private final AuditLog audit;

  public DeleteProductBarcodesOperation(ItemRepository items, AuditLog audit) {
    this.items = items;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    WriteContext ctx = new WriteContext(in.companyId(), in.userId(), in.at());
    for (ProductBarcode r : items.lockBarcodes(uow, in.companyId(), in.productId())) {
      long id = r.id();
      items.deleteBarcode(uow, ctx, id);
      audit.record(uow, new AuditEntry(ProductBarcode.DEF.name(), id, in.companyId(), AuditEntry.DELETED,
          in.userId(), in.requestId(), in.at(), Map.of()));
    }
    return null;
  }
}
