package com.lesconstructionssapete.stempyerpserver.modules.devices;

import java.time.Clock;
import java.time.Instant;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationRepository.KeyMatch;
import com.lesconstructionssapete.stempyerpserver.modules.devices.WorkstationRepository.Pairing;
import com.lesconstructionssapete.stempyerpserver.modules.devices.operations.FindStoreAccountOperation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.operations.FindWorkstationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.operations.FindWorkstationByKeyOperation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.operations.PairWorkstationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.devices.operations.UnpairWorkstationOperation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionTokens;
import com.lesconstructionssapete.stempyerpserver.platform.security.WorkstationKeys;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * ORCHESTRATOR for workstations (docs/ARCHITECTURE.md §36): pairing a
 * computer, unpairing it, finding the one a device key is paired to; the
 * RecordRules of the generic writes; DevicesApi for other modules, and
 * WorkstationKeys for the platform's AuthFilter.
 */
public class WorkstationService implements RecordRules, DevicesApi, WorkstationKeys {

  static final String PERMISSION = "devices.workstation";
  static final String UPDATE = PERMISSION + ".update";
  static final String PAIR = PERMISSION + ".pair";

  static final String PAIR_ACTION = "pair";
  static final String UNPAIR_ACTION = "unpair";

  /** What an install id looks like: the client's UUID, or any short token. */
  private static final Pattern INSTALL_ID = Pattern.compile("[A-Za-z0-9-]{1,64}");
  private static final Set<String> PLATFORMS = Set.of("mac", "win");
  private static final Set<String> PAIR_FIELDS = Set.of("version", "installId", "host", "platform",
      "clientVersion");

  /** The pair answer: the key, shown this once, and the row as GET shows it (filled in by the controller). */
  public record PairResult(String deviceKey, long workstationId) {
    @Override
    public String toString() {
      return "PairResult[workstationId=" + workstationId + "]";
    }
  }

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final Clock clock;
  private final PairWorkstationOperation pair;
  private final UnpairWorkstationOperation unpair;
  private final FindWorkstationByKeyOperation findByKey;
  private final FindStoreAccountOperation findStoreAccount;
  private final FindWorkstationOperation findWorkstation;
  private final InventoryApi inventory;
  private final UsersApi users;
  private final Messages messages;

  public WorkstationService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, Clock clock,
      PairWorkstationOperation pair, UnpairWorkstationOperation unpair, FindWorkstationByKeyOperation findByKey,
      FindStoreAccountOperation findStoreAccount, FindWorkstationOperation findWorkstation, InventoryApi inventory,
      UsersApi users, Messages messages) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.clock = clock;
    this.pair = pair;
    this.unpair = unpair;
    this.findByKey = findByKey;
    this.findStoreAccount = findStoreAccount;
    this.findWorkstation = findWorkstation;
    this.inventory = inventory;
    this.users = users;
    this.messages = messages;
  }

  /**
   * POST {path}/{id}/pair {version, installId, host, platform, clientVersion},
   * run on the computer being paired: a new key for it. 404 for a row the
   * company doesn't have, 409 VERSION_CONFLICT for a stale version. The POS
   * sessions opened on the rows whose key changed end (§37.6), and the store
   * account's sessions bound to them (§37.8).
   */
  public PairResult pair(RequestContext rc, long id, JsonNode body) {
    permissions.require(rc, PAIR);
    if (body == null || !body.isObject()) {
      throw new ValidationFailedException("The request body must be a JSON object");
    }
    var v = Validation.check();
    for (Iterator<String> it = body.fieldNames(); it.hasNext();) {
      String f = it.next();
      if (!PAIR_FIELDS.contains(f)) {
        v.add(f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
      }
    }
    JsonNode versionNode = body.get("version");
    if (versionNode == null || versionNode.isNull()) {
      v.add("version", "REQUIRED", "is required: the version you last read");
    } else if (!versionNode.canConvertToLong() || !versionNode.isIntegralNumber() || versionNode.asLong() < 0) {
      v.add("version", "INVALID_TYPE", "must be a whole number");
    }
    String installId = text(v, body, "installId");
    String host = text(v, body, "host");
    String platform = text(v, body, "platform");
    String clientVersion = text(v, body, "clientVersion");
    v.required("installId", installId).required("host", host).maxLength("host", host, 255)
        .required("platform", platform).required("clientVersion", clientVersion)
        .maxLength("clientVersion", clientVersion, 50);
    if (installId != null && !installId.isEmpty() && !INSTALL_ID.matcher(installId).matches()) {
      v.add("installId", "INVALID_FORMAT", "must be 1 to 64 letters, digits or dashes");
    }
    if (platform != null && !platform.isEmpty() && !PLATFORMS.contains(platform)) {
      v.add("platform", "INVALID_VALUE", "must be mac or win");
    }
    v.throwIfInvalid();

    String key = SessionTokens.newToken();
    Instant now = clock.instant();
    Pairing pairing = new Pairing(SessionTokens.hash(key), installId, host, platform, clientVersion, now);
    uowFactory.run(uow -> users.endPosSessionsAt(uow, rc.companyId(), pair.execute(uow,
        new PairWorkstationOperation.Input(rc.companyId(), id, versionNode.asLong(), pairing, rc.userId(),
            rc.requestId()))));
    return new PairResult(key, id);
  }

  /**
   * POST {path}/{id}/unpair: drops the row's key, from any computer, and ends
   * the sessions opened on it, as pair does. 409 NOT_PAIRED when it has none.
   */
  public void unpair(RequestContext rc, long id) {
    permissions.require(rc, PAIR);
    Instant now = clock.instant();
    uowFactory.run(uow -> {
      unpair.execute(uow, new UnpairWorkstationOperation.Input(rc.companyId(), id, rc.userId(), rc.requestId(),
          now));
      users.endPosSessionsAt(uow, rc.companyId(), List.of(id));
    });
  }

  /**
   * GET {path}/current: the id of the request company's row this key is
   * paired to, enabled or not; 404 DEVICE_NOT_PAIRED for no key, an unknown
   * or a revoked one (the client then drops its key). No permission: it is
   * the caller's own computer.
   */
  public long current(RequestContext rc, String deviceKey) {
    Instant now = clock.instant();
    return uowFactory.execute(uow -> findByKey.execute(uow, new FindWorkstationByKeyOperation.Input(
        rc.companyId(), deviceKey, now)))
        .map(KeyMatch::id)
        .orElseThrow(() -> new ResourceNotFoundException("DEVICE_NOT_PAIRED",
            "This computer is not paired to a workstation of this company"));
  }

  /**
   * POST {path}/current/test-print: the receipt printer's test page for this
   * computer, in the caller's language, and where to send it. 404
   * DEVICE_NOT_PAIRED as GET current. No permission: it is the caller's own
   * computer, and nothing is recorded.
   */
  public WorkstationTestPage.Page testPrint(RequestContext rc, String deviceKey) {
    Instant now = clock.instant();
    KeyMatch w = uowFactory.execute(uow -> findByKey.execute(uow, new FindWorkstationByKeyOperation.Input(
        rc.companyId(), deviceKey, now)))
        .orElseThrow(() -> new ResourceNotFoundException("DEVICE_NOT_PAIRED",
            "This computer is not paired to a workstation of this company"));
    return WorkstationTestPage.of(w.code(), w.receiptColumns(), w.receiptPrinter(), w.cashDrawerWired(),
        (key, params) -> messages.text(rc.language(), "testPrint." + key, params).orElse(key));
  }

  // ---- DevicesApi ----

  @Override
  public Optional<PairedWorkstation> workstation(UnitOfWork uow, long companyId, String deviceKey) {
    return findByKey.execute(uow, new FindWorkstationByKeyOperation.Input(companyId, deviceKey, clock.instant()))
        .map(w -> new PairedWorkstation(w.id(), companyId, w.code(), w.siteId(), w.isEnabled(),
            w.cashDrawerWired(), w.receiptColumns(), w.receiptPrinter()));
  }

  @Override
  public Optional<PairedWorkstation> workstationById(UnitOfWork uow, long companyId, long id) {
    return findWorkstation.execute(uow, new FindWorkstationOperation.Input(companyId, id))
        .map(w -> new PairedWorkstation(w.id(), companyId, w.code(), w.siteId(), w.isEnabled(),
            w.cashDrawerWired(), w.receiptColumns(), w.receiptPrinter()));
  }

  @Override
  public Optional<StoreAccountInfo> storeAccount(UnitOfWork uow, long companyId, long userId) {
    return findStoreAccount.execute(uow, new FindStoreAccountOperation.Input(companyId, userId));
  }

  // ---- WorkstationKeys ----

  @Override
  public Optional<Long> workstationId(long companyId, String deviceKey) {
    if (deviceKey == null || deviceKey.isBlank()) {
      return Optional.empty();
    }
    return uowFactory.execute(uow -> workstation(uow, companyId, deviceKey))
        .filter(PairedWorkstation::isEnabled).map(PairedWorkstation::id);
  }

  // ---- RecordRules ----

  /**
   * Its site is a store (NOT_A_STORE); the receipt printer is on the network
   * (an address) or on the computer (a queue), not both (NOT_APPLICABLE on the
   * queue); a drawer kicked through the receipt printer needs one (REQUIRED
   * on the address); each address's port is 1 to 65535.
   */
  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    if (record.get(Workstation.SITE_ID.name()) instanceof Long site) {
      StoreSites.requireStore(v, Workstation.SITE_ID.name(), inventory.sites(uow, rc.companyId(), Set.of(site))
          .get(site));
    }
    boolean onNetwork = record.get(Workstation.RECEIPT_PRINTER_ADDRESS.name()) != null;
    boolean onComputer = record.get(Workstation.RECEIPT_PRINTER_QUEUE.name()) != null;
    if (onNetwork && onComputer) {
      v.add(Workstation.RECEIPT_PRINTER_QUEUE.name(), "NOT_APPLICABLE",
          "the receipt printer has an address: it is on the network, not on this computer");
    }
    if (CashDrawer.RECEIPT_PRINTER.name().equals(String.valueOf(record.get(Workstation.CASH_DRAWER.name())))
        && !onNetwork && !onComputer) {
      v.add(Workstation.RECEIPT_PRINTER_ADDRESS.name(), "REQUIRED",
          "is required, or the receipt printer's queue: the cash drawer opens through the receipt printer");
    }
    for (var f : new String[] { Workstation.RECEIPT_PRINTER_ADDRESS.name(),
        Workstation.PAYMENT_TERMINAL_ADDRESS.name(), Workstation.LABEL_PRINTER_ADDRESS.name() }) {
      if (record.get(f) instanceof String address && address.contains(":")) {
        int port = Integer.parseInt(address.substring(address.lastIndexOf(':') + 1));
        if (port < 1 || port > 65535) {
          v.add(f, "INVALID_PORT", "has a port outside 1 to 65535");
        }
      }
    }
  }

  private static String text(Validation v, JsonNode body, String field) {
    JsonNode n = body.get(field);
    if (n == null || n.isNull()) {
      return null;
    }
    if (!n.isTextual()) {
      v.add(field, "INVALID_TYPE", "must be a string");
      return null;
    }
    return n.textValue().strip();
  }
}
