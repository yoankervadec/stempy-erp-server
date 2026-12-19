package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.JournalEntryRequest;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GeneralLedgerApi.LineRequest;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.EntryType;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.Movement;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.PostedMovement;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.PostingRequest;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.PostingResult;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryJournalRepository.CategoryAccounts;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryJournalRepository.JournalLineRow;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryJournalRepository.JournalRow;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryJournalRepository.Posted;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryJournalRepository.PostingSetup;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.LoadPostingSetupOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.LockJournalOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.MarkJournalPostedOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.operations.MarkJournalPostedOperation.PostedLine;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi.ProductInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentNumbers;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.NumberRequest;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Posts a draft inventory journal (docs/ARCHITECTURE.md §30.8, §30.9), in one
 * transaction: lock it, find the accounts its lines post to in the setup,
 * take its gapless number, move the stock through InventoryApi (every line
 * checked and costed there), post one GL entry with the costs, then write the
 * posting and audit it. Anything refused rolls back everything, the number
 * and the stock included.
 *
 * <p>
 * An OPENING line is incoming stock against the opening balance account; an
 * ADJUSTMENT line brings stock in or takes it out against the adjustment
 * account. Accounts are the product category's in the setup, else the
 * setup's. A journal that moved no value (everything at a zero cost) posts no
 * GL entry.
 */
public class InventoryJournalPostingService {

  public static final String DOCUMENT_TYPE = "inventory.journal";
  public static final String POST_PERMISSION = "inventory.journal.post";

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final ItemsApi items;
  private final InventoryApi inventory;
  private final GeneralLedgerApi generalLedger;
  private final DocumentNumbers numbers;
  private final Clock clock;
  private final LockJournalOperation lockJournal;
  private final LoadPostingSetupOperation loadSetup;
  private final MarkJournalPostedOperation markPosted;

  public InventoryJournalPostingService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, ItemsApi items,
      InventoryApi inventory, GeneralLedgerApi generalLedger, DocumentNumbers numbers, Clock clock,
      LockJournalOperation lockJournal, LoadPostingSetupOperation loadSetup, MarkJournalPostedOperation markPosted) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.items = items;
    this.inventory = inventory;
    this.generalLedger = generalLedger;
    this.numbers = numbers;
    this.clock = clock;
    this.lockJournal = lockJournal;
    this.loadSetup = loadSetup;
    this.markPosted = markPosted;
  }

  /** The accounts one line posts to; cogs may be null (needed only for an adjustment). */
  private record LineAccounts(Long inventory, Long other, Long cogs) {
  }

  /**
   * @param expectedVersion the version the caller last read; null to post
   *                        the journal as it stands
   */
  public void post(RequestContext rc, long journalId, Long expectedVersion) {
    permissions.require(rc, POST_PERMISSION);
    uowFactory.execute(uow -> {
      post(uow, rc, journalId, expectedVersion);
      return null;
    });
  }

  private void post(UnitOfWork uow, RequestContext rc, long journalId, Long expectedVersion) {
    long companyId = rc.companyId();
    var loaded = lockJournal.execute(uow, new LockJournalOperation.Input(companyId, journalId))
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "inventoryJournal not found"));
    JournalRow journal = loaded.journal();
    List<JournalLineRow> lines = loaded.lines();
    if (journal.status() != JournalStatus.DRAFT) {
      throw new ConflictException("ALREADY_POSTED", "The journal is already posted");
    }
    if (expectedVersion != null && expectedVersion != journal.version()) {
      throw new ConflictException("VERSION_CONFLICT", "inventoryJournal was changed by someone else; reload and retry");
    }
    if (lines.isEmpty()) {
      throw ValidationFailedException.field(InventoryJournalService.LINES, "NO_LINES",
          "a journal needs at least one line");
    }

    // 1. the accounts each line posts to (cost of goods sold only if an adjustment needs it, below)
    PostingSetup setup = loadSetup.execute(uow, companyId).orElse(null);
    Set<Long> productIds = new LinkedHashSet<>();
    lines.forEach(l -> productIds.add(l.productId()));
    Map<Long, ProductInfo> products = items.products(uow, companyId, productIds);
    Set<String> missing = new LinkedHashSet<>();
    List<LineAccounts> accounts = new ArrayList<>();
    for (JournalLineRow line : lines) {
      LineAccounts a = accounts(setup, products.get(line.productId()), line.lineType());
      if (a.inventory() == null) {
        missing.add(InventorySetup.INVENTORY_ACCOUNT_ID.name());
      }
      if (a.other() == null) {
        missing.add(opening(line) ? InventorySetup.OPENING_ACCOUNT_ID.name()
            : InventorySetup.ADJUSTMENT_ACCOUNT_ID.name());
      }
      accounts.add(a);
    }
    throwIfMissing(missing);

    // 2. the number (gapless), then the stock: every line checked and costed by the ledger
    String journalNo = numbers.next(uow, NumberRequest.of(companyId, DOCUMENT_TYPE));
    PostingRequest request = PostingRequest.of(journal.postingDate(), DOCUMENT_TYPE, journalId, journalNo);
    for (JournalLineRow line : lines) {
      EntryType type = opening(line) ? EntryType.OPENING
          : line.quantity().signum() >= 0 ? EntryType.POSITIVE_ADJ : EntryType.NEGATIVE_ADJ;
      // in the stock unit: the line's quantity and cost through the conversion it was made with (§33.17)
      request = request.movement(new Movement(type, line.productId(), line.locationId(), line.stockQuantity(),
          line.stockUnitCost(), null, line.id()));
    }
    PostingResult moved;
    try {
      moved = inventory.post(uow, rc, request);
    } catch (ValidationFailedException e) {
      throw asLines(e);
    }

    // 3. one GL entry for the whole journal
    StockJournalEntry gl = new StockJournalEntry();
    BigDecimal total = BigDecimal.ZERO;
    Map<Long, PostedLine> postedLines = new LinkedHashMap<>();
    List<Long> entryIds = new ArrayList<>();
    for (int i = 0; i < lines.size(); i++) {
      PostedMovement m = moved.movements().get(i);
      LineAccounts a = accounts.get(i);
      if (m.adjustment().signum() != 0 && a.cogs() == null) {
        missing.add(InventorySetup.COGS_ACCOUNT_ID.name());
        continue;
      }
      gl.add(a.inventory(), a.other(), a.cogs(), m.cost(), m.adjustment());
      BigDecimal amount = m.cost().add(m.adjustment());
      total = total.add(amount);
      postedLines.put(lines.get(i).id(), new PostedLine(amount, m.entryId()));
      entryIds.add(m.entryId());
    }
    throwIfMissing(missing);
    Long journalEntryId = null;
    Map<Long, BigDecimal> net = gl.lines();
    if (!net.isEmpty()) {
      String description = "Inventory journal " + journalNo
          + (journal.description() == null ? "" : " - " + journal.description());
      JournalEntryRequest entry = JournalEntryRequest.of(journal.postingDate(),
          description.length() > 255 ? description.substring(0, 255) : description)
          .source(DOCUMENT_TYPE, journalId, journalNo);
      for (Map.Entry<Long, BigDecimal> e : net.entrySet()) {
        entry = entry.line(e.getValue().signum() > 0 ? LineRequest.debit(e.getKey(), e.getValue())
            : LineRequest.credit(e.getKey(), e.getValue().negate()));
      }
      try {
        journalEntryId = generalLedger.post(uow, rc, entry).id();
      } catch (ValidationFailedException e) {
        // an account of the setup that no longer takes postings: not a field of the journal
        List<String> problems = e.fieldErrors().stream().map(FieldError::code).distinct().toList();
        throw (ConflictException) new ConflictException("JOURNAL_ENTRY_REFUSED",
            "The general ledger refused the journal's entry (" + String.join(", ", problems)
                + "): check the inventory setup's accounts").param("problems", problems);
      }
      inventory.recordJournalEntry(uow, companyId, entryIds, journalEntryId);
    }

    // 4. the posting itself
    Instant now = clock.instant();
    markPosted.execute(uow, new MarkJournalPostedOperation.Input(new Posted(journalId, companyId,
        journal.version(), journalNo, total, now, rc.userId(), journalEntryId), postedLines, rc.requestId()));
  }

  private static boolean opening(JournalLineRow line) {
    return line.lineType() == JournalLineType.OPENING;
  }

  /** The category's account, else the setup's; null where neither has one. */
  private static LineAccounts accounts(PostingSetup setup, ProductInfo product, JournalLineType lineType) {
    if (setup == null) {
      return new LineAccounts(null, null, null);
    }
    CategoryAccounts c = product == null ? null : setup.byCategory().get(product.productCategoryId());
    Long inventoryAccount = c != null && c.inventoryAccountId() != null ? c.inventoryAccountId()
        : setup.inventoryAccountId();
    Long cogs = c != null && c.cogsAccountId() != null ? c.cogsAccountId() : setup.cogsAccountId();
    Long other = lineType == JournalLineType.OPENING ? setup.openingAccountId()
        : c != null && c.adjustmentAccountId() != null ? c.adjustmentAccountId() : setup.adjustmentAccountId();
    return new LineAccounts(inventoryAccount, other, cogs);
  }

  private static void throwIfMissing(Set<String> missing) {
    if (!missing.isEmpty()) {
      throw (ConflictException) new ConflictException("INVENTORY_SETUP_INCOMPLETE",
          "The inventory setup lacks the accounts this journal posts to: " + String.join(", ", missing))
          .param("missing", List.copyOf(missing));
    }
  }

  /** The ledger's movements[i] are the journal's lines[i]. */
  private static ValidationFailedException asLines(ValidationFailedException e) {
    List<FieldError> errors = new ArrayList<>();
    for (FieldError fe : e.fieldErrors()) {
      String field = fe.field().startsWith("movements")
          ? InventoryJournalService.LINES + fe.field().substring("movements".length())
          : fe.field();
      errors.add(new FieldError(field, fe.code(), fe.message(), fe.params()));
    }
    return new ValidationFailedException(e.getMessage(), errors);
  }
}
