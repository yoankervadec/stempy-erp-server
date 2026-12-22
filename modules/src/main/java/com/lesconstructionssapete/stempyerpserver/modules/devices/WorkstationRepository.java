package com.lesconstructionssapete.stempyerpserver.modules.devices;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;

/**
 * The pairing columns of workstations (docs/ARCHITECTURE.md §36.3), which the
 * generic routes never write. Every statement names the company and live
 * rows only. Times are bound from Java.
 */
public class WorkstationRepository {

  /** A live row, locked, as pairing needs it. */
  public record LockedWorkstation(long id, long version, String code, boolean paired, String pairedHost,
      String installId, String pairedPlatform, String clientVersion, Instant pairedAt) {
  }

  /** A live row found by its key. */
  /** @param siteId null: no store set */
  public record KeyMatch(long id, String code, Long siteId, boolean isEnabled, Instant lastSeenAt,
      boolean cashDrawerWired, Integer receiptColumns, DevicesApi.ReceiptPrinter receiptPrinter) {
  }

  /** What pairing writes. */
  public record Pairing(byte[] keyHash, String installId, String host, String platform, String clientVersion,
      Instant at) {
  }

  public Optional<LockedWorkstation> findForUpdate(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, """
        SELECT id, version, code, is_paired, paired_host, install_id, paired_platform, client_version, paired_at
        FROM workstations
        WHERE company_id = ? AND id = ? AND deleted_at IS NULL
        FOR UPDATE""",
        rs -> new LockedWorkstation(rs.getLong("id"), rs.getLong("version"), rs.getString("code"),
            rs.getBoolean("is_paired"), rs.getString("paired_host"), rs.getString("install_id"),
            rs.getString("paired_platform"), rs.getString("client_version"), Timestamps.read(rs, "paired_at")),
        companyId, id);
  }

  /** The company's other live rows paired to this install, locked. */
  public List<LockedWorkstation> findPairedToInstallForUpdate(UnitOfWork uow, long companyId, String installId,
      long exceptId) {
    return Jdbc.queryList(uow, """
        SELECT id, version, code, is_paired, paired_host, install_id, paired_platform, client_version, paired_at
        FROM workstations
        WHERE company_id = ? AND install_id = ? AND id <> ? AND is_paired = TRUE AND deleted_at IS NULL
        ORDER BY id
        FOR UPDATE""",
        rs -> new LockedWorkstation(rs.getLong("id"), rs.getLong("version"), rs.getString("code"),
            rs.getBoolean("is_paired"), rs.getString("paired_host"), rs.getString("install_id"),
            rs.getString("paired_platform"), rs.getString("client_version"), Timestamps.read(rs, "paired_at")),
        companyId, installId, exceptId);
  }

  /** Pairs the row (replacing any key it had) and bumps its version. */
  public void pair(UnitOfWork uow, long companyId, long id, Pairing p, long userId) {
    Jdbc.update(uow, """
        UPDATE workstations
        SET is_paired = TRUE, device_key_hash = ?, install_id = ?, paired_at = ?, paired_host = ?,
          paired_platform = ?, client_version = ?, last_seen_at = ?,
          version = version + 1, updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ? AND deleted_at IS NULL""",
        p.keyHash(), p.installId(), p.at(), p.host(), p.platform(), p.clientVersion(), p.at(), p.at(), userId,
        companyId, id);
  }

  /** Drops the row's key and what the computer said about itself; bumps its version. */
  public void unpair(UnitOfWork uow, long companyId, long id, Instant now, long userId) {
    Jdbc.update(uow, """
        UPDATE workstations
        SET is_paired = FALSE, device_key_hash = NULL, install_id = NULL, paired_at = NULL, paired_host = NULL,
          paired_platform = NULL, client_version = NULL,
          version = version + 1, updated_at = ?, updated_by = ?
        WHERE company_id = ? AND id = ? AND deleted_at IS NULL""",
        now, userId, companyId, id);
  }

  /** The company's live row holding this key hash. */
  public Optional<KeyMatch> findByKey(UnitOfWork uow, long companyId, byte[] keyHash) {
    return Jdbc.queryFirst(uow, """
        SELECT id, code, site_id, is_enabled, last_seen_at, cash_drawer, receipt_printer_width,
          receipt_printer_queue, receipt_printer_address
        FROM workstations
        WHERE device_key_hash = ? AND company_id = ? AND deleted_at IS NULL""",
        rs -> new KeyMatch(rs.getLong("id"), rs.getString("code"), rs.getObject("site_id", Long.class),
            rs.getBoolean("is_enabled"), Timestamps.read(rs, "last_seen_at"),
            !CashDrawer.NONE.name().equals(rs.getString("cash_drawer")),
            ReceiptPrinterWidth.columnsOf(rs.getString("receipt_printer_width")),
            DevicesApi.ReceiptPrinter.of(rs.getString("receipt_printer_queue"),
                rs.getString("receipt_printer_address"))),
        keyHash, companyId);
  }

  /** The company's live workstation with this id, paired or not: a POS session's, checked on each request. */
  public Optional<KeyMatch> findLive(UnitOfWork uow, long companyId, long id) {
    return Select.from(Workstation.DEF).where(Workstation.DEF.id().eq(id)).first(uow, companyId)
        .map(w -> new KeyMatch(w.id(), Workstation.CODE.get(w), Workstation.SITE_ID.get(w),
            Boolean.TRUE.equals(Workstation.IS_ENABLED.get(w)), Workstation.LAST_SEEN_AT.get(w),
            Workstation.CASH_DRAWER.get(w) != CashDrawer.NONE,
            ReceiptPrinterWidth.columnsOf(Workstation.RECEIPT_PRINTER_WIDTH.get(w) == null ? null
                : Workstation.RECEIPT_PRINTER_WIDTH.get(w).name()),
            DevicesApi.ReceiptPrinter.of(Workstation.RECEIPT_PRINTER_QUEUE.get(w),
                Workstation.RECEIPT_PRINTER_ADDRESS.get(w))));
  }

  /** last_seen_at only: not a change of the record (no version, no audit). */
  public void touch(UnitOfWork uow, long companyId, long id, Instant now) {
    Jdbc.update(uow, "UPDATE workstations SET last_seen_at = ? WHERE company_id = ? AND id = ?", now, companyId,
        id);
  }
}
