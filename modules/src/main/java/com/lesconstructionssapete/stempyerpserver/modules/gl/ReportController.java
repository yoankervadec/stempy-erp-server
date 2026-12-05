package com.lesconstructionssapete.stempyerpserver.modules.gl;

import com.lesconstructionssapete.stempyerpserver.modules.gl.ReportService.DimensionFilter;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Format;
import com.lesconstructionssapete.stempyerpserver.platform.web.ActionParam;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.Link;
import com.lesconstructionssapete.stempyerpserver.platform.web.Report;
import com.lesconstructionssapete.stempyerpserver.platform.web.ReportParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * GL reports (docs/API_GUIDE.md, "General ledger"), gl.report.read, served by
 * the platform from their data (docs/ARCHITECTURE.md §29.2):
 *
 * <pre>
 * GET /gl/reports/trial-balance?from=&amp;to=[&amp;dimension=&amp;value=][&amp;includeZero=true]
 * GET /gl/reports/account-ledger?accountNo=&amp;from=&amp;to=[&amp;dimension=&amp;value=]
 * GET {either}/export?format=csv|xlsx&amp;...   the same report as a file
 * </pre>
 */
public class ReportController {

  private final ReportService service;
  private final EntityEndpoints entities;

  public ReportController(ReportService service, EntityEndpoints entities) {
    this.service = service;
    this.entities = entities;
  }

  public void register(Routes routes) {
    entities.report(routes, trialBalance());
    entities.report(routes, accountLedger());
  }

  /** The trial balance (§22.6), for the generic report page (docs/ARCHITECTURE.md §23.11). */
  Report trialBalance() {
    return Report.of("glTrialBalance", "/gl/reports/trial-balance")
        .permission(ReportService.READ)
        .param(ActionParam.date("from").required())
        .param(ActionParam.date("to").required().defaultWorkDate())
        .param(ActionParam.bool("includeZero"))
        .param(ActionParam.string("dimension").lookup(() -> Dimension.DEF, "code"))
        .param(ActionParam.string("value").lookup(() -> DimensionValue.DEF, "code")
            .lookupWhere("dimension.code", "dimension"))
        .rows("rows").level("level").emphasis("isHeading")
        // a row, or any of its amounts, opens the account's ledger for the same range and filter (§23.15 C10)
        .rowDrillDown(ledgerOfRow())
        .column("accountNo", FieldType.STRING)
        .column("name", FieldType.STRING)
        .column("accountType", FieldType.enumOf(AccountType.class))
        .column("amounts.opening", FieldType.DECIMAL, Format.MONEY).summedAs("opening").drillDown(ledgerOfRow())
        .column("amounts.debits", FieldType.DECIMAL, Format.MONEY).summedAs("debits").drillDown(ledgerOfRow())
        .column("amounts.credits", FieldType.DECIMAL, Format.MONEY).summedAs("credits").drillDown(ledgerOfRow())
        .column("amounts.closing", FieldType.DECIMAL, Format.MONEY).summedAs("closing").drillDown(ledgerOfRow())
        .totals("totals")
        .currency("currency")
        .data((rc, p) -> service.trialBalance(rc, p.date("from"), p.date("to"), filter(p), p.bool("includeZero")));
  }

  /** One account's lines with a running balance (§22.6). */
  Report accountLedger() {
    return Report.of("glAccountLedger", "/gl/reports/account-ledger")
        .permission(ReportService.READ)
        .param(ActionParam.string("accountNo").required().lookup(() -> Account.DEF, "accountNo")
            .lookupWhereValue("isHeading", false)) // a heading has no lines (HEADING_ACCOUNT)
        .param(ActionParam.date("from").required())
        .param(ActionParam.date("to").required().defaultWorkDate())
        .param(ActionParam.string("dimension").lookup(() -> Dimension.DEF, "code"))
        .param(ActionParam.string("value").lookup(() -> DimensionValue.DEF, "code")
            .lookupWhere("dimension.code", "dimension"))
        .figure("opening", FieldType.DECIMAL, Format.MONEY)
        .figure("debits", FieldType.DECIMAL, Format.MONEY)
        .figure("credits", FieldType.DECIMAL, Format.MONEY)
        .figure("closing", FieldType.DECIMAL, Format.MONEY)
        .rows("lines")
        // a line opens its journal entry; its source number, the document that posted it (§23.15 C10)
        .rowDrillDown(Link.toRecord(JournalEntry.DEF.name(), Link.row("entryId")))
        .column("postingDate", FieldType.DATE)
        .column("entryNo", FieldType.STRING)
        .column("description", FieldType.STRING)
        .column("sourceNo", FieldType.STRING)
        .drillDown(Link.toSource(Link.row("sourceType"), Link.row("sourceId")))
        .column("debit", FieldType.DECIMAL, Format.MONEY)
        .column("credit", FieldType.DECIMAL, Format.MONEY)
        .column("balance", FieldType.DECIMAL, Format.MONEY)
        .currency("currency")
        .data((rc, p) -> service.accountLedger(rc, p.string("accountNo"), p.date("from"), p.date("to"), filter(p)));
  }

  /**
   * The account ledger of a trial balance row, same range and dimension
   * filter; not on a heading, whose amounts are its sub-accounts' (the ledger
   * refuses it: HEADING_ACCOUNT).
   */
  private static Link ledgerOfRow() {
    return Link.toReport("glAccountLedger")
        .param("accountNo", Link.row("accountNo"))
        .param("from", Link.param("from"))
        .param("to", Link.param("to"))
        .param("dimension", Link.param("dimension"))
        .param("value", Link.param("value"))
        .unless("isHeading");
  }

  private static DimensionFilter filter(ReportParams p) {
    String dimension = p.string("dimension");
    String value = p.string("value");
    return dimension == null && value == null ? ReportService.noFilter() : new DimensionFilter(dimension, value);
  }
}
