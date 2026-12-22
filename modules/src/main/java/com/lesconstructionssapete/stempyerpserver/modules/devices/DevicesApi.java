package com.lesconstructionssapete.stempyerpserver.modules.devices;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * What other modules ask about the computer a request comes from
 * (docs/ARCHITECTURE.md §36.4) and the store account it is signed in with
 * (§36.6): the POS sign-in requires a paired, enabled workstation of the
 * account's store. Registered by DevicesModule.
 */
public interface DevicesApi {

  /**
   * A live workstation of the company whose key this is, enabled or not;
   * empty for no key, an unknown or a revoked one. Records that it was seen
   * (at most every few minutes), in the caller's transaction.
   *
   * @param deviceKey the X-Device-Key header as sent, or null
   */
  Optional<PairedWorkstation> workstation(UnitOfWork uow, long companyId, String deviceKey);

  /**
   * The company's live workstation with this id, enabled or not, paired or
   * not: a POS session's, whose store is checked on each request (§37.6).
   * Reads only.
   */
  Optional<PairedWorkstation> workstationById(UnitOfWork uow, long companyId, long id);

  /**
   * The user's store account in the company, enabled or not; empty when the
   * user is no store's account there (a head office account).
   */
  Optional<StoreAccountInfo> storeAccount(UnitOfWork uow, long companyId, long userId);

  /**
   * A workstation found by its key or id; siteId null: no store set.
   * cashDrawerWired: a cash drawer is set up on it (cashDrawer isn't NONE).
   * receiptColumns: the characters a receipt line holds on its printer (32
   * on 58 mm paper, 48 or 42 on 80 mm); null without a receipt printer width.
   * receiptPrinter: where its receipt printer is; null without one.
   */
  record PairedWorkstation(long id, long companyId, String code, Long siteId, boolean isEnabled,
      boolean cashDrawerWired, Integer receiptColumns, ReceiptPrinter receiptPrinter) {
  }

  /**
   * A receipt printer, one of the two set: queue, the name of a raw print
   * queue on the computer itself; address, host:port on the network (port
   * 9100 when the row names none).
   */
  record ReceiptPrinter(String queue, String address) {

    static final int DEFAULT_PORT = 9100;

    /** null when neither is set; the queue when both are (the rules refuse that). */
    static ReceiptPrinter of(String queue, String address) {
      if (queue != null) {
        return new ReceiptPrinter(queue, null);
      }
      if (address != null) {
        return new ReceiptPrinter(null, address.contains(":") ? address : address + ":" + DEFAULT_PORT);
      }
      return null;
    }
  }

  /** A store account: the store (a STORE site) its user belongs to. */
  record StoreAccountInfo(long id, long siteId, boolean isEnabled) {
  }
}
