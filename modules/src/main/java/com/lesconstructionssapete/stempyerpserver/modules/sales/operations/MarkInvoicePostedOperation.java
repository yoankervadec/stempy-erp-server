package com.lesconstructionssapete.stempyerpserver.modules.sales.operations;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.PostedSalesInvoice;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.LineTaxRow;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.Posted;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Writes a posting: the draft moved to the posted tables with what posting
 * set (number, rate, bill-to copy, journal entry, the totals as recalculated,
 * §28.12), each line's tax, the tax snapshots, and the audit entry POSTED on
 * the posted invoice. The caller holds the draft's lock.
 */
public class MarkInvoicePostedOperation implements Operation<MarkInvoicePostedOperation.Input, Void> {

  public static final String POSTED = "POSTED";

  /**
   * @param lineTaxes line id -> its tax, every line
   * @param snapshots one row per line and rate
   * @param credited  line id -> a RETURN credit's unit price and amount as
   *                  posting priced them (§28.7)
   */
  public record Input(Posted posted, Map<Long, BigDecimal> lineTaxes, List<LineTaxRow> snapshots,
      Map<Long, SalesRepository.CreditedAmount> credited, String requestId) {
  }

  private final SalesRepository sales;
  private final AuditLog audit;

  public MarkInvoicePostedOperation(SalesRepository sales, AuditLog audit) {
    this.sales = sales;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    Posted p = in.posted();
    if (sales.movePosted(uow, p) != 1) {
      throw new IllegalStateException("Invoice " + p.id() + " changed while it was being posted under its lock");
    }
    in.credited().forEach((line, c) -> sales.updateCreditedAmount(uow, line, c.unitPrice(), c.amount()));
    in.lineTaxes().forEach((line, tax) -> sales.updateLineTax(uow, line, tax));
    in.snapshots().forEach(row -> sales.insertLineTax(uow, p.companyId(), row, p.postedBy(), p.postedAt()));

    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(PostedSalesInvoice.INVOICE_NO.name(), new FieldChange(null, p.invoiceNo()));
    changes.put(PostedSalesInvoice.STATUS.name(), new FieldChange("DRAFT", "POSTED"));
    changes.put(PostedSalesInvoice.TOTAL.name(), new FieldChange(null, p.total().toPlainString()));
    changes.put(PostedSalesInvoice.EXCHANGE_RATE.name(), new FieldChange(null, p.exchangeRate().toPlainString()));
    changes.put(PostedSalesInvoice.JOURNAL_ENTRY_ID.name(), new FieldChange(null, p.journalEntryId()));
    audit.record(uow, new AuditEntry(PostedSalesInvoice.DEF.name(), p.id(), p.companyId(), POSTED, p.postedBy(),
        in.requestId(), p.postedAt(), changes));
    return null;
  }
}
