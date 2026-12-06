package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.time.Clock;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.Approved;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.ChangeLineRow;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.ChangeRow;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.Conflict;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.FindConflictsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.LockPriceChangeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.LockPriceChangeOperation.Loaded;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.MarkPriceChangeApprovedOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.MarkPriceChangeCancelledOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentNumbers;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.NumberRequest;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Approves and cancels price changes (docs/ARCHITECTURE.md §32.4), each in one
 * transaction under the change's lock.
 *
 * <p>
 * Approve (a draft): at least one line, every product still there, a date not
 * past, no other approved change of the same date for one of its products
 * (409 CONFLICTING_CHANGE); then its gapless number PC-000001, APPROVED, and
 * applied at once when the date is today.
 *
 * <p>
 * Cancel (an approved change, before its date came): CANCELLED, nothing took
 * effect. An applied change is undone by another change.
 */
public class PriceChangeApprovalService {

  public static final String DOCUMENT_TYPE = "pricing.price-change";
  public static final String APPROVE_PERMISSION = "pricing.priceChange.approve";

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final ItemsApi items;
  private final DocumentNumbers numbers;
  private final Clock clock;
  private final LockPriceChangeOperation lockChange;
  private final FindConflictsOperation findConflicts;
  private final MarkPriceChangeApprovedOperation markApproved;
  private final MarkPriceChangeCancelledOperation markCancelled;
  private final PriceChangeApplyService applier;

  PriceChangeApprovalService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, ItemsApi items,
      DocumentNumbers numbers, Clock clock, LockPriceChangeOperation lockChange, FindConflictsOperation findConflicts,
      MarkPriceChangeApprovedOperation markApproved, MarkPriceChangeCancelledOperation markCancelled,
      PriceChangeApplyService applier) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.items = items;
    this.numbers = numbers;
    this.clock = clock;
    this.lockChange = lockChange;
    this.findConflicts = findConflicts;
    this.markApproved = markApproved;
    this.markCancelled = markCancelled;
    this.applier = applier;
  }

  /** @param expectedVersion the version the caller last read; null for the change as it stands */
  public void approve(RequestContext rc, long changeId, Long expectedVersion) {
    permissions.require(rc, APPROVE_PERMISSION);
    uowFactory.execute(uow -> {
      approve(uow, rc, changeId, expectedVersion);
      return null;
    });
  }

  /** @param expectedVersion the version the caller last read; null for the change as it stands */
  public void cancel(RequestContext rc, long changeId, Long expectedVersion) {
    permissions.require(rc, APPROVE_PERMISSION);
    uowFactory.execute(uow -> {
      Loaded loaded = lock(uow, rc, changeId, expectedVersion);
      if (!PriceChangeStatus.APPROVED.name().equals(loaded.change().status())) {
        throw new ConflictException("NOT_APPROVED", "Only an approved change waiting for its date can be cancelled");
      }
      markCancelled.execute(uow, new MarkPriceChangeCancelledOperation.Input(rc.companyId(), changeId,
          clock.instant(), rc.userId(), rc.requestId()));
      return null;
    });
  }

  private void approve(UnitOfWork uow, RequestContext rc, long changeId, Long expectedVersion) {
    Loaded loaded = lock(uow, rc, changeId, expectedVersion);
    ChangeRow change = loaded.change();
    List<ChangeLineRow> lines = loaded.lines();
    if (!PriceChangeStatus.DRAFT.name().equals(change.status())) {
      throw new ConflictException("NOT_A_DRAFT", "The price change is already approved");
    }
    if (lines.isEmpty()) {
      throw ValidationFailedException.field(PriceChangeService.LINES, "NO_LINES",
          "a price change needs at least one line");
    }
    Validation v = Validation.check();
    if (change.effectiveDate().isBefore(rc.today())) {
      v.add(PriceChange.EFFECTIVE_DATE.name(), "DATE_IN_PAST", "the date is past: prices already charged don't change",
          Validation.params("today", rc.today().toString()));
    }
    List<Long> productIds = lines.stream().map(ChangeLineRow::productId).toList();
    Map<Long, ProductInfo> products = items.products(uow, rc.companyId(), productIds);
    for (int i = 0; i < lines.size(); i++) {
      if (!products.containsKey(lines.get(i).productId())) {
        v.add(PriceChangeService.LINES + "[" + i + "]." + PriceChangeLine.PRODUCT_ID.name(), "NOT_FOUND",
            "the product no longer exists");
      }
    }
    v.throwIfInvalid();
    List<Conflict> conflicts = findConflicts.execute(uow, new FindConflictsOperation.Input(rc.companyId(), changeId,
        change.effectiveDate(), productIds));
    if (!conflicts.isEmpty()) {
      Conflict c = conflicts.get(0);
      String productNo = products.get(c.productId()).productNo();
      throw (ConflictException) new ConflictException("CONFLICTING_CHANGE", "Price change " + c.changeNo()
          + " already changes " + productNo + " on that date: cancel it or choose another date")
          .param("changeNo", c.changeNo()).param("productNo", productNo);
    }

    String changeNo = numbers.next(uow, NumberRequest.of(rc.companyId(), DOCUMENT_TYPE));
    markApproved.execute(uow, new MarkPriceChangeApprovedOperation.Input(new Approved(changeId, rc.companyId(),
        change.version(), changeNo, clock.instant(), rc.userId()), rc.requestId()));
    if (!change.effectiveDate().isAfter(rc.today())) {
      ChangeRow approved = new ChangeRow(change.id(), change.companyId(), change.version() + 1,
          PriceChangeStatus.APPROVED.name(), changeNo, change.effectiveDate());
      applier.apply(uow, new Loaded(approved, lines), rc.userId(), rc.requestId());
    }
  }

  private Loaded lock(UnitOfWork uow, RequestContext rc, long changeId, Long expectedVersion) {
    Loaded loaded = lockChange.execute(uow, new LockPriceChangeOperation.Input(rc.companyId(), changeId))
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "priceChange not found"));
    if (expectedVersion != null && expectedVersion != loaded.change().version()) {
      throw new ConflictException("VERSION_CONFLICT", "priceChange was changed by someone else; reload and retry");
    }
    return loaded;
  }
}
