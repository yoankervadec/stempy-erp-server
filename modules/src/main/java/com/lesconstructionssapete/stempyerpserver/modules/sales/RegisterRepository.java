package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterAmounts;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterEntry;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.RegisterLink;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Insert;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/** What the sales register writes (docs/ARCHITECTURE.md §28.12): entries and their links, never changed. */
public class RegisterRepository {

  public long insertEntry(UnitOfWork uow, long companyId, RegisterEntry e, Instant at, long userId) {
    RegisterAmounts a = e.amounts();
    return Insert.into(SalesRegisterEntry.DEF)
        .set(SalesRegisterEntry.ENTRY_DATE, e.entryDate())
        .set(SalesRegisterEntry.SOURCE_TYPE, e.sourceType())
        .set(SalesRegisterEntry.SOURCE_ID, e.sourceId())
        .set(SalesRegisterEntry.SOURCE_NO, e.sourceNo())
        .set(SalesRegisterEntry.CUSTOMER_ID, e.customerId())
        .set(SalesRegisterEntry.CUSTOMER_ORDER_ID, e.customerOrderId())
        .set(SalesRegisterEntry.CUSTOMER_ORDER_NO, e.customerOrderNo())
        .set(SalesRegisterEntry.SITE_ID, e.siteId())
        .set(SalesRegisterEntry.STAFF_ID, e.staffId())
        .set(SalesRegisterEntry.GROSS_AMOUNT, a.gross())
        .set(SalesRegisterEntry.DISCOUNT_AMOUNT, a.discount())
        .set(SalesRegisterEntry.NET_AMOUNT, a.net())
        .set(SalesRegisterEntry.TAX_AMOUNT, a.tax())
        .set(SalesRegisterEntry.TOTAL, a.total())
        .set(SalesRegisterEntry.DEPOSIT_TAKEN, a.depositTaken())
        .set(SalesRegisterEntry.DEPOSIT_APPLIED, a.depositApplied())
        .set(SalesRegisterEntry.PAID_AMOUNT, a.paid())
        .set(SalesRegisterEntry.CHANGE_GIVEN, a.changeGiven())
        .set(SalesRegisterEntry.CASH_ROUNDING, a.cashRounding())
        .set(SalesRegisterEntry.ON_ACCOUNT, a.onAccount())
        .run(uow, new WriteContext(companyId, userId, at));
  }

  public void insertLink(UnitOfWork uow, long companyId, long entryId, int lineNo, RegisterLink link, Instant at,
      long userId) {
    Insert.into(SalesRegisterLink.DEF)
        .set(SalesRegisterLink.ENTRY_ID, entryId)
        .set(SalesRegisterLink.LINE_NO, (long) lineNo)
        .set(SalesRegisterLink.KIND, link.kind())
        .set(SalesRegisterLink.TARGET_ID, link.targetId())
        .set(SalesRegisterLink.TARGET_NO, link.targetNo())
        .run(uow, new WriteContext(companyId, userId, at));
  }
}
