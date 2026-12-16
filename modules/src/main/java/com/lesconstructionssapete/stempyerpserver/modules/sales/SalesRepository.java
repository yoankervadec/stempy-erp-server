package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxKind;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** What the sales module reads and writes beyond the generic routes: the setup, posting. No rules. */
public class SalesRepository {

  /** The company's live setup, if it has one. */
  public Optional<Long> findSetupId(UnitOfWork uow, long companyId) {
    return Jdbc.queryFirst(uow, "SELECT id FROM sales_setup WHERE company_id = ? AND deleted_at IS NULL",
        rs -> rs.getLong(1), companyId);
  }

  /** Whether an invoice of the company, a live draft or a posted one, is the customer's. */
  public boolean customerHasInvoices(UnitOfWork uow, long companyId, long customerId) {
    return Jdbc.queryFirst(uow, """
        SELECT 1 FROM posted_sales_invoices WHERE company_id = ? AND customer_id = ?
        UNION ALL
        SELECT 1 FROM sales_invoices WHERE company_id = ? AND customer_id = ? AND deleted_at IS NULL LIMIT 1""",
        rs -> true, companyId, customerId, companyId, customerId).isPresent();
  }

  // ---- posting (docs/ARCHITECTURE.md §28.5) ----

  /**
   * An invoice as posting (and a credit note's rules) read it: a draft, or a
   * posted one (§28.12).
   *
   * @param invoiceNo     null on a draft
   * @param exchangeRate  null on a draft
   * @param creditedTotal what the posted credit notes of an invoice credited; 0 on a draft
   * @param locationId    where its stock leaves from (comes back to); null: none named
   * @param discountTotal what the lines' and the document's discounts took off
   */
  public record PostingInvoice(long id, long version, InvoiceKind kind, InvoiceStatus status, String invoiceNo,
      long customerId, Long creditedInvoiceId, long currencyId, LocalDate invoiceDate, LocalDate dueDate,
      String placeOfSupply, BigDecimal total, BigDecimal creditedTotal, BigDecimal exchangeRate,
      Long salesStaffId, Long locationId, BigDecimal discountTotal) {
  }

  private static final String DRAFT_COLUMNS = """
      id, version, kind, status, NULL AS invoice_no, customer_id, credited_invoice_id, currency_id, invoice_date,
      due_date, place_of_supply, total, 0 AS credited_total, NULL AS exchange_rate, sales_staff_id, location_id,
      line_discount_total + order_discount_total AS discount_total""";

  private static final String POSTED_COLUMNS = """
      id, version, kind, status, invoice_no, customer_id, credited_invoice_id, currency_id, invoice_date, due_date,
      place_of_supply, total, credited_total, exchange_rate, sales_staff_id, location_id,
      line_discount_total + order_discount_total AS discount_total""";

  private static PostingInvoice invoice(ResultSet rs) throws SQLException {
    return new PostingInvoice(rs.getLong("id"), rs.getLong("version"), InvoiceKind.valueOf(rs.getString("kind")),
        InvoiceStatus.valueOf(rs.getString("status")), rs.getString("invoice_no"), rs.getLong("customer_id"),
        rs.getObject("credited_invoice_id", Long.class), rs.getLong("currency_id"),
        rs.getObject("invoice_date", LocalDate.class), rs.getObject("due_date", LocalDate.class),
        rs.getString("place_of_supply"), rs.getBigDecimal("total"), rs.getBigDecimal("credited_total"),
        rs.getBigDecimal("exchange_rate"), rs.getObject("sales_staff_id", Long.class),
        rs.getObject("location_id", Long.class), rs.getBigDecimal("discount_total"));
  }

  /** A posted invoice of the company, read without locking it (a credit note's rules, on every save). */
  public Optional<PostingInvoice> findPosted(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, "SELECT " + POSTED_COLUMNS
        + " FROM posted_sales_invoices WHERE id = ? AND company_id = ?", SalesRepository::invoice, id, companyId);
  }

  /**
   * A posted invoice of the company, locked until the caller ends: credit notes
   * of one invoice, and reassignments, run one after the other.
   */
  public Optional<PostingInvoice> lockPosted(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, "SELECT " + POSTED_COLUMNS
        + " FROM posted_sales_invoices WHERE id = ? AND company_id = ? FOR UPDATE", SalesRepository::invoice, id,
        companyId);
  }

  /**
   * A line as posting reads it, in line order; salesStaffId null: the
   * invoice's. creditedLineId and returnToStock: a credit note's (§30.8).
   */
  public record PostingLine(long id, long lineNo, Long productId, BigDecimal quantity, BigDecimal lineAmount,
      String taxCategoryCode, Long salesStaffId, Long creditedLineId, boolean returnToStock,
      BigDecimal unitQuantity, BigDecimal stockQuantity) {

    /** The quantity in the product's stock unit (§33.17), to 4 decimals. */
    public BigDecimal stockUnits() {
      return unitQuantity.compareTo(stockQuantity) == 0 ? quantity
          : quantity.multiply(stockQuantity).divide(unitQuantity, 4, java.math.RoundingMode.HALF_UP);
    }
  }

  /** The accounts of the company's live setup (ids, null where none is set), and revenue by category. */
  public record PostingSetup(Long receivablesAccountId, Long revenueAccountId, Long gstAccountId, Long hstAccountId,
      Long qstAccountId, Long pstAccountId, Map<Long, Long> revenueByCategory) {
  }

  /** One rate on one line, as TaxApi applied it: the snapshot an issued invoice keeps. */
  public record LineTaxRow(long lineId, String rateCode, String description, TaxKind kind, BigDecimal percent,
      boolean compound, BigDecimal recoverablePercent, BigDecimal base, BigDecimal tax, BigDecimal recoverable) {
  }

  /** What posting writes on the header, on top of what the draft holds. */
  public record Posted(long id, long companyId, long version, String invoiceNo, BigDecimal exchangeRate,
      String billToName, String billToAddressLine1, String billToAddressLine2, String billToCity,
      String billToProvinceCode, String billToPostalCode, String billToCountryCode, Instant postedAt, long postedBy,
      long journalEntryId, BigDecimal subtotal, BigDecimal gstAmount, BigDecimal hstAmount, BigDecimal qstAmount,
      BigDecimal pstAmount, BigDecimal taxTotal, BigDecimal total, BigDecimal baseSubtotal, BigDecimal baseTotal) {
  }

  /** The live draft, locked until the caller ends: two posts of one draft run one after the other. */
  public Optional<PostingInvoice> lockDraft(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, "SELECT " + DRAFT_COLUMNS
        + " FROM sales_invoices WHERE id = ? AND company_id = ? AND deleted_at IS NULL FOR UPDATE",
        SalesRepository::invoice, id, companyId);
  }

  private static final String LINE_COLUMNS = """
      id, line_no, product_id, quantity, line_amount, tax_category_code, sales_staff_id, credited_line_id,
      return_to_stock, unit_quantity, stock_quantity""";

  private static PostingLine line(ResultSet rs) throws SQLException {
    return new PostingLine(rs.getLong("id"), rs.getLong("line_no"), rs.getObject("product_id", Long.class),
        rs.getBigDecimal("quantity"), rs.getBigDecimal("line_amount"), rs.getString("tax_category_code"),
        rs.getObject("sales_staff_id", Long.class), rs.getObject("credited_line_id", Long.class),
        rs.getBoolean("return_to_stock"), rs.getBigDecimal("unit_quantity"), rs.getBigDecimal("stock_quantity"));
  }

  /** A draft's live lines. */
  public List<PostingLine> lines(UnitOfWork uow, long invoiceId) {
    return Jdbc.queryList(uow, "SELECT " + LINE_COLUMNS
        + " FROM sales_invoice_lines WHERE invoice_id = ? AND deleted_at IS NULL ORDER BY line_no, id",
        SalesRepository::line, invoiceId);
  }

  /** A posted invoice's lines. */
  public List<PostingLine> postedLines(UnitOfWork uow, long invoiceId) {
    return Jdbc.queryList(uow, "SELECT " + LINE_COLUMNS
        + " FROM posted_sales_invoice_lines WHERE invoice_id = ? ORDER BY line_no, id", SalesRepository::line,
        invoiceId);
  }

  // ---- stock (§30.8) ----

  /** The default location of the company's live sales setup, if it names one. */
  public Optional<Long> defaultLocation(UnitOfWork uow, long companyId) {
    return Jdbc.queryFirst(uow, """
        SELECT default_location_id FROM sales_setup
        WHERE company_id = ? AND deleted_at IS NULL AND default_location_id IS NOT NULL""",
        rs -> rs.getLong(1), companyId);
  }

  /**
   * A line of a posted invoice as a credit note sees it.
   *
   * @param quantity         what was sold
   * @param inventoryEntryId its stock entry; null when it moved none
   * @param returned         what posted credit notes already brought back to
   *                         stock from it (their returnToStock lines)
   */
  public record CreditedLine(long id, long invoiceId, long lineNo, Long productId, String description,
      BigDecimal quantity, Long unitOfMeasureId, String taxCategoryCode, BigDecimal lineAmount,
      Long inventoryEntryId, BigDecimal returned) {
  }

  /** The lines of a posted invoice of the company, by id; an unknown or another invoice's id is absent. */
  public Map<Long, CreditedLine> creditedLines(UnitOfWork uow, long companyId, long invoiceId) {
    Map<Long, CreditedLine> out = new HashMap<>();
    Jdbc.queryList(uow, """
        SELECT l.id, l.invoice_id, l.line_no, l.product_id, l.description, l.quantity, l.unit_of_measure_id,
               l.tax_category_code, l.line_amount, l.inventory_entry_id,
               COALESCE((SELECT SUM(c.quantity) FROM posted_sales_invoice_lines c
                         WHERE c.company_id = l.company_id AND c.credited_line_id = l.id AND c.return_to_stock), 0)
                 AS returned
        FROM posted_sales_invoice_lines l
        WHERE l.invoice_id = ? AND l.company_id = ?""",
        rs -> new CreditedLine(rs.getLong("id"), rs.getLong("invoice_id"), rs.getLong("line_no"),
            rs.getObject("product_id", Long.class), rs.getString("description"), rs.getBigDecimal("quantity"),
            rs.getObject("unit_of_measure_id", Long.class), rs.getString("tax_category_code"),
            rs.getBigDecimal("line_amount"), rs.getObject("inventory_entry_id", Long.class),
            rs.getBigDecimal("returned")),
        invoiceId, companyId).forEach(l -> out.put(l.id(), l));
    return out;
  }

  /** A posted line's stock entry and its cost in the base currency. */
  public void recordLineStock(UnitOfWork uow, long lineId, long entryId, BigDecimal cost) {
    Jdbc.update(uow, "UPDATE posted_sales_invoice_lines SET inventory_entry_id = ?, cost_amount = ? WHERE id = ?",
        entryId, cost, lineId);
  }

  public Optional<PostingSetup> setup(UnitOfWork uow, long companyId) {
    record Row(long id, Long receivables, Long revenue, Long gst, Long hst, Long qst, Long pst) {
    }
    Optional<Row> row = Jdbc.queryFirst(uow, """
        SELECT id, receivables_account_id, revenue_account_id, gst_account_id, hst_account_id, qst_account_id,
               pst_account_id
        FROM sales_setup WHERE company_id = ? AND deleted_at IS NULL""",
        rs -> new Row(rs.getLong("id"), rs.getObject("receivables_account_id", Long.class),
            rs.getObject("revenue_account_id", Long.class), rs.getObject("gst_account_id", Long.class),
            rs.getObject("hst_account_id", Long.class), rs.getObject("qst_account_id", Long.class),
            rs.getObject("pst_account_id", Long.class)),
        companyId);
    return row.map(r -> new PostingSetup(r.receivables(), r.revenue(), r.gst(), r.hst(), r.qst(), r.pst(),
        categoryAccounts(uow, r.id())));
  }

  private static Map<Long, Long> categoryAccounts(UnitOfWork uow, long setupId) {
    Map<Long, Long> out = new HashMap<>();
    Jdbc.queryList(uow, """
        SELECT product_category_id, revenue_account_id FROM sales_category_accounts
        WHERE setup_id = ? AND deleted_at IS NULL AND is_enabled""",
        rs -> Map.entry(rs.getLong(1), rs.getLong(2)), setupId).forEach(e -> out.put(e.getKey(), e.getValue()));
    return out;
  }

  // ---- statistics (§23.15 D16): posted documents, in the base currency ----

  /** Net sales (invoices minus credit notes, excluding tax) and how many of each, over a period. */
  public record Statistics(BigDecimal netSales, long invoices, long creditNotes) {
  }

  /** Posted invoices and credit notes dated {@code from} to {@code to}; one customer's when given. */
  public Statistics statistics(UnitOfWork uow, long companyId, Long customerId, LocalDate from, LocalDate to) {
    String sql = """
        SELECT COALESCE(SUM(CASE WHEN kind = 'CREDIT_NOTE' THEN -base_subtotal ELSE base_subtotal END), 0),
               COALESCE(SUM(kind = 'INVOICE'), 0), COALESCE(SUM(kind = 'CREDIT_NOTE'), 0)
        FROM posted_sales_invoices
        WHERE company_id = ? AND invoice_date BETWEEN ? AND ?""";
    Jdbc.RowMapper<Statistics> row = rs -> new Statistics(rs.getBigDecimal(1), rs.getLong(2), rs.getLong(3));
    return (customerId == null
        ? Jdbc.queryFirst(uow, sql, row, companyId, from, to)
        : Jdbc.queryFirst(uow, sql + " AND customer_id = ?", row, companyId, from, to, customerId)).orElseThrow();
  }

  /** A customer's posted invoices (all time), drafts (both kinds), last posted invoice's date (null: none). */
  public record CustomerActivity(long postedInvoices, long drafts, LocalDate lastInvoiceDate) {
  }

  public CustomerActivity customerActivity(UnitOfWork uow, long companyId, long customerId) {
    return Jdbc.queryFirst(uow, """
        SELECT COALESCE(SUM(kind = 'INVOICE'), 0),
               (SELECT COUNT(*) FROM sales_invoices d
                WHERE d.company_id = ? AND d.customer_id = ? AND d.deleted_at IS NULL),
               MAX(CASE WHEN kind = 'INVOICE' THEN invoice_date END)
        FROM posted_sales_invoices WHERE company_id = ? AND customer_id = ?""",
        rs -> new CustomerActivity(rs.getLong(1), rs.getLong(2), rs.getObject(3, LocalDate.class)),
        companyId, customerId, companyId, customerId).orElseThrow();
  }

  /**
   * The draft moves to the posted tables (§28.12, §35.9): the header with what
   * posting set, its live lines, both under their ids; then the draft's rows
   * go, its deleted lines with them. 0 when its version moved on (nothing
   * written).
   */
  public int movePosted(UnitOfWork uow, Posted p) {
    int moved = Jdbc.update(uow, """
        INSERT INTO posted_sales_invoices (id, company_id, version, invoice_no, kind, status, customer_id,
          credited_invoice_id, currency_id, invoice_date, due_date, place_of_supply, location_id, customer_reference,
          sales_staff_id, notes, discount_percent, discount_amount, discount_reason_code, subtotal,
          line_discount_total, order_discount_total, gst_amount, hst_amount, qst_amount, pst_amount, tax_total, total,
          credited_total, exchange_rate, base_subtotal, base_total, bill_to_name, bill_to_address_line1,
          bill_to_address_line2, bill_to_city, bill_to_province_code, bill_to_postal_code, bill_to_country_code,
          posted_at, posted_by, staff_id, journal_entry_id, created_at, created_by, updated_at, updated_by)
        SELECT id, company_id, version + 1, ?, kind, 'POSTED', customer_id, credited_invoice_id, currency_id,
          invoice_date, due_date, place_of_supply, location_id, customer_reference, sales_staff_id, notes,
          discount_percent, discount_amount, discount_reason_code, ?, line_discount_total, order_discount_total,
          ?, ?, ?, ?, ?, ?, 0, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, created_at, created_by, ?, ?
        FROM sales_invoices
        WHERE id = ? AND company_id = ? AND version = ? AND status = 'DRAFT' AND deleted_at IS NULL""",
        p.invoiceNo(), p.subtotal(), p.gstAmount(), p.hstAmount(), p.qstAmount(), p.pstAmount(), p.taxTotal(),
        p.total(), p.exchangeRate(), p.baseSubtotal(), p.baseTotal(), p.billToName(), p.billToAddressLine1(),
        p.billToAddressLine2(), p.billToCity(), p.billToProvinceCode(), p.billToPostalCode(),
        p.billToCountryCode(), p.postedAt(), p.postedBy(), p.postedBy(), p.journalEntryId(), p.postedAt(),
        p.postedBy(), p.id(), p.companyId(), p.version());
    if (moved != 1) {
      return moved;
    }
    Jdbc.update(uow, """
        INSERT INTO posted_sales_invoice_lines (id, company_id, version, invoice_id, line_no, product_id,
          credited_line_id, return_to_stock, description, quantity, unit_of_measure_id, unit_quantity, stock_quantity,
          list_price, unit_price, price_override_reason_code, discount_percent, discount_amount, discount_reason_code,
          order_discount_amount, tax_category_code, line_amount, tax_amount, sales_staff_id, created_at, created_by,
          updated_at, updated_by)
        SELECT id, company_id, version, invoice_id, line_no, product_id, credited_line_id, return_to_stock,
          description, quantity, unit_of_measure_id, unit_quantity, stock_quantity, list_price, unit_price,
          price_override_reason_code,
          discount_percent, discount_amount, discount_reason_code, order_discount_amount, tax_category_code,
          line_amount, tax_amount, sales_staff_id, created_at, created_by, updated_at, updated_by
        FROM sales_invoice_lines WHERE invoice_id = ? AND deleted_at IS NULL""", p.id());
    Jdbc.update(uow, "DELETE FROM sales_invoice_lines WHERE invoice_id = ?", p.id());
    Jdbc.update(uow, "DELETE FROM sales_invoices WHERE id = ?", p.id());
    return moved;
  }

  // ---- a sale created and posted in one call (§28.12): a POS completion ----

  /**
   * A draft written only to be posted in the same transaction (SalesApi.postSale):
   * it takes its id from the drafts' table, as every invoice does, and posting
   * moves it at once, so no other transaction ever sees it.
   */
  public record SaleDraft(long companyId, long customerId, long currencyId, LocalDate date, String placeOfSupply,
      Long locationId, String customerReference, Long salesStaffId, BigDecimal discountPercent,
      BigDecimal discountAmount, String discountReasonCode, BigDecimal lineDiscountTotal,
      BigDecimal orderDiscountTotal, BigDecimal subtotal, BigDecimal taxTotal, BigDecimal total, Instant at,
      long userId) {
  }

  public record SaleDraftLine(long lineNo, long productId, String description, BigDecimal quantity,
      Long unitOfMeasureId, BigDecimal unitQuantity, BigDecimal stockQuantity, BigDecimal listPrice,
      BigDecimal unitPrice, String priceOverrideReasonCode, BigDecimal discountPercent, BigDecimal discountAmount,
      String discountReasonCode, BigDecimal orderDiscountAmount, String taxCategoryCode, BigDecimal lineAmount,
      BigDecimal taxAmount, Long salesStaffId) {
  }

  /** Writes the draft and its lines; returns its id. */
  public long insertSaleDraft(UnitOfWork uow, SaleDraft d, List<SaleDraftLine> lines) {
    long id = Jdbc.insert(uow, """
        INSERT INTO sales_invoices (company_id, version, kind, status, customer_id, credited_invoice_id, currency_id,
          invoice_date, due_date, place_of_supply, location_id, customer_reference, sales_staff_id, notes,
          discount_percent, discount_amount, discount_reason_code, subtotal, line_discount_total, order_discount_total,
          gst_amount, hst_amount, qst_amount, pst_amount, tax_total, total, created_at, created_by, updated_at,
          updated_by, deleted_at, live_key)
        VALUES (?, 0, 'INVOICE', 'DRAFT', ?, NULL, ?, ?, ?, ?, ?, ?, ?, NULL, ?, ?, ?, ?, ?, ?, 0, 0, 0, 0, ?,
          ?, ?, ?, ?, ?, NULL, 1)""",
        d.companyId(), d.customerId(), d.currencyId(), d.date(), d.date(), d.placeOfSupply(), d.locationId(),
        d.customerReference(), d.salesStaffId(), d.discountPercent(), d.discountAmount(), d.discountReasonCode(),
        d.subtotal(), d.lineDiscountTotal(), d.orderDiscountTotal(), d.taxTotal(), d.total(), d.at(), d.userId(),
        d.at(), d.userId());
    for (SaleDraftLine l : lines) {
      Jdbc.insert(uow, """
          INSERT INTO sales_invoice_lines (company_id, version, invoice_id, line_no, product_id, credited_line_id,
            return_to_stock, description, quantity, unit_of_measure_id, unit_quantity, stock_quantity, list_price,
            unit_price, price_override_reason_code, discount_percent, discount_amount, discount_reason_code,
            order_discount_amount, tax_category_code, line_amount, tax_amount, sales_staff_id, created_at, created_by,
            updated_at, updated_by, deleted_at, live_key)
          VALUES (?, 0, ?, ?, ?, NULL, TRUE, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?,
            NULL, 1)""",
          d.companyId(), id, l.lineNo(), l.productId(), l.description(), l.quantity(), l.unitOfMeasureId(),
          l.unitQuantity(), l.stockQuantity(), l.listPrice(), l.unitPrice(), l.priceOverrideReasonCode(),
          l.discountPercent(), l.discountAmount(), l.discountReasonCode(), l.orderDiscountAmount(),
          l.taxCategoryCode(), l.lineAmount(), l.taxAmount(), l.salesStaffId(), d.at(), d.userId(), d.at(),
          d.userId());
    }
    return id;
  }

  /** Whether the company has a posted invoice of this id (a draft posted meanwhile). */
  public boolean isPosted(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, "SELECT 1 FROM posted_sales_invoices WHERE id = ? AND company_id = ?",
        rs -> true, id, companyId).isPresent();
  }

  /**
   * A posted credit note's total added to its invoice's credited total; the
   * invoice CANCELLED when that reaches its total. The caller holds the
   * invoice's lock.
   */
  public void applyCredit(UnitOfWork uow, long invoiceId, BigDecimal creditedTotal, boolean cancel, Instant at,
      long userId) {
    Jdbc.update(uow, """
        UPDATE posted_sales_invoices SET credited_total = ?,
          status = CASE WHEN ? THEN 'CANCELLED' ELSE status END,
          updated_at = ?, updated_by = ?, version = version + 1
        WHERE id = ?""", creditedTotal, cancel, at, userId, invoiceId);
  }

  /** A line's tax as posted (the document's taxes, recalculated at posting). */
  public void updateLineTax(UnitOfWork uow, long lineId, BigDecimal tax) {
    Jdbc.update(uow, "UPDATE posted_sales_invoice_lines SET tax_amount = ? WHERE id = ?", tax, lineId);
  }

  public void insertLineTax(UnitOfWork uow, long companyId, LineTaxRow r, long userId, Instant now) {
    Jdbc.update(uow, """
        INSERT INTO sales_invoice_line_taxes (company_id, line_id, rate_code, description, tax_kind, percent,
          is_compound, recoverable_percent, base, tax, recoverable, created_at, created_by)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
        companyId, r.lineId(), r.rateCode(), r.description(), r.kind(), r.percent(), r.compound(),
        r.recoverablePercent(), r.base(), r.tax(), r.recoverable(), now, userId);
  }
}
