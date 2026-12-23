package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import java.time.Instant;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.CustomerOrderStatus;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosCustomerOrderRepository.OrderToPay;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PostedCustomerOrder;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * A customer order done (§33.8, §35.9, §33.15 step 9f1): FULFILLED or
 * CANCELLED, its deposits all applied or given back. It moves to
 * posted_customer_orders with its lines, its active rows deleted, audited
 * POSTED on the posted order. Nothing happens to an order not done. The
 * caller holds the order's lock and read it after its last change. Returns
 * whether it moved.
 */
public class CompleteCustomerOrderOperation implements Operation<CompleteCustomerOrderOperation.Input, Boolean> {

  public record Input(long companyId, OrderToPay order, Instant at, long userId, String requestId) {
  }

  private final PosCustomerOrderRepository orders;
  private final AuditLog audit;

  public CompleteCustomerOrderOperation(PosCustomerOrderRepository orders, AuditLog audit) {
    this.orders = orders;
    this.audit = audit;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input in) {
    OrderToPay o = in.order();
    boolean ended = o.status() == CustomerOrderStatus.FULFILLED || o.status() == CustomerOrderStatus.CANCELLED;
    if (!ended || o.depositsHeld().signum() != 0) {
      return false;
    }
    if (!orders.moveToPosted(uow, in.companyId(), o.id(), in.at(), in.userId())) {
      throw new IllegalStateException("Customer order " + o.id() + " changed under its lock");
    }
    audit.record(uow, new AuditEntry(PostedCustomerOrder.DEF.name(), o.id(), in.companyId(), "POSTED",
        in.userId(), in.requestId(), in.at(), Map.of()));
    return true;
  }
}
