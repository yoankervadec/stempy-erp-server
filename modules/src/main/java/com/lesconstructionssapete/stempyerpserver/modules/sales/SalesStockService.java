package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.EntryType;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.LocationInfo;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.Movement;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.PostedMovement;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.PostingRequest;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.PostingResult;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.StockAccounts;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.CreditedLine;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingInvoice;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesRepository.PostingLine;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCreditedLinesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordLineStockOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.RecordLineStockOperation.LineStock;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The stock side of posting a sales invoice or credit note
 * (docs/ARCHITECTURE.md §30.8, §30.9, §30.11 step 6), in the posting's
 * transaction, in three steps:
 * <ol>
 * <li>{@link #plan}, before the number is taken: which lines move stock,
 * every refusal (422 and 409 INVENTORY_SETUP_INCOMPLETE), the accounts;</li>
 * <li>{@link #move}, once the number is known: the movements through
 * InventoryApi, and the entry's stock lines from their costs;</li>
 * <li>{@link #record}, once the GL entry is posted: the ledger linked to it,
 * each line's entry and cost.</li>
 * </ol>
 *
 * <p>
 * An invoice's lines of INVENTORY products take their quantity out of the
 * invoice's location (a SALE, at the location's average cost: cost of goods
 * sold debited, inventory credited). A credit note's lines of INVENTORY
 * products marked returnToStock bring it back to the credit note's location
 * (a SALE_RETURN, the mirror entry): at the cost the credited invoice line
 * left at when it names one, else at the location's average. Other lines
 * (services, non-inventory products, free text, credits of money only, a zero
 * quantity) move nothing. A document that moves nothing needs no location.
 */
public class SalesStockService {

  static final String INVENTORY_ACCOUNT = "inventoryAccountId";
  static final String COGS_ACCOUNT = "cogsAccountId";

  private final InventoryApi inventory;
  private final LoadCreditedLinesOperation loadCreditedLines;
  private final RecordLineStockOperation recordLineStock;

  public SalesStockService(InventoryApi inventory, LoadCreditedLinesOperation loadCreditedLines,
      RecordLineStockOperation recordLineStock) {
    this.inventory = inventory;
    this.loadCreditedLines = loadCreditedLines;
    this.recordLineStock = recordLineStock;
  }

  /** One line that moves stock. {@code index}: its position among the document's lines. */
  record StockLine(int index, PostingLine line, ProductInfo product, StockAccounts accounts, Long appliesToEntryId) {
  }

  /** What a document moves; empty: nothing (no location needed, no stock lines in the entry). */
  record Plan(boolean creditNote, Long locationId, List<StockLine> lines) {

    static final Plan NOTHING = new Plan(false, null, List.of());

    boolean isEmpty() {
      return lines.isEmpty();
    }
  }

  /** The movements written: the entry's stock lines (base currency, debit above zero) and each line's result. */
  record Moved(Map<Long, BigDecimal> stockByAccount, Map<Long, LineStock> byLine) {

    static final Moved NOTHING = new Moved(Map.of(), Map.of());
  }

  /**
   * Whether a line moves stock: an INVENTORY product, a quantity, and on a
   * credit note, returnToStock.
   */
  static boolean movesStock(ProductInfo product, boolean creditNote, boolean returnToStock, BigDecimal quantity) {
    return product != null && product.isInventory() && (!creditNote || returnToStock)
        && quantity != null && quantity.signum() != 0;
  }

  /**
   * What the document moves, checked. 422: {@code locationId}
   * LOCATION_REQUIRED, NOT_FOUND, LOCATION_DISABLED, LOCATION_NOT_SELLABLE
   * (an invoice sells from a sellable location); {@code lines[i].quantity}
   * MUST_BE_POSITIVE, RETURN_EXCEEDS_SOLD; {@code lines[i].creditedLineId}
   * NOT_A_LINE_OF_THE_INVOICE, CREDITED_LINE_OTHER_PRODUCT. 409
   * INVENTORY_SETUP_INCOMPLETE (param missing) when a category has no
   * inventory or cost of goods sold account.
   *
   * @param credited the invoice a credit note credits, locked by the caller;
   *                 null otherwise
   */
  Plan plan(UnitOfWork uow, long companyId, PostingInvoice invoice, List<PostingLine> lines,
      Map<Long, ProductInfo> products, PostingInvoice credited) {
    boolean creditNote = invoice.kind() == InvoiceKind.CREDIT_NOTE;
    Validation v = Validation.check();
    List<Integer> moving = new ArrayList<>();
    for (int i = 0; i < lines.size(); i++) {
      PostingLine l = lines.get(i);
      ProductInfo p = l.productId() == null ? null : products.get(l.productId());
      if (!movesStock(p, creditNote, l.returnToStock(), l.quantity())) {
        continue;
      }
      if (l.quantity().signum() < 0) {
        // stock comes back through a credit note only (decided 2026-12-14)
        v.add(at(i, SalesInvoiceLine.QUANTITY.name()), "MUST_BE_POSITIVE", "an inventory product's quantity must "
            + "be above zero: take stock back with a credit note");
        continue;
      }
      moving.add(i);
    }
    if (moving.isEmpty()) {
      v.throwIfInvalid();
      return Plan.NOTHING;
    }

    // the location: one for the whole document
    Long locationId = invoice.locationId();
    String locationField = SalesInvoice.LOCATION_ID.name();
    if (locationId == null) {
      v.add(locationField, "LOCATION_REQUIRED", "the location the stock "
          + (creditNote ? "comes back to" : "leaves from") + " is needed to post");
    } else {
      LocationInfo location = inventory.locations(uow, companyId, List.of(locationId)).get(locationId);
      if (location == null) {
        v.add(locationField, "NOT_FOUND", "no such location");
      } else if (!location.isEnabled()) {
        v.add(locationField, "LOCATION_DISABLED", "location " + location.code() + " is disabled",
            Validation.params("code", location.code()));
      } else if (!creditNote && !location.isSellable()) {
        v.add(locationField, "LOCATION_NOT_SELLABLE", "location " + location.code() + " doesn't sell",
            Validation.params("code", location.code()));
      }
    }

    // a credit note's lines that name the invoice line they credit: same product, no more than is left
    Map<Long, Long> appliesTo = new HashMap<>();
    if (creditNote) {
      Map<Long, CreditedLine> credits = credited == null ? Map.of()
          : loadCreditedLines.execute(uow, new LoadCreditedLinesOperation.Input(companyId, credited.id()));
      Map<Long, BigDecimal> returning = new HashMap<>();
      for (int i : moving) {
        PostingLine l = lines.get(i);
        if (l.creditedLineId() == null) {
          continue;
        }
        CreditedLine c = credits.get(l.creditedLineId());
        if (c == null) {
          v.add(at(i, SalesInvoiceLine.CREDITED_LINE_ID.name()), "NOT_A_LINE_OF_THE_INVOICE",
              "the line credited isn't a line of the credited invoice");
          continue;
        }
        if (!l.productId().equals(c.productId())) {
          v.add(at(i, SalesInvoiceLine.CREDITED_LINE_ID.name()), "CREDITED_LINE_OTHER_PRODUCT", "line " + c.lineNo()
              + " of the invoice is another product", Validation.params("lineNo", c.lineNo()));
          continue;
        }
        BigDecimal total = returning.merge(c.id(), l.quantity(), BigDecimal::add);
        BigDecimal remaining = c.quantity().subtract(c.returned());
        if (total.compareTo(remaining) > 0) {
          v.add(at(i, SalesInvoiceLine.QUANTITY.name()), "RETURN_EXCEEDS_SOLD", "only "
              + remaining.stripTrailingZeros().toPlainString() + " of line " + c.lineNo()
              + " remain to bring back", Validation.params("lineNo", c.lineNo(), "remaining", remaining));
        }
        if (c.inventoryEntryId() != null) {
          appliesTo.put(l.id(), c.inventoryEntryId());
        }
      }
    }
    v.throwIfInvalid();

    // the accounts, by product category
    Set<Long> categories = new LinkedHashSet<>();
    moving.forEach(i -> categories.add(products.get(lines.get(i).productId()).productCategoryId()));
    Map<Long, StockAccounts> accounts = inventory.stockAccounts(uow, companyId, categories);
    Set<String> missing = new LinkedHashSet<>();
    List<StockLine> out = new ArrayList<>();
    for (int i : moving) {
      PostingLine l = lines.get(i);
      ProductInfo p = products.get(l.productId());
      StockAccounts a = accounts.get(p.productCategoryId());
      if (a.inventoryAccountId() == null) {
        missing.add(INVENTORY_ACCOUNT);
      }
      if (a.cogsAccountId() == null) {
        missing.add(COGS_ACCOUNT);
      }
      out.add(new StockLine(i, l, p, a, appliesTo.get(l.id())));
    }
    if (!missing.isEmpty()) {
      throw (ConflictException) new ConflictException("INVENTORY_SETUP_INCOMPLETE",
          "The inventory setup lacks the accounts this document's stock posts to: " + String.join(", ", missing))
          .param("missing", List.copyOf(missing));
    }
    return new Plan(creditNote, locationId, out);
  }

  /**
   * Moves the planned stock, recorded as {@code sourceType} {@code sourceNo}.
   * InventoryApi's refusals come back on the document's lines; its 409s
   * (INSUFFICIENT_STOCK at a location that blocks, NO_COST) as they are.
   */
  /** The movement with its order line's reservation, when the invoice line posts one. */
  private static Movement reserved(Movement m, SalesPostingService.OrderLines order, long lineNo) {
    Long orderLineId = order == null ? null : order.byLineNo().get(lineNo);
    return orderLineId == null ? m : m.reservedFor(SalesOrderService.DOCUMENT_TYPE, order.orderId(), orderLineId);
  }

  Moved move(UnitOfWork uow, RequestContext rc, Plan plan, LocalDate date, String sourceType, long sourceId,
      String sourceNo) {
    return move(uow, rc, plan, date, sourceType, sourceId, sourceNo, null);
  }

  /**
   * As above; {@code order}, when the invoice posts a sales order's lines
   * (§33.8): each line's stock leaves with its order line's reservation
   * (Movement.reservedFor, §30.5).
   */
  Moved move(UnitOfWork uow, RequestContext rc, Plan plan, LocalDate date, String sourceType, long sourceId,
      String sourceNo, SalesPostingService.OrderLines order) {
    if (plan.isEmpty()) {
      return Moved.NOTHING;
    }
    PostingRequest request = PostingRequest.of(date, sourceType, sourceId, sourceNo);
    for (StockLine s : plan.lines()) {
      // in the product's stock unit (§33.17): a line keeps the conversion it was made with
      BigDecimal quantity = s.line().stockUnits();
      request = request.movement(plan.creditNote()
          ? Movement.of(EntryType.SALE_RETURN, s.product().id(), plan.locationId(), quantity)
              .appliesTo(s.appliesToEntryId()).sourceLine(s.line().id())
          : reserved(Movement.of(EntryType.SALE, s.product().id(), plan.locationId(), quantity.negate())
              .sourceLine(s.line().id()), order, s.line().lineNo()));
    }
    PostingResult result;
    try {
      result = inventory.post(uow, rc, request);
    } catch (ValidationFailedException e) {
      throw asLines(e, plan);
    }
    // what each line moved: the inventory's value by its cost (and, for stock filling stock sold below zero, the
    // adjustment), against the cost of goods sold (§30.9)
    Map<Long, BigDecimal> stock = new LinkedHashMap<>();
    Map<Long, LineStock> byLine = new LinkedHashMap<>();
    for (int k = 0; k < plan.lines().size(); k++) {
      StockLine s = plan.lines().get(k);
      PostedMovement m = result.movements().get(k);
      BigDecimal value = m.cost().add(m.adjustment());
      stock.merge(s.accounts().inventoryAccountId(), value, BigDecimal::add);
      stock.merge(s.accounts().cogsAccountId(), value.negate(), BigDecimal::add);
      byLine.put(s.line().id(), new LineStock(m.entryId(), m.cost().abs()));
    }
    stock.values().removeIf(amount -> amount.signum() == 0);
    return new Moved(stock, byLine);
  }

  /** The ledger names the GL entry that carries its value; each line its entry and cost. */
  void record(UnitOfWork uow, long companyId, Moved moved, long journalEntryId) {
    if (moved.byLine().isEmpty()) {
      return;
    }
    inventory.recordJournalEntry(uow, companyId,
        moved.byLine().values().stream().map(LineStock::entryId).toList(), journalEntryId);
    recordLineStock.execute(uow, moved.byLine());
  }

  private static String at(int i, String field) {
    return SalesInvoiceService.LINES + "[" + i + "]." + field;
  }

  /** The ledger's movements[k] are the document's lines[plan.lines[k].index]. */
  private static ValidationFailedException asLines(ValidationFailedException e, Plan plan) {
    List<FieldError> errors = new ArrayList<>();
    for (FieldError fe : e.fieldErrors()) {
      String field = fe.field();
      if (field.startsWith("movements[")) {
        int close = field.indexOf(']');
        int k = Integer.parseInt(field.substring("movements[".length(), close));
        field = SalesInvoiceService.LINES + "[" + plan.lines().get(k).index() + "]" + field.substring(close + 1);
      }
      errors.add(new FieldError(field, fe.code(), fe.message(), fe.params()));
    }
    return new ValidationFailedException(e.getMessage(), errors);
  }
}
