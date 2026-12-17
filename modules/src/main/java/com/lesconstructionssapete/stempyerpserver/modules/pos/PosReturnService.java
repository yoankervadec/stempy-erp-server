package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.ReceiptLine;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosReturnRepository.ReceiptRow;
import com.lesconstructionssapete.stempyerpserver.modules.pos.TillService.Till;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindReceiptForReturnOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.FindReturnDaysOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.operations.SearchReceiptsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.ReturnAsk;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.ReturnQuote;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The receipts a return at the till starts from (docs/ARCHITECTURE.md
 * §33.10, §33.15 step 5a): the company's completed transactions, of any of
 * its stores, and what each sale line of one may still bring back. The till
 * then sends the lines to POST /pos/carts/{id}/returns. Reads only; the
 * caller (PosCartController) checked pos.sale.make.
 */
public class PosReturnService {

  private final UnitOfWorkFactory uowFactory;
  private final TillService tills;
  private final SalesApi sales;
  private final SearchReceiptsOperation search;
  private final FindReceiptForReturnOperation findReceipt;
  private final FindReturnDaysOperation findReturnDays;

  public PosReturnService(UnitOfWorkFactory uowFactory, TillService tills, SalesApi sales,
      SearchReceiptsOperation search, FindReceiptForReturnOperation findReceipt,
      FindReturnDaysOperation findReturnDays) {
    this.uowFactory = uowFactory;
    this.tills = tills;
    this.sales = sales;
    this.search = search;
    this.findReceipt = findReceipt;
    this.findReturnDays = findReturnDays;
  }

  public record ReceiptView(long id, String receiptNo, LocalDate businessDate, Instant completedAt,
      DrawerViews.Ref store, DrawerViews.Ref register, PosCartService.CustomerRef customer, BigDecimal total,
      int lines) {
  }

  /**
   * @param remaining  what may still come back of it (0: all of it came back, or it can't)
   * @param refundable what bringing all of that back gives back, its taxes included
   */
  public record LineView(long id, long lineNo, long productId, String productNo, String description,
      BigDecimal quantity, BigDecimal lineAmount, BigDecimal taxAmount, BigDecimal remaining,
      BigDecimal refundable) {
  }

  /**
   * GET /pos/receipts?receiptNo=&customerId=&date=&total=&limit=: the
   * company's completed transactions, newest first (422 on a filter).
   */
  public Map<String, Object> search(RequestContext rc, String deviceKey, Function<String, String> query) {
    PosReturnRepository.ReceiptSearch form = ReceiptForms.receipts(query);
    return uowFactory.executeReadOnly(uow -> {
      tills.till(uow, rc, deviceKey, false);
      List<ReceiptView> data = search.execute(uow, new SearchReceiptsOperation.Input(rc.companyId(), form))
          .stream().map(PosReturnService::view).toList();
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("data", data);
      return out;
    });
  }

  /**
   * GET /pos/receipts/{id}: a completed transaction and its sale lines, each
   * with what may still come back (SalesApi.quoteReturns), and whether it is
   * past the till's store's return days (late: a return needs
   * pos.return.late). 404 NOT_FOUND.
   */
  public Map<String, Object> receipt(RequestContext rc, String deviceKey, long id) {
    return uowFactory.executeReadOnly(uow -> {
      Till till = tills.till(uow, rc, deviceKey, false);
      FindReceiptForReturnOperation.Output found = findReceipt.execute(uow,
          new FindReceiptForReturnOperation.Input(rc.companyId(), id))
          .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "Receipt " + id + " not found"));
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("receipt", view(found.receipt()));
      out.put("late", late(uow, rc, till, found.receipt()));
      out.put("lines", lines(uow, rc, found.lines()));
      return out;
    });
  }

  private boolean late(UnitOfWork uow, RequestContext rc, Till till, ReceiptRow receipt) {
    int days = findReturnDays.execute(uow, new FindReturnDaysOperation.Input(rc.companyId(),
        till.register().storeId())).orElse(0);
    LocalDate today = tills.openSession(uow, rc, till.register(), false).businessDate();
    return receipt.businessDate() != null && receipt.businessDate().plusDays(days).isBefore(today);
  }

  private List<LineView> lines(UnitOfWork uow, RequestContext rc, List<ReceiptLine> lines) {
    List<ReceiptLine> posted = lines.stream().filter(l -> l.postedLineId() != null).toList();
    // first what remains of each (an ask of 0), then what all of it gives back
    List<ReturnQuote> remains = posted.isEmpty() ? List.of() : sales.quoteReturns(uow, rc.companyId(),
        posted.stream().map(l -> new ReturnAsk(l.postedLineId(), BigDecimal.ZERO)).toList());
    List<ReturnQuote> quotes = new ArrayList<>(remains);
    List<Integer> left = new ArrayList<>();
    for (int i = 0; i < remains.size(); i++) {
      if (remains.get(i) != null && remains.get(i).remaining().signum() > 0) {
        left.add(i);
      }
    }
    if (!left.isEmpty()) {
      List<ReturnQuote> all = sales.quoteReturns(uow, rc.companyId(), left.stream().map(i -> new ReturnAsk(
          posted.get(i).postedLineId(), remains.get(i).remaining())).toList());
      for (int k = 0; k < left.size(); k++) {
        quotes.set(left.get(k), all.get(k));
      }
    }
    Map<Long, ReturnQuote> byLine = new LinkedHashMap<>();
    for (int i = 0; i < posted.size(); i++) {
      if (quotes.get(i) != null) {
        byLine.put(posted.get(i).id(), quotes.get(i));
      }
    }
    List<LineView> out = new ArrayList<>();
    for (ReceiptLine l : lines) {
      ReturnQuote q = byLine.get(l.id());
      BigDecimal remaining = q == null ? BigDecimal.ZERO : q.remaining();
      BigDecimal refundable = q == null || q.amount() == null ? BigDecimal.ZERO : q.amount().add(q.taxAmount());
      out.add(new LineView(l.id(), l.lineNo(), l.productId(), l.productNo(), l.description(), l.quantity(),
          DrawerViews.money(l.lineAmount()), DrawerViews.money(l.taxAmount()), remaining,
          DrawerViews.money(refundable)));
    }
    return out;
  }

  private static ReceiptView view(ReceiptRow r) {
    return new ReceiptView(r.id(), r.receiptNo(), r.businessDate(), r.completedAt(),
        new DrawerViews.Ref(r.storeId(), r.storeCode(), null), new DrawerViews.Ref(r.registerId(),
            r.registerCode(), null), r.customerId() == null ? null
                : new PosCartService.CustomerRef(r.customerId(), r.customerNo(), r.customerName()),
        DrawerViews.money(r.total()), r.lines());
  }
}
