package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.DemandRequest;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.LineDemand;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.Want;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingApi;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository.DemandLine;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesOrderRepository.OrderDemand;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindDefaultLocationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindDefaultPaymentDaysOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindInvoiceOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCreditOriginalsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCreditedLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadOrderDemandOperation;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffApi;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentNumbers;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.NumberRequest;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.Draft;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged;
import com.lesconstructionssapete.stempyerpserver.shared.UnitConversion;

/**
 * A back-office sales order's rules (docs/ARCHITECTURE.md §33.8, §33.15 step
 * 9b): priced, discounted and taxed as a draft invoice is (§28.4, §32.5),
 * through the invoice's rules on its own date (orderDate), with no due date
 * and no credit note. A new order is numbered from the sales.order series
 * when first saved, and leaves from the sales setup's default location.
 *
 * <p>
 * Reservations (§30.5): every save says what the order's inventory lines
 * want at its location (InventoryApi.demand, in the save's transaction, after
 * its lines are written); deleting it releases them. The allocation job
 * decides what each line gets; until its next run a changed line is PENDING.
 * The queue's place is when the order was taken (its created_at), so
 * changing a line keeps the order's place.
 */
public class SalesOrderService extends SalesInvoiceService {

  /** DocumentType key of sales order numbers, and the demand type of their reservations. */
  public static final String DOCUMENT_TYPE = "sales.order";
  static final String READ_PERMISSION = SalesModule.ORDER + ".read";

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final ItemsApi items;
  private final InventoryApi inventory;
  private final DocumentNumbers numbers;
  private final LoadOrderDemandOperation loadDemand;

  public SalesOrderService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, CustomersApi customers,
      ItemsApi items, PricingApi pricing, TaxApi taxes, CompanyApi company, FindInvoiceOperation findInvoice,
      StaffApi staff, InventoryApi inventory, FindDefaultLocationOperation findDefaultLocation,
      FindDefaultPaymentDaysOperation findDefaultPaymentDays, LoadCreditedLinesOperation loadCreditedLines,
      LoadCreditOriginalsOperation loadOriginals, DocumentNumbers numbers, LoadOrderDemandOperation loadDemand) {
    super(customers, items, pricing, taxes, company, findInvoice, staff, inventory, findDefaultLocation,
        findDefaultPaymentDays, loadCreditedLines, loadOriginals, SalesOrder.ORDER_DATE.name(), false);
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.items = items;
    this.inventory = inventory;
    this.numbers = numbers;
    this.loadDemand = loadDemand;
  }

  // ---- record rules ----

  @Override
  public Set<String> locked(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return open(row) ? Set.of() : Set.of(RecordRules.ALL);
  }

  @Override
  public boolean canUpdate(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return open(row);
  }

  @Override
  public boolean canDelete(UnitOfWork uow, RequestContext rc, Map<String, Object> row) {
    return open(row);
  }

  /** Its number, once the save passed its checks: the series allows gaps. */
  @Override
  public Map<String, Object> assignOnCreate(UnitOfWork uow, RequestContext rc, Map<String, Object> record) {
    return Map.of(SalesOrder.ORDER_NO.name(), numbers.next(uow, NumberRequest.of(rc.companyId(), DOCUMENT_TYPE)));
  }

  static boolean open(Map<String, Object> row) {
    return SalesOrderStatus.OPEN.name().equals(String.valueOf(row.get(SalesOrder.STATUS.name())));
  }

  // ---- calculate ----

  /** A new order without a date is dated the work date (§23.15 C13), then priced as an invoice. */
  @Override
  public void calculate(UnitOfWork uow, RequestContext rc, Draft draft) {
    if (draft.id().isEmpty() && draft.get(SalesOrder.ORDER_DATE.name()) == null) {
      draft.set(SalesOrder.ORDER_DATE.name(), rc.workDate());
    }
    super.calculate(uow, rc, draft);
  }

  // ---- reservations ----

  /**
   * After a save or a delete, in its transaction (EntityChanged on the
   * order, published once its lines are written): what the order wants now,
   * or nothing once it is gone. The order's row is locked by the save, so
   * two saves of one order don't interleave (InventoryApi.demand).
   */
  public void onChange(UnitOfWork uow, EntityChanged event) {
    RequestContext rc = new RequestContext(event.requestId(), event.userId(), event.companyId(), Set.of());
    if (event instanceof EntityChanged.Deleted) {
      inventory.release(uow, rc, DOCUMENT_TYPE, event.id());
      return;
    }
    OrderDemand order = loadDemand.execute(uow, new LoadOrderDemandOperation.Input(event.companyId(), event.id()))
        .orElse(null);
    if (order == null) {
      inventory.release(uow, rc, DOCUMENT_TYPE, event.id());
      return;
    }
    Set<Long> productIds = new LinkedHashSet<>();
    order.lines().forEach(l -> productIds.add(l.productId()));
    Map<Long, ProductInfo> products = productIds.isEmpty() ? Map.of()
        : items.products(uow, event.companyId(), productIds);
    DemandRequest request = DemandRequest.of(DOCUMENT_TYPE, event.id(), order.orderNo(), order.createdAt());
    for (DemandLine l : order.lines()) {
      ProductInfo p = products.get(l.productId());
      if (p == null || !p.isInventory() || l.quantity().signum() <= 0) {
        continue; // a service, or nothing wanted
      }
      request = request.line(Want.of(l.lineId(), l.productId(), order.locationId(),
          UnitConversion.of(l.unitQuantity(), l.stockQuantity()).toStock(l.quantity())));
    }
    inventory.demand(uow, rc, request);
  }

  /**
   * Each inventory line's reservation (§30.5): what it wants in the stock
   * unit, what it holds, the backorder and its status. GET
   * /sales/orders/{id}/reservations.
   */
  public List<LineDemand> reservations(RequestContext rc, long orderId) {
    permissions.require(rc, READ_PERMISSION);
    return uowFactory.executeReadOnly(uow -> {
      if (loadDemand.execute(uow, new LoadOrderDemandOperation.Input(rc.companyId(), orderId)).isEmpty()) {
        throw new ResourceNotFoundException("NOT_FOUND", "salesOrder not found");
      }
      return inventory.demandLines(uow, rc.companyId(), DOCUMENT_TYPE, orderId);
    });
  }
}
