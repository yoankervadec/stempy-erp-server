package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Location;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.currencies.Currency;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.Customer;
import com.lesconstructionssapete.stempyerpserver.modules.staff.Employee;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A POS transaction, the cart (docs/ARCHITECTURE.md §33.4): one customer at
 * the counter, from the first scan to its completion or its void. Written by
 * the till only (/pos/carts, PosCartService), read in the back office
 * (/pos/transactions). The register, session and store are set when it
 * starts; the currency, place of supply and location come from the store;
 * the totals are computed on every change. Amounts in the company's base
 * currency.
 */
public final class PosTransaction extends StandardEntity {

  public static final EntityDefinition<PosTransaction> DEF = Entities.define("posTransaction", "pos_transactions",
      PosTransaction::new);

  public static final Field<PosTransaction, Long> STORE_ID = DEF.integer("storeId", "store_id",
      t -> t.storeId, (t, v) -> t.storeId = v).required().immutable();
  /** The register it is open on, or was last; resuming a suspended cart moves it. */
  public static final Field<PosTransaction, Long> REGISTER_ID = DEF.integer("registerId", "register_id",
      t -> t.registerId, (t, v) -> t.registerId = v).required().immutable();
  public static final Field<PosTransaction, Long> SESSION_ID = DEF.integer("sessionId", "session_id",
      t -> t.sessionId, (t, v) -> t.sessionId = v).required().immutable();
  public static final Field<PosTransaction, TransactionStatus> STATUS = DEF.enumeration("status", "status",
      TransactionStatus.class, t -> t.status, (t, v) -> t.status = v).readOnly();
  public static final Field<PosTransaction, Long> OPENED_BY_EMPLOYEE_ID = DEF.integer("openedByEmployeeId",
      "opened_by_employee_id", t -> t.openedByEmployeeId, (t, v) -> t.openedByEmployeeId = v).required()
      .immutable();
  /** None: a walk-in, invoiced to the store's walk-in customer at completion. */
  public static final Field<PosTransaction, Long> CUSTOMER_ID = DEF.integer("customerId", "customer_id",
      t -> t.customerId, (t, v) -> t.customerId = v);
  /** Who the sale is allocated to (§33.11): each line's, when the line names no one. */
  public static final Field<PosTransaction, Long> SALES_STAFF_ID = DEF.integer("salesStaffId", "sales_staff_id",
      t -> t.salesStaffId, (t, v) -> t.salesStaffId = v);
  public static final Field<PosTransaction, Long> CURRENCY_ID = DEF.integer("currencyId", "currency_id",
      t -> t.currencyId, (t, v) -> t.currencyId = v).readOnly();
  /** The store's province, as the tax rules name it: "CA-QC". */
  public static final Field<PosTransaction, String> PLACE_OF_SUPPLY = DEF.string("placeOfSupply",
      "place_of_supply", t -> t.placeOfSupply, (t, v) -> t.placeOfSupply = v).readOnly().maxLength(10);
  /** Where its stock leaves from: the store's default location. */
  public static final Field<PosTransaction, Long> LOCATION_ID = DEF.integer("locationId", "location_id",
      t -> t.locationId, (t, v) -> t.locationId = v).readOnly();
  public static final Field<PosTransaction, String> NOTE = DEF.string("note", "note", t -> t.note,
      (t, v) -> t.note = v).maxLength(255);

  public static final Field<PosTransaction, BigDecimal> SUBTOTAL = DEF.amount("subtotal", "subtotal",
      t -> t.subtotal, (t, v) -> t.subtotal = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> GST_AMOUNT = DEF.amount("gstAmount", "gst_amount",
      t -> t.gstAmount, (t, v) -> t.gstAmount = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> HST_AMOUNT = DEF.amount("hstAmount", "hst_amount",
      t -> t.hstAmount, (t, v) -> t.hstAmount = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> QST_AMOUNT = DEF.amount("qstAmount", "qst_amount",
      t -> t.qstAmount, (t, v) -> t.qstAmount = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> PST_AMOUNT = DEF.amount("pstAmount", "pst_amount",
      t -> t.pstAmount, (t, v) -> t.pstAmount = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> TAX_TOTAL = DEF.amount("taxTotal", "tax_total",
      t -> t.taxTotal, (t, v) -> t.taxTotal = v).readOnly();
  public static final Field<PosTransaction, BigDecimal> TOTAL = DEF.amount("total", "total", t -> t.total,
      (t, v) -> t.total = v).readOnly();

  public static final Field<PosTransaction, Instant> SUSPENDED_AT = DEF.instant("suspendedAt", "suspended_at",
      t -> t.suspendedAt, (t, v) -> t.suspendedAt = v).readOnly();
  public static final Field<PosTransaction, Long> SUSPENDED_BY_EMPLOYEE_ID = DEF.integer("suspendedByEmployeeId",
      "suspended_by_employee_id", t -> t.suspendedByEmployeeId, (t, v) -> t.suspendedByEmployeeId = v)
      .readOnly();
  public static final Field<PosTransaction, Instant> VOIDED_AT = DEF.instant("voidedAt", "voided_at",
      t -> t.voidedAt, (t, v) -> t.voidedAt = v).readOnly();
  public static final Field<PosTransaction, Long> VOIDED_BY_EMPLOYEE_ID = DEF.integer("voidedByEmployeeId",
      "voided_by_employee_id", t -> t.voidedByEmployeeId, (t, v) -> t.voidedByEmployeeId = v).readOnly();
  /** A VOID reason code (§32.5); none when a cart without lines was dropped. */
  public static final Field<PosTransaction, String> VOID_REASON_CODE = DEF.string("voidReasonCode",
      "void_reason_code", t -> t.voidReasonCode, (t, v) -> t.voidReasonCode = v).readOnly();
  public static final Field<PosTransaction, String> VOID_NOTE = DEF.string("voidNote", "void_note",
      t -> t.voidNote, (t, v) -> t.voidNote = v).readOnly();

  public static final Relation<PosTransaction, PosStore> STORE_REL = DEF.manyToOne("store", () -> PosStore.DEF,
      "store_id");
  public static final Relation<PosTransaction, PosRegister> REGISTER_REL = DEF.manyToOne("register",
      () -> PosRegister.DEF, "register_id");
  public static final Relation<PosTransaction, PosSession> SESSION_REL = DEF.manyToOne("session",
      () -> PosSession.DEF, "session_id");
  public static final Relation<PosTransaction, Employee> OPENED_BY_REL = DEF.manyToOne("openedByEmployee",
      () -> Employee.DEF, "opened_by_employee_id");
  public static final Relation<PosTransaction, Customer> CUSTOMER_REL = DEF.manyToOne("customer",
      () -> Customer.DEF, "customer_id");
  public static final Relation<PosTransaction, Employee> SALES_STAFF_REL = DEF.manyToOne("salesStaff",
      () -> Employee.DEF, "sales_staff_id");
  public static final Relation<PosTransaction, Currency> CURRENCY_REL = DEF.manyToOne("currency",
      () -> Currency.DEF, "currency_id");
  public static final Relation<PosTransaction, Location> LOCATION_REL = DEF.manyToOne("location",
      () -> Location.DEF, "location_id");
  public static final Relation<PosTransaction, Employee> SUSPENDED_BY_REL = DEF.manyToOne("suspendedByEmployee",
      () -> Employee.DEF, "suspended_by_employee_id");
  public static final Relation<PosTransaction, Employee> VOIDED_BY_REL = DEF.manyToOne("voidedByEmployee",
      () -> Employee.DEF, "voided_by_employee_id");
  public static final Relation<PosTransaction, PosTransactionLine> LINES_REL = DEF.oneToMany("lines",
      () -> PosTransactionLine.DEF, "transaction_id");

  static {
    List<Field<PosTransaction, BigDecimal>> amounts = List.of(SUBTOTAL, GST_AMOUNT, HST_AMOUNT, QST_AMOUNT,
        PST_AMOUNT, TAX_TOTAL, TOTAL);
    for (Field<PosTransaction, BigDecimal> f : amounts) {
      f.money(CURRENCY_ID).rounded();
      f.defaultValue(BigDecimal.ZERO); // computed on every save; zero until the first lines
    }
    STATUS.defaultValue(TransactionStatus.OPEN);
    DEF.listColumns(STORE_ID, REGISTER_ID, STATUS, CUSTOMER_ID, OPENED_BY_EMPLOYEE_ID, TOTAL)
        .defaultSort(SortKey.desc(DEF.id()));
  }

  private Long storeId;
  private Long registerId;
  private Long sessionId;
  private TransactionStatus status;
  private Long openedByEmployeeId;
  private Long customerId;
  private Long salesStaffId;
  private Long currencyId;
  private String placeOfSupply;
  private Long locationId;
  private String note;
  private BigDecimal subtotal;
  private BigDecimal gstAmount;
  private BigDecimal hstAmount;
  private BigDecimal qstAmount;
  private BigDecimal pstAmount;
  private BigDecimal taxTotal;
  private BigDecimal total;
  private Instant suspendedAt;
  private Long suspendedByEmployeeId;
  private Instant voidedAt;
  private Long voidedByEmployeeId;
  private String voidReasonCode;
  private String voidNote;
}
