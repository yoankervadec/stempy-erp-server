package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxKind;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxRateInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Insert;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;
import com.lesconstructionssapete.stempyerpserver.shared.UnitConversion;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;

/** What the sales module reads and writes beyond the generic routes: the setup, posting. No rules. */
public class SalesRepository {

  /** The company's live setup, if it has one. */
  public Optional<Long> findSetupId(UnitOfWork uow, long companyId) {
    return Select.from(SalesSetup.DEF).first(uow, companyId, SalesSetup.DEF.id());
  }

  /** Whether the customer has an invoice (a live draft or a posted one) or a ledger entry (a payment). */
  public boolean customerHasInvoices(UnitOfWork uow, long companyId, long customerId) {
    return Jdbc.queryFirst(uow, """
        SELECT 1 FROM posted_sales_invoices WHERE company_id = ? AND customer_id = ?
        UNION ALL
        SELECT 1 FROM sales_invoices WHERE company_id = ? AND customer_id = ? AND deleted_at IS NULL
        UNION ALL
        SELECT 1 FROM customer_ledger_entries WHERE company_id = ? AND customer_id = ? LIMIT 1""",
        rs -> true, companyId, customerId, companyId, customerId, companyId, customerId).isPresent();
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
      Long salesStaffId, Long locationId, BigDecimal discountTotal, String taxExemptionCode,
      String taxExemptionNumber, String taxExemptionHolder) {
  }

  private static PostingInvoice draft(SalesInvoice i) {
    return new PostingInvoice(i.id(), i.version(), SalesInvoice.KIND.get(i), SalesInvoice.STATUS.get(i), null,
        SalesInvoice.CUSTOMER_ID.get(i), SalesInvoice.CREDITED_INVOICE_ID.get(i), SalesInvoice.CURRENCY_ID.get(i),
        SalesInvoice.INVOICE_DATE.get(i), SalesInvoice.DUE_DATE.get(i), SalesInvoice.PLACE_OF_SUPPLY.get(i),
        SalesInvoice.TOTAL.get(i), BigDecimal.ZERO, null, SalesInvoice.SALES_STAFF_ID.get(i),
        SalesInvoice.LOCATION_ID.get(i),
        sum(SalesInvoice.LINE_DISCOUNT_TOTAL.get(i), SalesInvoice.ORDER_DISCOUNT_TOTAL.get(i)),
        SalesInvoice.TAX_EXEMPTION_CODE.get(i), SalesInvoice.TAX_EXEMPTION_NUMBER.get(i),
        SalesInvoice.TAX_EXEMPTION_HOLDER.get(i));
  }

  private static PostingInvoice posted(PostedSalesInvoice i) {
    return new PostingInvoice(i.id(), i.version(), PostedSalesInvoice.KIND.get(i), PostedSalesInvoice.STATUS.get(i),
        PostedSalesInvoice.INVOICE_NO.get(i), PostedSalesInvoice.CUSTOMER_ID.get(i),
        PostedSalesInvoice.CREDITED_INVOICE_ID.get(i), PostedSalesInvoice.CURRENCY_ID.get(i),
        PostedSalesInvoice.INVOICE_DATE.get(i), PostedSalesInvoice.DUE_DATE.get(i),
        PostedSalesInvoice.PLACE_OF_SUPPLY.get(i), PostedSalesInvoice.TOTAL.get(i),
        PostedSalesInvoice.CREDITED_TOTAL.get(i), PostedSalesInvoice.EXCHANGE_RATE.get(i),
        PostedSalesInvoice.SALES_STAFF_ID.get(i), PostedSalesInvoice.LOCATION_ID.get(i),
        sum(PostedSalesInvoice.LINE_DISCOUNT_TOTAL.get(i), PostedSalesInvoice.ORDER_DISCOUNT_TOTAL.get(i)),
        PostedSalesInvoice.TAX_EXEMPTION_CODE.get(i), PostedSalesInvoice.TAX_EXEMPTION_NUMBER.get(i),
        PostedSalesInvoice.TAX_EXEMPTION_HOLDER.get(i));
  }

  /** a + b, null when either is (as SQL adds). */
  private static BigDecimal sum(BigDecimal a, BigDecimal b) {
    return a == null || b == null ? null : a.add(b);
  }

  /** A posted invoice of the company, read without locking it (a credit note's rules, on every save). */
  public Optional<PostingInvoice> findPosted(UnitOfWork uow, long companyId, long id) {
    return Select.from(PostedSalesInvoice.DEF).where(PostedSalesInvoice.DEF.id().eq(id)).first(uow, companyId)
        .map(SalesRepository::posted);
  }

  /**
   * A posted invoice of the company, locked until the caller ends: credit notes
   * of one invoice, and reassignments, run one after the other.
   */
  public Optional<PostingInvoice> lockPosted(UnitOfWork uow, long companyId, long id) {
    return Select.from(PostedSalesInvoice.DEF).where(PostedSalesInvoice.DEF.id().eq(id)).forUpdate()
        .first(uow, companyId).map(SalesRepository::posted);
  }

  /**
   * A line as posting reads it, in line order; salesStaffId null: the
   * invoice's. creditedLineId and returnToStock: a credit note's (§30.8).
   */
  public record PostingLine(long id, long lineNo, Long productId, BigDecimal quantity, BigDecimal lineAmount,
      String taxCategoryCode, Long salesStaffId, Long creditedLineId, boolean returnToStock,
      BigDecimal unitQuantity, BigDecimal stockQuantity, CreditKind creditKind) {

    /** The line at another amount: a credited line priced again at posting (§28.7). */
    public PostingLine withAmount(BigDecimal amount) {
      return new PostingLine(id, lineNo, productId, quantity, amount, taxCategoryCode, salesStaffId, creditedLineId,
          returnToStock, unitQuantity, stockQuantity, creditKind);
    }

    /** The quantity in the product's stock unit (§33.17), to 4 decimals. */
    public BigDecimal stockUnits() {
      return UnitConversion.of(unitQuantity, stockQuantity).toStock(quantity);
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
    return Select.from(SalesInvoice.DEF).where(SalesInvoice.DEF.id().eq(id)).forUpdate().first(uow, companyId)
        .map(SalesRepository::draft);
  }

  private static PostingLine line(SalesInvoiceLine l) {
    return new PostingLine(l.id(), SalesInvoiceLine.LINE_NO.get(l), SalesInvoiceLine.PRODUCT_ID.get(l),
        SalesInvoiceLine.QUANTITY.get(l), SalesInvoiceLine.LINE_AMOUNT.get(l),
        SalesInvoiceLine.TAX_CATEGORY_CODE.get(l), SalesInvoiceLine.SALES_STAFF_ID.get(l),
        SalesInvoiceLine.CREDITED_LINE_ID.get(l), Boolean.TRUE.equals(SalesInvoiceLine.RETURN_TO_STOCK.get(l)),
        SalesInvoiceLine.UNIT_QUANTITY.get(l), SalesInvoiceLine.STOCK_QUANTITY.get(l),
        SalesInvoiceLine.CREDIT_KIND.get(l));
  }

  private static PostingLine line(PostedSalesInvoiceLine l) {
    return new PostingLine(l.id(), PostedSalesInvoiceLine.LINE_NO.get(l), PostedSalesInvoiceLine.PRODUCT_ID.get(l),
        PostedSalesInvoiceLine.QUANTITY.get(l), PostedSalesInvoiceLine.LINE_AMOUNT.get(l),
        PostedSalesInvoiceLine.TAX_CATEGORY_CODE.get(l), PostedSalesInvoiceLine.SALES_STAFF_ID.get(l),
        PostedSalesInvoiceLine.CREDITED_LINE_ID.get(l),
        Boolean.TRUE.equals(PostedSalesInvoiceLine.RETURN_TO_STOCK.get(l)),
        PostedSalesInvoiceLine.UNIT_QUANTITY.get(l), PostedSalesInvoiceLine.STOCK_QUANTITY.get(l),
        PostedSalesInvoiceLine.CREDIT_KIND.get(l));
  }

  /** A draft's live lines. */
  public List<PostingLine> lines(UnitOfWork uow, long companyId, long invoiceId) {
    return Select.from(SalesInvoiceLine.DEF).where(SalesInvoiceLine.INVOICE_ID.eq(invoiceId))
        .orderBy(SalesInvoiceLine.LINE_NO).orderBy(SalesInvoiceLine.DEF.id())
        .list(uow, companyId).stream().map(SalesRepository::line).toList();
  }

  /** A posted invoice's lines. */
  public List<PostingLine> postedLines(UnitOfWork uow, long companyId, long invoiceId) {
    return Select.from(PostedSalesInvoiceLine.DEF).where(PostedSalesInvoiceLine.INVOICE_ID.eq(invoiceId))
        .orderBy(PostedSalesInvoiceLine.LINE_NO).orderBy(PostedSalesInvoiceLine.DEF.id())
        .list(uow, companyId).stream().map(SalesRepository::line).toList();
  }

  // ---- stock (§30.8) ----

  /** The default location of the company's live sales setup, if it names one. */
  public Optional<Long> defaultLocation(UnitOfWork uow, long companyId) {
    return Select.from(SalesSetup.DEF).first(uow, companyId, SalesSetup.DEFAULT_LOCATION_ID);
  }

  /** The net days of the company's live sales setup, if it has one (§33.15 step 7). */
  public Optional<Long> defaultPaymentDays(UnitOfWork uow, long companyId) {
    return Select.from(SalesSetup.DEF).first(uow, companyId, SalesSetup.DEFAULT_PAYMENT_DAYS);
  }

  /**
   * A line of a posted invoice as a credit note sees it.
   *
   * @param quantity         what was sold
   * @param inventoryEntryId its stock entry; null when it moved none
   * @param returned         what posted credit notes already brought back to
   *                         stock from it (their returnToStock lines)
   * @param unitsCredited    the units their RETURN lines credited (§28.7)
   * @param amountCredited   the amount all their lines naming it credited
   * @param salesStaffId     who it was allocated to (posting names one on every line)
   */
  public record CreditedLine(long id, long invoiceId, long lineNo, Long productId, String description,
      BigDecimal quantity, Long unitOfMeasureId, String taxCategoryCode, BigDecimal lineAmount,
      Long inventoryEntryId, BigDecimal returned, BigDecimal unitsCredited, BigDecimal amountCredited,
      BigDecimal unitQuantity, BigDecimal stockQuantity, BigDecimal unitPrice, Long salesStaffId) {
  }

  /** The lines of a posted invoice of the company, by id; an unknown or another invoice's id is absent. */
  public Map<Long, CreditedLine> creditedLines(UnitOfWork uow, long companyId, long invoiceId) {
    Map<Long, CreditedLine> out = new LinkedHashMap<>();
    Jdbc.queryList(uow, """
        SELECT l.id, l.invoice_id, l.line_no, l.product_id, l.description, l.quantity, l.unit_of_measure_id,
               l.tax_category_code, l.line_amount, l.inventory_entry_id, l.unit_quantity, l.stock_quantity,
               l.unit_price, l.sales_staff_id,
               COALESCE(SUM(CASE WHEN c.return_to_stock THEN c.quantity END), 0) AS returned,
               COALESCE(SUM(CASE WHEN c.credit_kind = 'RETURN' THEN c.quantity END), 0) AS units_credited,
               COALESCE(SUM(c.line_amount), 0) AS amount_credited
        FROM posted_sales_invoice_lines l
        LEFT JOIN posted_sales_invoice_lines c ON c.company_id = l.company_id AND c.credited_line_id = l.id
        WHERE l.invoice_id = ? AND l.company_id = ?
        GROUP BY l.id
        ORDER BY l.line_no, l.id""",
        rs -> new CreditedLine(rs.getLong("id"), rs.getLong("invoice_id"), rs.getLong("line_no"),
            rs.getObject("product_id", Long.class), rs.getString("description"), rs.getBigDecimal("quantity"),
            rs.getObject("unit_of_measure_id", Long.class), rs.getString("tax_category_code"),
            rs.getBigDecimal("line_amount"), rs.getObject("inventory_entry_id", Long.class),
            rs.getBigDecimal("returned"), rs.getBigDecimal("units_credited"), rs.getBigDecimal("amount_credited"),
            rs.getBigDecimal("unit_quantity"), rs.getBigDecimal("stock_quantity"), rs.getBigDecimal("unit_price"),
            rs.getObject("sales_staff_id", Long.class)),
        invoiceId, companyId).forEach(l -> out.put(l.id(), l));
    return out;
  }

  /**
   * The tax snapshots of a posted invoice's lines (§19), and what the posted
   * credit notes naming them took, by line and rate.
   */
  public record CreditedTaxes(Map<Long, List<CreditPricing.Share>> original,
      Map<Long, Map<String, CreditPricing.Share>> credited) {
  }

  public CreditedTaxes creditedTaxes(UnitOfWork uow, long companyId, long invoiceId) {
    Map<Long, List<CreditPricing.Share>> original = new HashMap<>();
    Jdbc.queryList(uow, """
        SELECT t.line_id, t.rate_code, t.description, t.tax_kind, t.percent, t.is_compound, t.recoverable_percent,
               t.base, t.tax, t.recoverable
        FROM sales_invoice_line_taxes t
        JOIN posted_sales_invoice_lines l ON l.id = t.line_id
        WHERE l.invoice_id = ? AND l.company_id = ? AND t.company_id = ?
        ORDER BY t.line_id, t.id""",
        rs -> Map.entry(rs.getLong("line_id"), share(rs)), invoiceId, companyId, companyId)
        .forEach(e -> original.computeIfAbsent(e.getKey(), k -> new ArrayList<>()).add(e.getValue()));
    Map<Long, Map<String, CreditPricing.Share>> credited = new HashMap<>();
    Jdbc.queryList(uow, """
        SELECT c.credited_line_id AS line_id, t.rate_code, MAX(t.description) AS description,
               MAX(t.tax_kind) AS tax_kind, MAX(t.percent) AS percent, MAX(t.is_compound) AS is_compound,
               MAX(t.recoverable_percent) AS recoverable_percent, SUM(t.base) AS base, SUM(t.tax) AS tax,
               SUM(t.recoverable) AS recoverable
        FROM sales_invoice_line_taxes t
        JOIN posted_sales_invoice_lines c ON c.id = t.line_id
        JOIN posted_sales_invoice_lines l ON l.id = c.credited_line_id
        WHERE l.invoice_id = ? AND l.company_id = ? AND c.company_id = ? AND t.company_id = ?
        GROUP BY c.credited_line_id, t.rate_code""",
        rs -> Map.entry(rs.getLong("line_id"), share(rs)), invoiceId, companyId, companyId, companyId)
        .forEach(e -> credited.computeIfAbsent(e.getKey(), k -> new HashMap<>()).put(e.getValue().rate().code(),
            e.getValue()));
    return new CreditedTaxes(original, credited);
  }

  /** What CreditPricing takes of a posted invoice: each line, its snapshot and what was credited of it. */
  public Map<Long, CreditPricing.Original> creditOriginals(UnitOfWork uow, long companyId, long invoiceId) {
    CreditedTaxes taxes = creditedTaxes(uow, companyId, invoiceId);
    Map<Long, CreditPricing.Original> out = new LinkedHashMap<>();
    for (CreditedLine l : creditedLines(uow, companyId, invoiceId).values()) {
      out.put(l.id(), new CreditPricing.Original(l.id(), l.quantity(), l.lineAmount(),
          taxes.original().getOrDefault(l.id(), List.of()), l.unitsCredited(), l.amountCredited(),
          taxes.credited().getOrDefault(l.id(), Map.of())));
    }
    return out;
  }

  private static CreditPricing.Share share(ResultSet rs) throws SQLException {
    return new CreditPricing.Share(new TaxRateInfo(rs.getString("rate_code"), rs.getString("description"),
        TaxKind.valueOf(rs.getString("tax_kind")), rs.getBigDecimal("percent"), rs.getBoolean("is_compound"),
        rs.getBigDecimal("recoverable_percent")), rs.getBigDecimal("base"), rs.getBigDecimal("tax"),
        rs.getBigDecimal("recoverable"));
  }

  /** A posted line's stock entry and its cost in the base currency. */
  public void recordLineStock(UnitOfWork uow, long lineId, long entryId, BigDecimal cost) {
    Jdbc.update(uow, "UPDATE posted_sales_invoice_lines SET inventory_entry_id = ?, cost_amount = ? WHERE id = ?",
        entryId, cost, lineId);
  }

  public Optional<PostingSetup> setup(UnitOfWork uow, long companyId) {
    return Select.from(SalesSetup.DEF).first(uow, companyId)
        .map(s -> new PostingSetup(SalesSetup.RECEIVABLES_ACCOUNT_ID.get(s), SalesSetup.REVENUE_ACCOUNT_ID.get(s),
            SalesSetup.GST_ACCOUNT_ID.get(s), SalesSetup.HST_ACCOUNT_ID.get(s), SalesSetup.QST_ACCOUNT_ID.get(s),
            SalesSetup.PST_ACCOUNT_ID.get(s), categoryAccounts(uow, companyId, s.id())));
  }

  private static Map<Long, Long> categoryAccounts(UnitOfWork uow, long companyId, long setupId) {
    Map<Long, Long> out = new HashMap<>();
    Select.from(SalesCategoryAccount.DEF).where(SalesCategoryAccount.SETUP_ID.eq(setupId))
        .where(SalesCategoryAccount.IS_ENABLED.eq(true)).list(uow, companyId)
        .forEach(a -> out.put(SalesCategoryAccount.PRODUCT_CATEGORY_ID.get(a),
            SalesCategoryAccount.REVENUE_ACCOUNT_ID.get(a)));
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

  /**
   * A posted document with a tax exemption (§19.7): its amount before tax in
   * the base currency, below zero for a credit note.
   */
  public record ExemptSale(long id, String invoiceNo, InvoiceKind kind, LocalDate invoiceDate, String customerNo,
      String customerName, String holder, String exemptionCode, String exemptionNumber, BigDecimal baseSubtotal) {
  }

  /** The posted documents with a tax exemption dated {@code from} to {@code to}, of one type when given. */
  public List<ExemptSale> exemptSales(UnitOfWork uow, long companyId, LocalDate from, LocalDate to, String code) {
    String sql = """
        SELECT i.id, i.invoice_no, i.kind, i.invoice_date, c.customer_no, i.bill_to_name, i.tax_exemption_holder,
               i.tax_exemption_code, i.tax_exemption_number,
               CASE WHEN i.kind = 'CREDIT_NOTE' THEN -i.base_subtotal ELSE i.base_subtotal END
        FROM posted_sales_invoices i
        JOIN customers c ON c.company_id = i.company_id AND c.id = i.customer_id
        WHERE i.company_id = ? AND i.tax_exemption_code IS NOT NULL AND i.invoice_date BETWEEN ? AND ?""";
    Jdbc.RowMapper<ExemptSale> row = rs -> new ExemptSale(rs.getLong(1), rs.getString(2),
        InvoiceKind.valueOf(rs.getString(3)), rs.getObject(4, LocalDate.class), rs.getString(5), rs.getString(6),
        rs.getString(7), rs.getString(8), rs.getString(9), rs.getBigDecimal(10));
    String order = " ORDER BY i.invoice_date, i.invoice_no";
    return code == null
        ? Jdbc.queryList(uow, sql + order, row, companyId, from, to)
        : Jdbc.queryList(uow, sql + " AND i.tax_exemption_code = ?" + order, row, companyId, from, to, code);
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
          credited_invoice_id, currency_id, invoice_date, due_date, place_of_supply, tax_exemption_code,
          tax_exemption_number, tax_exemption_holder, location_id, customer_reference, sales_staff_id, notes,
          discount_percent, discount_amount, discount_reason_code, subtotal,
          line_discount_total, order_discount_total, gst_amount, hst_amount, qst_amount, pst_amount, tax_total, total,
          credited_total, exchange_rate, base_subtotal, base_total, bill_to_name, bill_to_address_line1,
          bill_to_address_line2, bill_to_city, bill_to_province_code, bill_to_postal_code, bill_to_country_code,
          posted_at, posted_by, staff_id, journal_entry_id, created_at, created_by, updated_at, updated_by)
        SELECT id, company_id, version + 1, ?, kind, 'POSTED', customer_id, credited_invoice_id, currency_id,
          invoice_date, due_date, place_of_supply, tax_exemption_code, tax_exemption_number, tax_exemption_holder,
          location_id, customer_reference, sales_staff_id, notes, discount_percent, discount_amount,
          discount_reason_code, ?, line_discount_total, order_discount_total,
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
          credited_line_id, credit_kind, return_to_stock, description, quantity, unit_of_measure_id, unit_quantity,
          stock_quantity, list_price, price_date, price_date_reason_code, unit_price, price_override_reason_code,
          discount_percent, discount_amount, discount_reason_code, order_discount_amount, tax_category_code,
          line_amount, tax_amount, sales_staff_id, created_at, created_by, updated_at, updated_by)
        SELECT id, company_id, version, invoice_id, line_no, product_id, credited_line_id, credit_kind, return_to_stock,
          description, quantity, unit_of_measure_id, unit_quantity, stock_quantity, list_price, price_date,
          price_date_reason_code, unit_price, price_override_reason_code,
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
      BigDecimal orderDiscountTotal, BigDecimal subtotal, BigDecimal taxTotal, BigDecimal total, LocalDate dueDate,
      String taxExemptionCode, String taxExemptionNumber, String taxExemptionHolder, Instant at, long userId) {
  }

  public record SaleDraftLine(long lineNo, Long productId, String description, BigDecimal quantity,
      Long unitOfMeasureId, BigDecimal unitQuantity, BigDecimal stockQuantity, BigDecimal listPrice,
      BigDecimal unitPrice, String priceOverrideReasonCode, BigDecimal discountPercent, BigDecimal discountAmount,
      String discountReasonCode, BigDecimal orderDiscountAmount, String taxCategoryCode, BigDecimal lineAmount,
      BigDecimal taxAmount, Long salesStaffId, LocalDate priceDate, String priceDateReasonCode) {
  }

  /**
   * Writes the draft and its lines; returns its id. {@code kind}
   * CREDIT_NOTE: a credit note of no invoice (SalesApi.postReturn), its
   * lines bringing their goods back.
   */
  public long insertSaleDraft(UnitOfWork uow, InvoiceKind kind, SaleDraft d, List<SaleDraftLine> lines) {
    WriteContext ctx = new WriteContext(d.companyId(), d.userId(), d.at());
    long id = Insert.into(SalesInvoice.DEF)
        .set(SalesInvoice.KIND, kind)
        .set(SalesInvoice.STATUS, InvoiceStatus.DRAFT)
        .set(SalesInvoice.CUSTOMER_ID, d.customerId())
        .set(SalesInvoice.CREDITED_INVOICE_ID, null)
        .set(SalesInvoice.CURRENCY_ID, d.currencyId())
        .set(SalesInvoice.INVOICE_DATE, d.date())
        .set(SalesInvoice.DUE_DATE, d.dueDate() != null ? d.dueDate() : d.date())
        .set(SalesInvoice.PLACE_OF_SUPPLY, d.placeOfSupply())
        .set(SalesInvoice.TAX_EXEMPTION_CODE, d.taxExemptionCode())
        .set(SalesInvoice.TAX_EXEMPTION_NUMBER, d.taxExemptionNumber())
        .set(SalesInvoice.TAX_EXEMPTION_HOLDER, d.taxExemptionHolder())
        .set(SalesInvoice.LOCATION_ID, d.locationId())
        .set(SalesInvoice.CUSTOMER_REFERENCE, d.customerReference())
        .set(SalesInvoice.SALES_STAFF_ID, d.salesStaffId())
        .set(SalesInvoice.NOTES, null)
        .set(SalesInvoice.DISCOUNT_PERCENT, d.discountPercent())
        .set(SalesInvoice.DISCOUNT_AMOUNT, d.discountAmount())
        .set(SalesInvoice.DISCOUNT_REASON_CODE, d.discountReasonCode())
        .set(SalesInvoice.SUBTOTAL, d.subtotal())
        .set(SalesInvoice.LINE_DISCOUNT_TOTAL, d.lineDiscountTotal())
        .set(SalesInvoice.ORDER_DISCOUNT_TOTAL, d.orderDiscountTotal())
        .set(SalesInvoice.GST_AMOUNT, BigDecimal.ZERO)
        .set(SalesInvoice.HST_AMOUNT, BigDecimal.ZERO)
        .set(SalesInvoice.QST_AMOUNT, BigDecimal.ZERO)
        .set(SalesInvoice.PST_AMOUNT, BigDecimal.ZERO)
        .set(SalesInvoice.TAX_TOTAL, d.taxTotal())
        .set(SalesInvoice.TOTAL, d.total())
        .run(uow, ctx);
    Insert.into(SalesInvoiceLine.DEF)
        .set(SalesInvoiceLine.INVOICE_ID, id)
        .set(SalesInvoiceLine.CREDITED_LINE_ID, null)
        .set(SalesInvoiceLine.RETURN_TO_STOCK, true)
        .runAll(uow, ctx, lines, (q, l) -> q
            .set(SalesInvoiceLine.LINE_NO, l.lineNo())
            .set(SalesInvoiceLine.PRODUCT_ID, l.productId())
            .set(SalesInvoiceLine.DESCRIPTION, l.description())
            .set(SalesInvoiceLine.QUANTITY, l.quantity())
            .set(SalesInvoiceLine.UNIT_OF_MEASURE_ID, l.unitOfMeasureId())
            .set(SalesInvoiceLine.UNIT_QUANTITY, l.unitQuantity())
            .set(SalesInvoiceLine.STOCK_QUANTITY, l.stockQuantity())
            .set(SalesInvoiceLine.LIST_PRICE, l.listPrice())
            .set(SalesInvoiceLine.PRICE_DATE, l.priceDate())
            .set(SalesInvoiceLine.PRICE_DATE_REASON_CODE, l.priceDateReasonCode())
            .set(SalesInvoiceLine.UNIT_PRICE, l.unitPrice())
            .set(SalesInvoiceLine.PRICE_OVERRIDE_REASON_CODE, l.priceOverrideReasonCode())
            .set(SalesInvoiceLine.DISCOUNT_PERCENT, l.discountPercent())
            .set(SalesInvoiceLine.DISCOUNT_AMOUNT, l.discountAmount())
            .set(SalesInvoiceLine.DISCOUNT_REASON_CODE, l.discountReasonCode())
            .set(SalesInvoiceLine.ORDER_DISCOUNT_AMOUNT, l.orderDiscountAmount())
            .set(SalesInvoiceLine.TAX_CATEGORY_CODE, l.taxCategoryCode())
            .set(SalesInvoiceLine.LINE_AMOUNT, l.lineAmount())
            .set(SalesInvoiceLine.TAX_AMOUNT, l.taxAmount())
            .set(SalesInvoiceLine.SALES_STAFF_ID, l.salesStaffId()));
    return id;
  }

  /** The posted invoices of posted lines of the company: line id -> invoice id; unknown lines left out. */
  public Map<Long, Long> invoicesOfLines(UnitOfWork uow, long companyId, Collection<Long> lineIds) {
    Map<Long, Long> out = new LinkedHashMap<>();
    if (lineIds.isEmpty()) {
      return out;
    }
    Select.from(PostedSalesInvoiceLine.DEF).where(PostedSalesInvoiceLine.DEF.id().in(lineIds)).list(uow, companyId)
        .forEach(l -> out.put(l.id(), PostedSalesInvoiceLine.INVOICE_ID.get(l)));
    return out;
  }

  /**
   * A credit note's line written to be posted in the same transaction: a
   * RETURN of a line of the invoice, priced by posting; or with a
   * {@code lineAmount}, a PRICE credit of that amount (no stock).
   */
  public record CreditDraftLine(long lineNo, long creditedLineId, Long productId, String description,
      BigDecimal quantity, Long unitOfMeasureId, BigDecimal unitQuantity, BigDecimal stockQuantity,
      BigDecimal unitPrice, String taxCategoryCode, boolean returnToStock, Long salesStaffId,
      BigDecimal lineAmount) {

    boolean isPrice() {
      return lineAmount != null;
    }
  }

  /**
   * Writes a credit note of {@code invoice} to be posted at once
   * (SalesApi.postCredit), its customer, currency, place and tax exemption the invoice's,
   * its amounts left for posting to price; returns its id.
   */
  public long insertCreditDraft(UnitOfWork uow, long companyId, PostingInvoice invoice, LocalDate date,
      Long locationId, String customerReference, List<CreditDraftLine> lines, Instant at, long userId) {
    WriteContext ctx = new WriteContext(companyId, userId, at);
    Insert<SalesInvoice> header = Insert.into(SalesInvoice.DEF)
        .set(SalesInvoice.KIND, InvoiceKind.CREDIT_NOTE)
        .set(SalesInvoice.STATUS, InvoiceStatus.DRAFT)
        .set(SalesInvoice.CUSTOMER_ID, invoice.customerId())
        .set(SalesInvoice.CREDITED_INVOICE_ID, invoice.id())
        .set(SalesInvoice.CURRENCY_ID, invoice.currencyId())
        .set(SalesInvoice.INVOICE_DATE, date)
        .set(SalesInvoice.DUE_DATE, date)
        .set(SalesInvoice.PLACE_OF_SUPPLY, invoice.placeOfSupply())
        .set(SalesInvoice.TAX_EXEMPTION_CODE, invoice.taxExemptionCode())
        .set(SalesInvoice.TAX_EXEMPTION_NUMBER, invoice.taxExemptionNumber())
        .set(SalesInvoice.TAX_EXEMPTION_HOLDER, invoice.taxExemptionHolder())
        .set(SalesInvoice.LOCATION_ID, locationId)
        .set(SalesInvoice.CUSTOMER_REFERENCE, customerReference)
        .set(SalesInvoice.SALES_STAFF_ID, invoice.salesStaffId())
        .set(SalesInvoice.NOTES, null)
        .set(SalesInvoice.DISCOUNT_PERCENT, null)
        .set(SalesInvoice.DISCOUNT_AMOUNT, null)
        .set(SalesInvoice.DISCOUNT_REASON_CODE, null);
    for (Field<SalesInvoice, BigDecimal> f : List.of(SalesInvoice.SUBTOTAL, SalesInvoice.LINE_DISCOUNT_TOTAL,
        SalesInvoice.ORDER_DISCOUNT_TOTAL, SalesInvoice.GST_AMOUNT, SalesInvoice.HST_AMOUNT, SalesInvoice.QST_AMOUNT,
        SalesInvoice.PST_AMOUNT, SalesInvoice.TAX_TOTAL, SalesInvoice.TOTAL)) {
      header.set(f, BigDecimal.ZERO);
    }
    long id = header.run(uow, ctx);
    Insert.into(SalesInvoiceLine.DEF)
        .set(SalesInvoiceLine.INVOICE_ID, id)
        .set(SalesInvoiceLine.LIST_PRICE, null)
        .set(SalesInvoiceLine.PRICE_OVERRIDE_REASON_CODE, null)
        .set(SalesInvoiceLine.DISCOUNT_PERCENT, null)
        .set(SalesInvoiceLine.DISCOUNT_AMOUNT, null)
        .set(SalesInvoiceLine.DISCOUNT_REASON_CODE, null)
        .set(SalesInvoiceLine.ORDER_DISCOUNT_AMOUNT, BigDecimal.ZERO)
        .set(SalesInvoiceLine.TAX_AMOUNT, BigDecimal.ZERO)
        .runAll(uow, ctx, lines, (q, l) -> q
            .set(SalesInvoiceLine.LINE_NO, l.lineNo())
            .set(SalesInvoiceLine.PRODUCT_ID, l.productId())
            .set(SalesInvoiceLine.CREDITED_LINE_ID, l.creditedLineId())
            .set(SalesInvoiceLine.CREDIT_KIND, l.isPrice() ? CreditKind.PRICE : CreditKind.RETURN)
            .set(SalesInvoiceLine.RETURN_TO_STOCK, !l.isPrice() && l.returnToStock())
            .set(SalesInvoiceLine.DESCRIPTION, l.description())
            .set(SalesInvoiceLine.QUANTITY, l.quantity())
            .set(SalesInvoiceLine.UNIT_OF_MEASURE_ID, l.unitOfMeasureId())
            .set(SalesInvoiceLine.UNIT_QUANTITY, l.unitQuantity())
            .set(SalesInvoiceLine.STOCK_QUANTITY, l.stockQuantity())
            .set(SalesInvoiceLine.UNIT_PRICE, l.unitPrice())
            .set(SalesInvoiceLine.TAX_CATEGORY_CODE, l.taxCategoryCode())
            .set(SalesInvoiceLine.LINE_AMOUNT, l.isPrice() ? l.lineAmount() : BigDecimal.ZERO)
            .set(SalesInvoiceLine.SALES_STAFF_ID, l.salesStaffId()));
    return id;
  }

  /** Whether the company has a posted invoice of this id (a draft posted meanwhile). */
  public boolean isPosted(UnitOfWork uow, long companyId, long id) {
    return Select.from(PostedSalesInvoice.DEF).where(PostedSalesInvoice.DEF.id().eq(id)).exists(uow, companyId);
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

  /** A RETURN credit's unit price (null: as it is) and amount, as posting priced them (§28.7). */
  public record CreditedAmount(BigDecimal unitPrice, BigDecimal amount) {
  }

  /** A RETURN credit's price and amount as posting worked them out (§28.7). */
  public void updateCreditedAmount(UnitOfWork uow, long lineId, BigDecimal unitPrice, BigDecimal amount) {
    Jdbc.update(uow, """
        UPDATE posted_sales_invoice_lines SET unit_price = COALESCE(?, unit_price), line_amount = ? WHERE id = ?""",
        unitPrice, amount, lineId);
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
