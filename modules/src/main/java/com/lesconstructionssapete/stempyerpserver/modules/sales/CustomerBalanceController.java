package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.Customer;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Format;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Operator;
import com.lesconstructionssapete.stempyerpserver.platform.web.ActionParam;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.FactBox;
import com.lesconstructionssapete.stempyerpserver.platform.web.Link;
import com.lesconstructionssapete.stempyerpserver.platform.web.Report;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * A customer's balance (docs/ARCHITECTURE.md §33.15 step 7): what they owe
 * against their credit limit, in the base currency, as a report opened from
 * the customer or an invoice (a FactBox on each), with their open ledger
 * entries behind it.
 */
final class CustomerBalanceController {

  private final CustomerCreditService service;
  private final EntityEndpoints entities;

  CustomerBalanceController(CustomerCreditService service, EntityEndpoints entities) {
    this.service = service;
    this.entities = entities;
  }

  void register(Routes routes) {
    entities.report(routes, Report.of("salesCustomerBalance", "/sales/reports/customer-balance")
        .permission(CustomerCreditService.READ)
        .param(ActionParam.reference("customerId", () -> Customer.DEF).required())
        .figuresOnly().hidden()
        .figure("balance", FieldType.DECIMAL, Format.MONEY).drillDown(openEntries())
        .figure("creditLimit", FieldType.DECIMAL, Format.MONEY)
        .figure("available", FieldType.DECIMAL, Format.MONEY)
        .figure("overdue", FieldType.DECIMAL, Format.MONEY)
        .figure("oldestDueDate", FieldType.DATE, null)
        .figure("openEntries", FieldType.LONG, null).drillDown(openEntries())
        .figure("paymentDays", FieldType.LONG, null)
        .currency("currency")
        .data((rc, p) -> service.balance(rc, p.integer("customerId"))));
    entities.factbox(Customer.DEF, FactBox.report("customerBalance", Link.toReport("salesCustomerBalance")
        .param("customerId", Link.row("id"))));
    for (var invoice : List.of(SalesInvoice.DEF, PostedSalesInvoice.DEF)) {
      entities.factbox(invoice, FactBox.report("customerBalance", Link.toReport("salesCustomerBalance")
          .param("customerId", Link.row(SalesInvoice.CUSTOMER_ID.name()))));
    }
  }

  /** The customer's ledger entries not settled. */
  private static Link openEntries() {
    return Link.toList(CustomerLedgerEntry.DEF.name())
        .where(CustomerLedgerEntry.CUSTOMER_ID.name(), Operator.EQUALS, Link.param("customerId"))
        .where(CustomerLedgerEntry.OPEN_AMOUNT.name(), Operator.NOT_EQUALS, Link.value(0));
  }
}
