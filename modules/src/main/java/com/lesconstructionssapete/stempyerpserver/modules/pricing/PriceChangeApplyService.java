package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.PriceUpdate;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.ChangeLineRow;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.ChangeRow;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.DueChange;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.PriceRow;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindDueChangesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindRegularPricesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.LockPriceChangeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.LockPriceChangeOperation.Loaded;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.MarkPriceChangeAppliedOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.MarkPriceChangeAppliedOperation.AppliedLine;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.WriteRegularPriceOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.JobContext;

/**
 * Makes approved price changes take effect (docs/ARCHITECTURE.md §32.4): for
 * each line, the regular price in force on the effective date is closed and
 * the new one written, the product's current price set (ItemsApi), and the
 * replaced price kept on the line; then the change is APPLIED. A product
 * deleted since approval is skipped.
 *
 * <p>
 * Called by approval when the date is today, in its transaction, and by the
 * job pricing.apply-price-changes for whatever came due, each change in a
 * transaction of its own, in date order, in its company's today.
 */
public class PriceChangeApplyService {

  public static final String JOB_KEY = "pricing.apply-price-changes";

  private final UnitOfWorkFactory uowFactory;
  private final ItemsApi items;
  private final Clock clock;
  private final FindRegularPricesOperation findRegular;
  private final WriteRegularPriceOperation writeRegular;
  private final MarkPriceChangeAppliedOperation markApplied;
  private final LockPriceChangeOperation lockChange;
  private final FindDueChangesOperation findDue;

  PriceChangeApplyService(UnitOfWorkFactory uowFactory, ItemsApi items, Clock clock,
      FindRegularPricesOperation findRegular, WriteRegularPriceOperation writeRegular,
      MarkPriceChangeAppliedOperation markApplied, LockPriceChangeOperation lockChange,
      FindDueChangesOperation findDue) {
    this.uowFactory = uowFactory;
    this.items = items;
    this.clock = clock;
    this.findRegular = findRegular;
    this.writeRegular = writeRegular;
    this.markApplied = markApplied;
    this.lockChange = lockChange;
    this.findDue = findDue;
  }

  /** Applies a change the caller locked and checked to be APPROVED and due. */
  void apply(UnitOfWork uow, Loaded loaded, long userId, String requestId) {
    ChangeRow change = loaded.change();
    long companyId = change.companyId();
    List<ChangeLineRow> lines = loaded.lines();
    List<Long> productIds = lines.stream().map(ChangeLineRow::productId).distinct().toList();
    Map<Long, ProductInfo> products = items.products(uow, companyId, productIds);
    Map<Long, PriceRow> before = findRegular.execute(uow,
        new FindRegularPricesOperation.Input(companyId, productIds, change.effectiveDate()));
    Instant now = clock.instant();
    Map<Long, AppliedLine> applied = new LinkedHashMap<>();
    for (ChangeLineRow line : lines) {
      ProductInfo product = products.get(line.productId());
      if (product == null) {
        applied.put(line.id(), new AppliedLine(null, null));
        continue;
      }
      BigDecimal replaced = before.get(line.productId()) instanceof PriceRow r ? r.unitPrice() : product.unitAmount();
      writeRegular.execute(uow, new WriteRegularPriceOperation.Input(companyId, line.productId(), line.newPrice(),
          product.priceUnitId(), change.effectiveDate(), change.id(), now, userId));
      items.setCurrentPrice(uow, new PriceUpdate(companyId, line.productId(), line.newPrice(), userId, requestId,
          now, change.changeNo()));
      applied.put(line.id(), new AppliedLine(replaced, PriceMath.changePercent(replaced, line.newPrice())));
    }
    markApplied.execute(uow, new MarkPriceChangeAppliedOperation.Input(companyId, change.id(), applied, now, userId,
        requestId));
  }

  /** The job: every approved change dated on or before its company's today, oldest first. */
  void applyDue(JobContext ctx) {
    // a day ahead of UTC covers every time zone; each change is then checked against its company's today
    LocalDate latest = LocalDate.now(clock.withZone(ZoneOffset.UTC)).plusDays(1);
    List<DueChange> due = uowFactory.executeReadOnly(uow -> findDue.execute(uow, latest));
    long userId = ctx.requestContext().userId();
    String requestId = ctx.requestContext().requestId();
    int count = 0;
    for (DueChange d : due) {
      ctx.throwIfCancelled();
      if (d.effectiveDate().isAfter(LocalDate.now(clock.withZone(zone(d.timeZone()))))) {
        continue;
      }
      boolean done = uowFactory.execute(uow -> lockChange.execute(uow,
          new LockPriceChangeOperation.Input(d.companyId(), d.id()))
          .filter(l -> l.change().status() == PriceChangeStatus.APPROVED)
          .map(l -> {
            apply(uow, l, userId, requestId);
            return true;
          }).orElse(false));
      if (done) {
        count++;
      }
    }
    ctx.setResultSummary(count + " price change(s) applied");
  }

  private static ZoneId zone(String id) {
    try {
      return id == null ? ZoneOffset.UTC : ZoneId.of(id);
    } catch (DateTimeException e) {
      return ZoneOffset.UTC;
    }
  }
}
