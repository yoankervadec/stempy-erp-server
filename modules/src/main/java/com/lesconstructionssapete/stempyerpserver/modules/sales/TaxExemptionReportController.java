package com.lesconstructionssapete.stempyerpserver.modules.sales;

import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxExemptionType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Format;
import com.lesconstructionssapete.stempyerpserver.platform.web.ActionParam;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.Link;
import com.lesconstructionssapete.stempyerpserver.platform.web.Report;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * GET /sales/reports/tax-exemptions?from&amp;to&amp;code   report salesTaxExemptions (and /export)
 *
 * <p>The posted documents with a tax exemption over a period (§19.7), each
 * row opening its document.
 */
final class TaxExemptionReportController {

  private final TaxExemptionReportService service;
  private final EntityEndpoints entities;

  TaxExemptionReportController(TaxExemptionReportService service, EntityEndpoints entities) {
    this.service = service;
    this.entities = entities;
  }

  void register(Routes routes) {
    entities.report(routes, Report.of("salesTaxExemptions", "/sales/reports/tax-exemptions")
        .permission(TaxExemptionReportService.READ)
        .param(ActionParam.date("from").required())
        .param(ActionParam.date("to").required().defaultWorkDate())
        .param(ActionParam.string("code").lookup(() -> TaxExemptionType.DEF, TaxExemptionType.CODE.name()))
        .rows("rows")
        .rowDrillDown(Link.toRecord(PostedSalesInvoice.DEF.name(), Link.row("id")))
        .column("invoiceNo", FieldType.STRING)
        .column("kind", FieldType.STRING)
        .column("invoiceDate", FieldType.DATE)
        .column("customerNo", FieldType.STRING)
        .column("customerName", FieldType.STRING)
        .column("holder", FieldType.STRING)
        .column("exemptionCode", FieldType.STRING)
        .column("exemptionNumber", FieldType.STRING)
        .column("baseSubtotal", FieldType.DECIMAL, Format.MONEY).summedAs("baseSubtotal")
        .totals("totals")
        .currency("currency")
        .data((rc, p) -> service.report(rc, p.date("from"), p.date("to"), p.string("code"))));
  }
}
