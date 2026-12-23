package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrder;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.AddedTotals;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.NewLine;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Lines a change cart added to its customer order (§33.15 step 9f2): written
 * after its last, each naming the cart, each line it replaces pointing to
 * the line that replaces it, the order's totals raised by what they come
 * to. Audited LINES_ADDED on the order with the lines' numbers and the
 * receipt. The caller holds the order's lock. Returns the lines' ids in the
 * order given.
 */
public class AddCustomerOrderLinesOperation implements Operation<AddCustomerOrderLinesOperation.Input,
    List<Long>> {

  /**
   * @param replaces for each line, by its index in {@code lines}, the line of the order it replaces
   */
  public record Input(long companyId, long orderId, long transactionId, List<NewLine> lines,
      Map<Integer, Long> replaces, AddedTotals totals, String receiptNo, Instant at, long userId,
      String requestId) {

    public Input {
      lines = List.copyOf(lines);
      replaces = Map.copyOf(replaces);
    }
  }

  private final PosCustomerOrderRepository orders;
  private final AuditLog audit;

  public AddCustomerOrderLinesOperation(PosCustomerOrderRepository orders, AuditLog audit) {
    this.orders = orders;
    this.audit = audit;
  }

  @Override
  public List<Long> execute(UnitOfWork uow, Input in) {
    List<Long> ids = orders.insertLines(uow, in.companyId(), in.orderId(), in.lines(), in.at(), in.userId());
    Map<Long, Long> replaced = new LinkedHashMap<>();
    in.replaces().forEach((i, old) -> replaced.put(ids.get(i), old));
    orders.markAdded(uow, in.companyId(), in.transactionId(), ids, replaced, in.at(), in.userId());
    orders.addToTotals(uow, in.companyId(), in.orderId(), in.totals(), in.at(), in.userId());
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put("addedLineNos", new FieldChange(null, String.join(",", in.lines().stream()
        .map(l -> String.valueOf(l.lineNo())).toList())));
    changes.put(PosCustomerOrder.TOTAL.name(), new FieldChange(null, "+" + in.totals().total().toPlainString()));
    changes.put("receiptNo", new FieldChange(null, in.receiptNo()));
    audit.record(uow, new AuditEntry(PosCustomerOrder.DEF.name(), in.orderId(), in.companyId(), "LINES_ADDED",
        in.userId(), in.requestId(), in.at(), changes));
    return ids;
  }
}
