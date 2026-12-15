package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.Customer;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Format;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Operator;
import com.lesconstructionssapete.stempyerpserver.platform.web.ActionParam;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.FactBox;
import com.lesconstructionssapete.stempyerpserver.platform.web.Kpi;
import com.lesconstructionssapete.stempyerpserver.platform.web.Link;
import com.lesconstructionssapete.stempyerpserver.platform.web.Report;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * Sales figures (docs/ARCHITECTURE.md §23.15 D16): the period's statistics
 * (a report, and the Role Center's "sales this month"), a customer's (a
 * FactBox on the customer and on each invoice), and the customer's latest
 * invoices (a FactBox). All in the base currency, from what posting wrote.
 */
final class SalesStatisticsController {

  private final SalesStatisticsService service;
  private final EntityEndpoints entities;

  SalesStatisticsController(SalesStatisticsService service, EntityEndpoints entities) {
    this.service = service;
    this.entities = entities;
  }

  void register(Routes routes) {
    entities.report(routes, periodStatistics());
    entities.report(routes, customerStatistics());
    entities.kpi(Kpi.of("salesThisMonth", Link.toReport("salesStatistics")
        .param("from", Link.startOfMonth()).param("to", Link.today()), "netSales"));
    // on the customer: their figures and latest invoices; on an invoice: its customer's figures
    entities.factbox(Customer.DEF, FactBox.report("salesStatistics", Link.toReport("salesCustomerStatistics")
        .param("customerId", Link.row("id"))));
    entities.factbox(Customer.DEF, FactBox.list("salesInvoices", Link.toList(PostedSalesInvoice.DEF.name())
        .where(PostedSalesInvoice.CUSTOMER_ID.name(), Operator.EQUALS, Link.row("id")))
        .columns(PostedSalesInvoice.INVOICE_NO.name(), PostedSalesInvoice.KIND.name(),
            PostedSalesInvoice.INVOICE_DATE.name(), PostedSalesInvoice.STATUS.name(), PostedSalesInvoice.TOTAL.name())
        .limit(FactBox.DEFAULT_ROWS));
    for (var invoice : List.of(SalesInvoice.DEF, PostedSalesInvoice.DEF)) {
      entities.factbox(invoice, FactBox.report("customerStatistics", Link.toReport("salesCustomerStatistics")
          .param("customerId", Link.row(SalesInvoice.CUSTOMER_ID.name()))));
    }
  }

  /** Net sales, invoices and credit notes posted over a period (by document date). */
  private Report periodStatistics() {
    return Report.of("salesStatistics", "/sales/reports/statistics")
        .permission(SalesStatisticsService.READ)
        .param(ActionParam.date("from").required())
        .param(ActionParam.date("to").required().defaultWorkDate())
        .figuresOnly()
        .figure("netSales", FieldType.DECIMAL, Format.MONEY)
        .figure("invoices", FieldType.LONG, null).drillDown(postedOfPeriod(InvoiceKind.INVOICE))
        .figure("creditNotes", FieldType.LONG, null).drillDown(postedOfPeriod(InvoiceKind.CREDIT_NOTE))
        .currency("currency")
        .data((rc, p) -> service.period(rc, p.date("from"), p.date("to")));
  }

  /** One customer's figures: opened from a record, so not in the menu. */
  private Report customerStatistics() {
    return Report.of("salesCustomerStatistics", "/sales/reports/customer-statistics")
        .permission(SalesStatisticsService.READ)
        .param(ActionParam.reference("customerId", () -> Customer.DEF).required())
        .figuresOnly().hidden()
        .figure("salesThisYear", FieldType.DECIMAL, Format.MONEY)
        .figure("salesLastYear", FieldType.DECIMAL, Format.MONEY)
        .figure("postedInvoices", FieldType.LONG, null).drillDown(ofCustomer(PostedSalesInvoice.DEF.name())
            .where(PostedSalesInvoice.KIND.name(), Operator.EQUALS, Link.value(InvoiceKind.INVOICE.name())))
        .figure("openDrafts", FieldType.LONG, null).drillDown(ofCustomer(SalesInvoice.DEF.name()))
        .figure("lastInvoiceDate", FieldType.DATE, null)
        .currency("currency")
        .data((rc, p) -> service.customer(rc, p.integer("customerId")));
  }

  private static Link ofCustomer(String resource) {
    return Link.toList(resource).where(SalesInvoice.CUSTOMER_ID.name(), Operator.EQUALS, Link.param("customerId"));
  }

  private static Link postedOfPeriod(InvoiceKind kind) {
    return Link.toList(PostedSalesInvoice.DEF.name())
        .where(PostedSalesInvoice.KIND.name(), Operator.EQUALS, Link.value(kind.name()))
        .where(PostedSalesInvoice.INVOICE_DATE.name(), Operator.GREATER_THAN_OR_EQUALS, Link.param("from"))
        .where(PostedSalesInvoice.INVOICE_DATE.name(), Operator.LESS_THAN_OR_EQUALS, Link.param("to"));
  }
}
