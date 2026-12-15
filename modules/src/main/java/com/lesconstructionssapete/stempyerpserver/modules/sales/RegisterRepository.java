package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterAmounts;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterEntry;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterLink;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** What the sales register writes (docs/ARCHITECTURE.md §28.12): entries and their links, never changed. */
public class RegisterRepository {

  public long insertEntry(UnitOfWork uow, long companyId, RegisterEntry e, Instant at, long userId) {
    RegisterAmounts a = e.amounts();
    return Jdbc.insert(uow, """
        INSERT INTO sales_register_entries (company_id, version, entry_date, source_type, source_id, source_no,
          customer_id, customer_order_id, customer_order_no, site_id, staff_id, gross_amount, discount_amount,
          net_amount, tax_amount, total, deposit_taken, deposit_applied, paid_amount, change_given, cash_rounding,
          on_account, created_at, created_by, updated_at, updated_by)
        VALUES (?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        companyId, e.entryDate(), e.sourceType().name(), e.sourceId(), e.sourceNo(), e.customerId(),
        e.customerOrderId(), e.customerOrderNo(), e.siteId(), e.staffId(), a.gross(), a.discount(), a.net(), a.tax(),
        a.total(), a.depositTaken(), a.depositApplied(), a.paid(), a.changeGiven(), a.cashRounding(), a.onAccount(),
        at, userId, at, userId);
  }

  public void insertLink(UnitOfWork uow, long companyId, long entryId, int lineNo, RegisterLink link, Instant at,
      long userId) {
    Jdbc.insert(uow, """
        INSERT INTO sales_register_links (company_id, version, entry_id, line_no, kind, target_id, target_no,
          created_at, created_by, updated_at, updated_by)
        VALUES (?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        companyId, entryId, lineNo, link.kind().name(), link.targetId(), link.targetNo(), at, userId, at, userId);
  }
}
