package com.lesconstructionssapete.stempyerpserver.modules.sales;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Format;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Operator;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.web.ActionParam;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.Link;
import com.lesconstructionssapete.stempyerpserver.platform.web.Report;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceAction;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;

/**
 * The routes of commissions (docs/ARCHITECTURE.md §33.11): reassigning a
 * posted invoice's sales staff, POST /sales/posted-invoices/{id}/reassign-sales-staff
 * with {"salesStaffId": n, "lineNo": n (optional: every line), "version": n
 * (optional)}, answering with the invoice; the commissions report per sales
 * staff member, and the sales per staff (who posted them).
 */
final class CommissionController {

  /** Offered on posted invoices and credit notes to holders of sales.salesStaff.reassign. */
  static final ResourceAction REASSIGN = ResourceAction.onRecord("reassignSalesStaff").post("/reassign-sales-staff")
      .permission(CommissionService.REASSIGN)
      .param(ActionParam.reference("salesStaffId", () -> Employee.DEF).required())
      .param(ActionParam.integer("lineNo").min("1"));

  private final CommissionService service;
  private final EntityEndpoints entities;
  private final DocumentEndpoints documents;
  private final Document invoices;

  CommissionController(CommissionService service, EntityEndpoints entities, DocumentEndpoints documents,
      Document invoices) {
    this.service = service;
    this.entities = entities;
    this.documents = documents;
    this.invoices = invoices;
  }

  void register(Routes routes) {
    entities.action(PostedSalesInvoice.DEF, REASSIGN);
    routes.post(SalesModule.POSTED_INVOICES_PATH + "/{id}" + REASSIGN.suffix(), ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = RequestParams.id(ctx, "Posted sales invoice");
      JsonNode body = ctx.body().isBlank() ? null : JsonBodies.read(ctx, JsonNode.class);
      try {
        service.reassign(rc, id, body);
      } catch (ConflictException e) {
        if (e.current() == null && "VERSION_CONFLICT".equals(e.code())) {
          throw e.withCurrent(documents.read(rc, invoices, id));
        }
        throw e;
      }
      ctx.json(documents.read(rc, invoices, id));
    });
    entities.report(routes, commissions());
    entities.report(routes, salesByStaff());
  }

  /** Each sales staff member's net sales and commission over a period; a row opens its entries. */
  private Report commissions() {
    return Report.of("salesCommissions", "/sales/reports/commissions")
        .permission(CommissionService.READ)
        .param(ActionParam.date("from").required())
        .param(ActionParam.date("to").required().defaultWorkDate())
        .param(ActionParam.reference("salesStaffId", () -> Employee.DEF))
        .rows("rows")
        .rowDrillDown(Link.toList(CommissionEntry.DEF.name())
            .where(CommissionEntry.SALES_STAFF_ID.name(), Operator.EQUALS, Link.row("salesStaffId"))
            .where(CommissionEntry.ENTRY_DATE.name(), Operator.GREATER_THAN_OR_EQUALS, Link.param("from"))
            .where(CommissionEntry.ENTRY_DATE.name(), Operator.LESS_THAN_OR_EQUALS, Link.param("to")))
        .column("code", FieldType.STRING)
        .column("name", FieldType.STRING)
        .column("netSales", FieldType.DECIMAL, Format.MONEY).summedAs("netSales")
        .column("commission", FieldType.DECIMAL, Format.MONEY).summedAs("commission")
        .totals("totals")
        .currency("currency")
        .data((rc, p) -> service.commissions(rc, p.date("from"), p.date("to"), p.integer("salesStaffId")));
  }

  /** Who made the period's sales: the posted documents per user who posted them; a row opens them. */
  private Report salesByStaff() {
    return Report.of("salesByStaff", "/sales/reports/sales-by-staff")
        .permission(SalesStatisticsService.READ)
        .param(ActionParam.date("from").required())
        .param(ActionParam.date("to").required().defaultWorkDate())
        .rows("rows")
        .rowDrillDown(Link.toList(PostedSalesInvoice.DEF.name())
            .where(PostedSalesInvoice.STAFF_ID.name(), Operator.EQUALS, Link.row("staffId"))
            .where(PostedSalesInvoice.INVOICE_DATE.name(), Operator.GREATER_THAN_OR_EQUALS, Link.param("from"))
            .where(PostedSalesInvoice.INVOICE_DATE.name(), Operator.LESS_THAN_OR_EQUALS, Link.param("to")))
        .column("userNo", FieldType.STRING)
        .column("name", FieldType.STRING)
        .column("invoices", FieldType.LONG)
        .column("creditNotes", FieldType.LONG)
        .column("netSales", FieldType.DECIMAL, Format.MONEY).summedAs("netSales")
        .totals("totals")
        .currency("currency")
        .data((rc, p) -> service.salesByStaff(rc, p.date("from"), p.date("to")));
  }
}
