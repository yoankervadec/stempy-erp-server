package com.lesconstructionssapete.stempyerpserver.modules.gl;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Public API of the general ledger, published in the ServiceRegistry
 * (docs/ARCHITECTURE.md §22.7). Other modules post their journal entries
 * through it, in the transaction that saves their document:
 *
 * <pre>
 * JournalEntryRef je = generalLedger.post(uow, rc, JournalEntryRequest.of(invoiceDate, "Invoice " + invoiceNo)
 *     .source("sales.invoice", invoiceId, invoiceNo)
 *     .line(LineRequest.debit("1200", total).dimension("STORE", storeNo))
 *     .line(LineRequest.credit("4000", subtotal).dimension("STORE", storeNo))
 *     .line(LineRequest.credit("2310", gst)));
 * </pre>
 *
 * <ul>
 * <li>Accounts and dimension values by code, as people know them; or an
 * account by id, for a module that stores accounts in its own setup (a
 * renumbered account stays the same account).</li>
 * <li>Amounts in the company's base currency, already rounded to its minor
 * unit (2 decimals for CAD), each line one side only, debits = credits.</li>
 * <li>The posting date must fall in an OPEN period.</li>
 * <li>Modules may post to control accounts ({@code manualPosting = false});
 * only source {@link #MANUAL} entries may not.</li>
 * <li>No permission is checked: the calling module checked its own. The entry
 * is recorded as posted by {@code rc.userId()}.</li>
 * </ul>
 */
public interface GeneralLedgerApi {

  /** The source type of entries typed in by a person (POST /gl/journal-entries). */
  String MANUAL = "MANUAL";

  /**
   * Validates and posts the entry in {@code uow}: it commits or rolls back
   * with the caller's document. Takes a gapless number (gl.journal-entry) and
   * publishes JournalEntryPosted.
   *
   * @throws com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException
   *         every problem with the request, as {@code lines[i].field}
   * @throws com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException
   *         PERIOD_NOT_FOUND / PERIOD_CLOSED for the posting date
   */
  JournalEntryRef post(UnitOfWork uow, RequestContext rc, JournalEntryRequest request);

  /**
   * Posts the mirror of a posted entry in {@code uow} (same accounts and
   * dimensions, debit and credit swapped) on {@code postingDate}, and links
   * the two, as POST /gl/journal-entries/{id}/reverse does (§22.5): for a
   * module taking back what one of its documents posted (a back-office
   * payment reversed, §33.15 step 7). The reversal keeps the original's
   * source.
   *
   * @param description null: "Reversal of {entryNo}"
   * @throws com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException
   *         ALREADY_REVERSED, CANNOT_REVERSE_A_REVERSAL, PERIOD_NOT_FOUND,
   *         PERIOD_CLOSED
   */
  JournalEntryRef reverse(UnitOfWork uow, RequestContext rc, long entryId, LocalDate postingDate,
      String description);

  /**
   * An account of the company, for a module that checks the accounts of its
   * own setup (a sales setup's receivables, revenue and tax accounts). Empty
   * when {@code accountId} isn't a live account of {@code companyId}.
   */
  Optional<AccountInfo> account(UnitOfWork uow, long companyId, long accountId);

  /**
   * A dimension value of the company, for a module that stores one in its own
   * setup and tags its entries with it (a POS store's STORE value, §33.2):
   * the codes a {@link LineRequest#dimension} takes. Empty when
   * {@code valueId} isn't a value of {@code companyId}. A posting checks the
   * value as it checks any: a disabled or deleted one is refused there.
   */
  Optional<DimensionValueInfo> dimensionValue(UnitOfWork uow, long companyId, long valueId);

  /** @param isUsable the value and its dimension are live and enabled */
  record DimensionValueInfo(long id, String dimensionCode, String valueCode, boolean isUsable) {
  }

  /**
   * What another module may know of an account.
   *
   * @param accountType ASSET, LIABILITY, EQUITY, REVENUE or EXPENSE
   */
  record AccountInfo(long id, String accountNo, String name, String accountType, boolean isHeading,
      boolean manualPosting, boolean isEnabled) {
  }

  // ---- request ----

  /**
   * @param sourceType MANUAL, or the posting module's document type, e.g.
   *                   "sales.invoice"
   * @param sourceId   the source document's id, null for MANUAL
   * @param sourceNo   the source document's number, shown in reports
   */
  record JournalEntryRequest(LocalDate postingDate, String description, String sourceType, Long sourceId,
      String sourceNo, List<LineRequest> lines) {

    public JournalEntryRequest {
      lines = List.copyOf(Objects.requireNonNull(lines, "lines"));
    }

    public static JournalEntryRequest of(LocalDate postingDate, String description) {
      return new JournalEntryRequest(postingDate, description, null, null, null, List.of());
    }

    public JournalEntryRequest source(String type, Long id, String no) {
      return new JournalEntryRequest(postingDate, description, type, id, no, lines);
    }

    public JournalEntryRequest line(LineRequest line) {
      List<LineRequest> more = new ArrayList<>(lines);
      more.add(Objects.requireNonNull(line, "line"));
      return new JournalEntryRequest(postingDate, description, sourceType, sourceId, sourceNo, more);
    }
  }

  /**
   * One line: an account (by number or by id, not both) and exactly one of
   * debit / credit above zero.
   *
   * @param accountNo  the account's number, any case; null when given by id
   * @param accountId  the account's id; null when given by number
   * @param debit      null or zero when the line is a credit
   * @param credit     null or zero when the line is a debit
   * @param dimensions dimension code -> value code; may be empty
   */
  record LineRequest(String accountNo, Long accountId, BigDecimal debit, BigDecimal credit, String description,
      Map<String, String> dimensions) {

    public LineRequest {
      if (accountNo != null && accountId != null) {
        throw new IllegalArgumentException("A line names its account by number or by id, not both");
      }
      dimensions = Collections.unmodifiableMap(new LinkedHashMap<>(
          Objects.requireNonNull(dimensions, "dimensions")));
    }

    public static LineRequest debit(String accountNo, BigDecimal amount) {
      return new LineRequest(accountNo, null, amount, null, null, Map.of());
    }

    public static LineRequest credit(String accountNo, BigDecimal amount) {
      return new LineRequest(accountNo, null, null, amount, null, Map.of());
    }

    /** The account by id: errors are reported on {@code lines[i].accountId}. */
    public static LineRequest debit(long accountId, BigDecimal amount) {
      return new LineRequest(null, accountId, amount, null, null, Map.of());
    }

    /** The account by id: errors are reported on {@code lines[i].accountId}. */
    public static LineRequest credit(long accountId, BigDecimal amount) {
      return new LineRequest(null, accountId, null, amount, null, Map.of());
    }

    public LineRequest description(String text) {
      return new LineRequest(accountNo, accountId, debit, credit, text, dimensions);
    }

    public LineRequest dimension(String dimensionCode, String valueCode) {
      Map<String, String> more = new LinkedHashMap<>(dimensions);
      more.put(dimensionCode, valueCode);
      return new LineRequest(accountNo, accountId, debit, credit, description, more);
    }

    /** Where this line's account errors go: "accountId" or "accountNo". */
    String accountField() {
      return accountId != null ? "accountId" : "accountNo";
    }
  }

  // ---- result ----

  /** The posted entry. */
  record JournalEntryRef(long id, String entryNo) {
  }
}
