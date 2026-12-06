package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingRepository.ChangeLineRow;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.LockPriceChangeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.operations.LockPriceChangeOperation.Loaded;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * A draft price change's fill actions (docs/ARCHITECTURE.md §32.4), each in
 * one transaction under the change's lock, saved as an edit of the draft would
 * be (DocumentEndpoints.update: calculate, validation, audit, version).
 *
 * <ul>
 * <li>addCategory: a line per enabled product of the category not on the
 * change yet, by product number, at the price it would replace (calculate
 * fills a line without a new price so); 422 NO_PRODUCTS when there is
 * none.</li>
 * <li>adjustPrices: on every line, or the category's, the new price from the
 * current one raised by a percentage, then brought to an ending (.99) in a
 * direction; with no percentage, the new price as it is brought to the
 * ending. 422 NO_LINES when no line matches.</li>
 * </ul>
 * Both need pricing.priceChange.update and a draft (409 NOT_A_DRAFT).
 */
public class PriceChangeFillService {

  public static final String UPDATE_PERMISSION = PricingModule.CHANGE_PERMISSION + ".update";

  private static final String LINE_ID = PriceChangeLine.DEF.id().name();
  private static final String PRODUCT_ID = PriceChangeLine.PRODUCT_ID.name();
  private static final String NEW_PRICE = PriceChangeLine.NEW_PRICE.name();

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final DocumentEndpoints documents;
  private final Document changes;
  private final ItemsApi items;
  private final PriceChangeService rules;
  private final LockPriceChangeOperation lockChange;

  PriceChangeFillService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, DocumentEndpoints documents,
      Document changes, ItemsApi items, PriceChangeService rules, LockPriceChangeOperation lockChange) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.documents = documents;
    this.changes = changes;
    this.items = items;
    this.rules = rules;
    this.lockChange = lockChange;
  }

  public void addCategory(RequestContext rc, long changeId, JsonNode body) {
    permissions.require(rc, UPDATE_PERMISSION);
    PriceChangeFillForm.AddCategory form = PriceChangeFillForm.addCategory(body);
    uowFactory.execute(uow -> {
      Loaded loaded = lockDraft(uow, rc, changeId, form.version());
      Set<Long> onChange = loaded.lines().stream().map(ChangeLineRow::productId).collect(Collectors.toSet());
      List<Map<String, Object>> lines = kept(loaded);
      int added = 0;
      for (long productId : items.productIdsInCategory(uow, rc.companyId(), form.productCategoryId(),
          DocumentEndpoints.MAX_LINES)) {
        if (!onChange.contains(productId)) {
          lines.add(Map.of(PRODUCT_ID, productId));
          added++;
        }
      }
      if (added == 0) {
        throw ValidationFailedException.field(PriceChangeFillForm.CATEGORY, "NO_PRODUCTS",
            "the category has no enabled product that isn't on the change already");
      }
      save(uow, rc, loaded, lines);
      return null;
    });
  }

  public void adjustPrices(RequestContext rc, long changeId, JsonNode body) {
    permissions.require(rc, UPDATE_PERMISSION);
    PriceChangeFillForm.Adjust form = PriceChangeFillForm.adjust(body);
    uowFactory.execute(uow -> {
      Loaded loaded = lockDraft(uow, rc, changeId, form.version());
      Map<Long, ProductInfo> products = items.products(uow, rc.companyId(),
          loaded.lines().stream().map(ChangeLineRow::productId).toList());
      Map<Long, BigDecimal> current = form.percent() == null ? Map.of()
          : rules.currentPrices(uow, rc.companyId(), products, loaded.change().effectiveDate(), changeId);
      List<Map<String, Object>> lines = new ArrayList<>();
      int adjusted = 0;
      for (ChangeLineRow line : loaded.lines()) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put(LINE_ID, line.id());
        ProductInfo p = products.get(line.productId());
        boolean selected = p != null
            && (form.productCategoryId() == null || form.productCategoryId() == p.productCategoryId());
        BigDecimal price = !selected ? null
            : form.percent() == null ? line.newPrice()
            : current.get(line.productId()) == null ? null
            : PriceMath.byPercent(current.get(line.productId()), form.percent());
        if (price != null) {
          if (form.ending() != null) {
            price = PriceMath.withEnding(price, form.ending(), form.rounding());
          }
          out.put(NEW_PRICE, price.max(BigDecimal.ZERO));
          adjusted++;
        }
        lines.add(out);
      }
      if (adjusted == 0) {
        throw ValidationFailedException.field(form.productCategoryId() == null ? PriceChangeService.LINES
            : PriceChangeFillForm.CATEGORY, "NO_LINES", "no line to adjust");
      }
      save(uow, rc, loaded, lines);
      return null;
    });
  }

  /** The change's lines as they are: each by its id, nothing changed. */
  private static List<Map<String, Object>> kept(Loaded loaded) {
    List<Map<String, Object>> out = new ArrayList<>();
    loaded.lines().forEach(l -> out.add(Map.of(LINE_ID, l.id())));
    return out;
  }

  private void save(UnitOfWork uow, RequestContext rc, Loaded loaded, List<Map<String, Object>> lines) {
    Map<String, Object> body = new LinkedHashMap<>();
    body.put(PriceChange.DEF.versionField().name(), loaded.change().version());
    body.put(PriceChangeService.LINES, lines);
    documents.update(uow, rc, changes, loaded.change().id(), body);
  }

  private Loaded lockDraft(UnitOfWork uow, RequestContext rc, long changeId, Long expectedVersion) {
    Loaded loaded = lockChange.execute(uow, new LockPriceChangeOperation.Input(rc.companyId(), changeId))
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "priceChange not found"));
    if (expectedVersion != null && expectedVersion != loaded.change().version()) {
      throw new ConflictException("VERSION_CONFLICT", "priceChange was changed by someone else; reload and retry");
    }
    if (!PriceChangeStatus.DRAFT.name().equals(loaded.change().status())) {
      throw new ConflictException("NOT_A_DRAFT", "Only a draft price change can be filled");
    }
    return loaded;
  }
}
