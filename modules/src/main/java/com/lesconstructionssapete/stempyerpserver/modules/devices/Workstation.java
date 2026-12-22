package com.lesconstructionssapete.stempyerpserver.modules.devices;

import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.Site;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A computer of the company (workstations, docs/ARCHITECTURE.md §36): its
 * peripherals, set up centrally, and the pairing that tells the server which
 * computer a request comes from. The pairing fields are the server's: the
 * generic routes never write them (pair and unpair do, WorkstationService).
 * The device key's hash and the install id are not fields at all.
 */
public final class Workstation extends StandardEntity {

  public static final EntityDefinition<Workstation> DEF = Entities.define("workstation", "workstations",
      Workstation::new);

  /** host or host:port: a name or IPv4 address, no scheme. */
  static final String ADDRESS_PATTERN = "[A-Za-z0-9]([A-Za-z0-9.-]*[A-Za-z0-9])?(:[0-9]{1,5})?";
  /** A print queue's name as macOS (CUPS) makes them: no space, slash, "#" or quote. */
  static final String QUEUE_PATTERN = "[A-Za-z0-9_][A-Za-z0-9_.@+-]*";

  public static final Field<Workstation, String> CODE = DEF.string("code", "code", w -> w.code,
      (w, v) -> w.code = v).required().unique().maxLength(20).pattern("\\S(.*\\S)?");
  public static final Field<Workstation, String> DESCRIPTION = DEF.string("description", "description",
      w -> w.description, (w, v) -> w.description = v).maxLength(255);

  /** The store it stands in (a STORE site): a POS session needs it to be the store account's store (§37). */
  public static final Field<Workstation, Long> SITE_ID = DEF.integer("siteId", "site_id", w -> w.siteId,
      (w, v) -> w.siteId = v);

  public static final Field<Workstation, String> RECEIPT_PRINTER_ADDRESS = DEF.string("receiptPrinterAddress",
      "receipt_printer_address", w -> w.receiptPrinterAddress, (w, v) -> w.receiptPrinterAddress = v)
      .maxLength(255).pattern(ADDRESS_PATTERN);
  /** A printer on the computer itself: the name of its raw print queue there. Never with the address. */
  public static final Field<Workstation, String> RECEIPT_PRINTER_QUEUE = DEF.string("receiptPrinterQueue",
      "receipt_printer_queue", w -> w.receiptPrinterQueue, (w, v) -> w.receiptPrinterQueue = v)
      .maxLength(127).pattern(QUEUE_PATTERN);
  public static final Field<Workstation, ReceiptPrinterWidth> RECEIPT_PRINTER_WIDTH = DEF.enumeration(
      "receiptPrinterWidth", "receipt_printer_width", ReceiptPrinterWidth.class, w -> w.receiptPrinterWidth,
      (w, v) -> w.receiptPrinterWidth = v);
  public static final Field<Workstation, CashDrawer> CASH_DRAWER = DEF.enumeration("cashDrawer", "cash_drawer",
      CashDrawer.class, w -> w.cashDrawer, (w, v) -> w.cashDrawer = v);
  public static final Field<Workstation, Boolean> CUSTOMER_DISPLAY = DEF.bool("customerDisplay",
      "customer_display", w -> w.customerDisplay, (w, v) -> w.customerDisplay = v);
  public static final Field<Workstation, String> PAYMENT_TERMINAL_ADDRESS = DEF.string("paymentTerminalAddress",
      "payment_terminal_address", w -> w.paymentTerminalAddress, (w, v) -> w.paymentTerminalAddress = v)
      .maxLength(255).pattern(ADDRESS_PATTERN);
  public static final Field<Workstation, String> PAYMENT_TERMINAL_ID = DEF.string("paymentTerminalId",
      "payment_terminal_id", w -> w.paymentTerminalId, (w, v) -> w.paymentTerminalId = v).maxLength(100);
  public static final Field<Workstation, String> LABEL_PRINTER_ADDRESS = DEF.string("labelPrinterAddress",
      "label_printer_address", w -> w.labelPrinterAddress, (w, v) -> w.labelPrinterAddress = v)
      .maxLength(255).pattern(ADDRESS_PATTERN);

  public static final Field<Workstation, Boolean> PAIRED = DEF.bool("paired", "is_paired", w -> w.paired,
      (w, v) -> w.paired = v).readOnly();
  public static final Field<Workstation, Instant> PAIRED_AT = DEF.instant("pairedAt", "paired_at",
      w -> w.pairedAt, (w, v) -> w.pairedAt = v).readOnly();
  public static final Field<Workstation, String> PAIRED_HOST = DEF.string("pairedHost", "paired_host",
      w -> w.pairedHost, (w, v) -> w.pairedHost = v).readOnly();
  /** "mac" or "win". */
  public static final Field<Workstation, String> PAIRED_PLATFORM = DEF.string("pairedPlatform",
      "paired_platform", w -> w.pairedPlatform, (w, v) -> w.pairedPlatform = v).readOnly();
  public static final Field<Workstation, String> CLIENT_VERSION = DEF.string("clientVersion", "client_version",
      w -> w.clientVersion, (w, v) -> w.clientVersion = v).readOnly();
  /** When the key was last checked (GET current, PIN sign-in), at most every few minutes. */
  public static final Field<Workstation, Instant> LAST_SEEN_AT = DEF.instant("lastSeenAt", "last_seen_at",
      w -> w.lastSeenAt, (w, v) -> w.lastSeenAt = v).readOnly();

  public static final Field<Workstation, Boolean> IS_ENABLED = DEF.enabled(w -> w.isEnabled,
      (w, v) -> w.isEnabled = v);

  public static final Relation<Workstation, Site> SITE_REL = DEF.manyToOne("site", () -> Site.DEF, "site_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4); cashDrawer and customerDisplay are never null (the column isn't). */
  static {
    CASH_DRAWER.defaultValue(CashDrawer.NONE);
    CUSTOMER_DISPLAY.defaultValue(false);
    PAIRED.defaultValue(false);
    DEF.subtitleField(DESCRIPTION)
        .listColumns(CODE, DESCRIPTION, SITE_ID, PAIRED, PAIRED_HOST, LAST_SEEN_AT, IS_ENABLED)
        .defaultSort(SortKey.asc(CODE));
  }

  private String code;
  private String description;
  private Long siteId;
  private String receiptPrinterAddress;
  private String receiptPrinterQueue;
  private ReceiptPrinterWidth receiptPrinterWidth;
  private CashDrawer cashDrawer;
  private Boolean customerDisplay;
  private String paymentTerminalAddress;
  private String paymentTerminalId;
  private String labelPrinterAddress;
  private Boolean paired;
  private Instant pairedAt;
  private String pairedHost;
  private String pairedPlatform;
  private String clientVersion;
  private Instant lastSeenAt;
  private Boolean isEnabled;
}
