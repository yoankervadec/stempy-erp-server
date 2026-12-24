package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;

/**
 * The bodies of the cart's own routes (docs/ARCHITECTURE.md §33.4), read and
 * checked before any transaction: every problem as one 422. Pure.
 */
final class CartForms {

  /** Scans one request may carry: a coalesced burst, not a pallet. */
  static final int MAX_SCANS = 100;
  static final int MAX_CODE = 50;

  /** What a new cart may say: the rest is the till's. */
  static final Set<String> START_FIELDS = Set.of("customerId", "salesStaffId", "note", "discountPercent",
      "discountAmount", "discountReasonCode", "lines", "accountPayment", "taxExemptionCode", "taxExemptionNumber",
      "taxExemptionHolder", "isQuote", "isOrder", "fulfillment", "requestedDate", "deliveryAddressLine1",
      "deliveryAddressLine2", "deliveryCity", "deliveryProvinceCode", "deliveryPostalCode", "deliveryCountryCode",
      "depositOrderId", "orderPayment", TillApprovals.FIELD);

  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();

  private CartForms() {
  }

  /** One scan: a barcode or product number, and how many (default 1). */
  record Scan(String code, BigDecimal quantity) {
  }

  /** POST /pos/carts/{id}/suspend {note, version}: both optional. Saving a quote takes the same. */
  record Suspend(String note, Long version) {
  }

  /** POST /pos/carts/{id}/scans {scans, approval}. */
  record Scans(List<Scan> scans, TillApprovals.Approval approval) {
  }

  /**
   * POST /pos/carts/{id}/void {reasonCode, note, version, approval}: the
   * reason is required once the cart has lines.
   */
  record Void(String reasonCode, String note, Long version, TillApprovals.Approval approval) {
  }

  /**
   * One line to bring back, how many, and where its goods go (null: the
   * cart's): a sale line of a completed receipt (lineId), or without a
   * receipt a product by its code (a barcode, whose quantity multiplies, or
   * a product number) or its id. Exactly one of the three.
   */
  record Return(Long lineId, String code, Long productId, BigDecimal quantity, Long locationId) {

    boolean noReceipt() {
      return lineId == null;
    }
  }

  /** POST /pos/receipts/{id}/post-void {reasonCode, approval}. */
  record PostVoid(String reasonCode, TillApprovals.Approval approval) {
  }

  /** POST /pos/carts/{id}/returns {lines, version, approval}. */
  record Returns(List<Return> lines, Long version, TillApprovals.Approval approval) {
  }

  /** A document body for the cart, and the approval that came with it (null: none). */
  record Change(Map<String, Object> fields, TillApprovals.Approval approval) {
  }

  /**
   * POST /pos/carts {customerId, salesStaffId, note, discount..., lines,
   * approval}: as a document body, the till's fields refused.
   */
  static Change start(JsonNode body) {
    JsonNode b = object(body);
    Validation v = Validation.check();
    for (Iterator<String> it = b.fieldNames(); it.hasNext();) {
      String f = it.next();
      if (!START_FIELDS.contains(f)) {
        boolean server = PosTransaction.DEF.field(f).isPresent();
        v.add(f, server ? "READ_ONLY" : "UNKNOWN_FIELD", server ? "is set by the till" : "unknown field '" + f + "'");
      }
    }
    TillApprovals.Approval approval = TillApprovals.read(v, b);
    v.throwIfInvalid();
    return new Change(asMap(TillApprovals.withoutApproval(b)), approval);
  }

  /** A PATCH body, as the document routes take it, and its approval. */
  static Change patch(JsonNode body) {
    JsonNode b = object(body);
    Validation v = Validation.check();
    TillApprovals.Approval approval = TillApprovals.read(v, b);
    v.throwIfInvalid();
    return new Change(asMap(TillApprovals.withoutApproval(b)), approval);
  }

  /** POST /pos/carts/{id}/resume {approval}, optional. */
  static TillApprovals.Approval resume(JsonNode body) {
    JsonNode b = object(body);
    Validation v = Validation.check();
    unknown(v, b, "", Set.of(TillApprovals.FIELD));
    TillApprovals.Approval approval = TillApprovals.read(v, b);
    if (!v.isValid() && approval != null) {
      approval.wipe();
    }
    v.throwIfInvalid();
    return approval;
  }

  /** POST /pos/carts/{id}/scans {"scans": [{"code", "quantity"}], approval}. */
  static Scans scans(JsonNode body) {
    JsonNode b = object(body);
    Validation v = Validation.check();
    unknown(v, b, "", Set.of("scans", TillApprovals.FIELD));
    JsonNode list = b.get("scans");
    List<Scan> out = new ArrayList<>();
    if (list == null || list.isNull()) {
      v.add("scans", "REQUIRED", "is required: the codes scanned");
    } else if (!list.isArray() || list.isEmpty()) {
      v.add("scans", "INVALID_TYPE", "must be a list of {code, quantity}");
    } else if (list.size() > MAX_SCANS) {
      v.add("scans", "TOO_MANY", "at most " + MAX_SCANS + " scans", Validation.params("max", MAX_SCANS));
    } else {
      for (int i = 0; i < list.size(); i++) {
        String at = "scans[" + i + "]";
        JsonNode s = list.get(i);
        if (!s.isObject()) {
          v.add(at, "INVALID_TYPE", "must be an object {code, quantity}");
          continue;
        }
        unknown(v, s, at + ".", Set.of("code", "quantity"));
        JsonNode c = s.get("code");
        String code = c != null && c.isTextual() ? c.textValue().strip() : null;
        if (c == null || c.isNull()) {
          v.add(at + ".code", "REQUIRED", "is required");
        } else if (code == null) {
          v.add(at + ".code", "INVALID_TYPE", "must be a string");
        } else if (code.isEmpty()) {
          v.add(at + ".code", "REQUIRED", "is required");
          code = null;
        } else if (code.length() > MAX_CODE) {
          v.add(at + ".code", "TOO_LONG", "at most " + MAX_CODE + " characters", Validation.params("max", MAX_CODE));
          code = null;
        }
        BigDecimal quantity = quantity(v, at + ".quantity", s.get("quantity"));
        if (code != null && quantity != null) {
          out.add(new Scan(code, quantity));
        }
      }
    }
    TillApprovals.Approval approval = TillApprovals.read(v, b);
    if (!v.isValid() && approval != null) {
      approval.wipe();
    }
    v.throwIfInvalid();
    return new Scans(List.copyOf(out), approval);
  }

  static Suspend suspend(JsonNode body) {
    JsonNode b = object(body);
    Validation v = Validation.check();
    unknown(v, b, "", Set.of("note", "version"));
    String note = note(v, "note", b.get("note"));
    Long version = version(v, b.get("version"));
    v.throwIfInvalid();
    return new Suspend(note, version);
  }

  static Void voidCart(JsonNode body) {
    JsonNode b = object(body);
    Validation v = Validation.check();
    unknown(v, b, "", Set.of("reasonCode", "note", "version", TillApprovals.FIELD));
    String reason = null;
    JsonNode r = b.get("reasonCode");
    if (r != null && !r.isNull()) {
      if (!r.isTextual()) {
        v.add("reasonCode", "INVALID_TYPE", "must be a string");
      } else {
        reason = r.textValue().strip();
        v.maxLength("reasonCode", reason, 20);
        if (reason.isEmpty()) {
          reason = null;
        }
      }
    }
    String note = note(v, "note", b.get("note"));
    Long version = version(v, b.get("version"));
    TillApprovals.Approval approval = TillApprovals.read(v, b);
    if (!v.isValid() && approval != null) {
      approval.wipe();
    }
    v.throwIfInvalid();
    return new Void(reason, note, version, approval);
  }

  /**
   * POST /pos/carts/{id}/returns {"lines": [{lineId | code | productId,
   * quantity, locationId}], version, approval}: at most MAX_SCANS lines, each
   * naming exactly one of lineId (with a receipt), code or productId (without
   * one: ONE_OF on the line), each quantity above zero (default 1).
   */
  static Returns returns(JsonNode body) {
    JsonNode b = object(body);
    Validation v = Validation.check();
    unknown(v, b, "", Set.of("lines", "version", TillApprovals.FIELD));
    JsonNode list = b.get("lines");
    List<Return> out = new ArrayList<>();
    if (list == null || list.isNull()) {
      v.add("lines", "REQUIRED", "is required: the lines to bring back");
    } else if (!list.isArray() || list.isEmpty()) {
      v.add("lines", "INVALID_TYPE", "must be a list of {lineId | code | productId, quantity, locationId}");
    } else if (list.size() > MAX_SCANS) {
      v.add("lines", "TOO_MANY", "at most " + MAX_SCANS + " lines", Validation.params("max", MAX_SCANS));
    } else {
      for (int i = 0; i < list.size(); i++) {
        String at = "lines[" + i + "]";
        JsonNode l = list.get(i);
        if (!l.isObject()) {
          v.add(at, "INVALID_TYPE", "must be an object {lineId | code | productId, quantity, locationId}");
          continue;
        }
        unknown(v, l, at + ".", Set.of("lineId", "code", "productId", "quantity", "locationId"));
        int named = 0;
        for (String f : List.of("lineId", "code", "productId")) {
          named += l.hasNonNull(f) ? 1 : 0;
        }
        if (named != 1) {
          v.add(at, "ONE_OF", "name the line sold (lineId), or without a receipt the product (code or productId)",
              Validation.params("fields", List.of("lineId", "code", "productId")));
          continue;
        }
        Long lineId = id(v, at + ".lineId", l.get("lineId"), false);
        Long productId = id(v, at + ".productId", l.get("productId"), false);
        String code = null;
        JsonNode c = l.get("code");
        if (c != null && !c.isNull()) {
          if (!c.isTextual() || c.textValue().isBlank()) {
            v.add(at + ".code", "INVALID_TYPE", "must be a barcode or a product number");
          } else if (c.textValue().strip().length() > MAX_CODE) {
            v.add(at + ".code", "TOO_LONG", "at most " + MAX_CODE + " characters",
                Validation.params("max", MAX_CODE));
          } else {
            code = c.textValue().strip();
          }
        }
        Long locationId = id(v, at + ".locationId", l.get("locationId"), false);
        BigDecimal quantity = quantity(v, at + ".quantity", l.get("quantity"));
        if ((lineId != null || productId != null || code != null) && quantity != null) {
          out.add(new Return(lineId, code, productId, quantity, locationId));
        }
      }
    }
    Long version = version(v, b.get("version"));
    TillApprovals.Approval approval = TillApprovals.read(v, b);
    if (!v.isValid() && approval != null) {
      approval.wipe();
    }
    v.throwIfInvalid();
    return new Returns(List.copyOf(out), version, approval);
  }

  /** The price adjustments route's request: the sale lines of completed receipts whose price dropped. */
  record PriceAdjustments(List<Long> lineIds, Long version, TillApprovals.Approval approval) {
  }

  /**
   * POST /pos/carts/{id}/price-adjustments {"lines": [{lineId}], version,
   * approval} (§33.10, step 5c): at most MAX_SCANS lines, each a lineId.
   */
  static PriceAdjustments priceAdjustments(JsonNode body) {
    JsonNode b = object(body);
    Validation v = Validation.check();
    unknown(v, b, "", Set.of("lines", "version", TillApprovals.FIELD));
    JsonNode list = b.get("lines");
    List<Long> out = new ArrayList<>();
    if (list == null || list.isNull()) {
      v.add("lines", "REQUIRED", "is required: the lines sold whose price dropped");
    } else if (!list.isArray() || list.isEmpty()) {
      v.add("lines", "INVALID_TYPE", "must be a list of {lineId}");
    } else if (list.size() > MAX_SCANS) {
      v.add("lines", "TOO_MANY", "at most " + MAX_SCANS + " lines", Validation.params("max", MAX_SCANS));
    } else {
      for (int i = 0; i < list.size(); i++) {
        String at = "lines[" + i + "]";
        JsonNode l = list.get(i);
        if (!l.isObject()) {
          v.add(at, "INVALID_TYPE", "must be an object {lineId}");
          continue;
        }
        unknown(v, l, at + ".", Set.of("lineId"));
        Long lineId = id(v, at + ".lineId", l.get("lineId"), true);
        if (lineId != null) {
          out.add(lineId);
        }
      }
    }
    Long version = version(v, b.get("version"));
    TillApprovals.Approval approval = TillApprovals.read(v, b);
    if (!v.isValid() && approval != null) {
      approval.wipe();
    }
    v.throwIfInvalid();
    return new PriceAdjustments(List.copyOf(out), version, approval);
  }

  /** POST /pos/receipts/{id}/post-void {reasonCode, approval}: reasonCode REQUIRED, a VOID reason code. */
  static PostVoid postVoid(JsonNode body) {
    JsonNode b = object(body);
    Validation v = Validation.check();
    unknown(v, b, "", Set.of("reasonCode", TillApprovals.FIELD));
    String reason = null;
    JsonNode r = b.get("reasonCode");
    if (r == null || r.isNull() || r.isTextual() && r.textValue().isBlank()) {
      v.add("reasonCode", "REQUIRED", "is required: why the receipt is post-voided");
    } else if (!r.isTextual()) {
      v.add("reasonCode", "INVALID_TYPE", "must be a string");
    } else {
      reason = r.textValue().strip();
      v.maxLength("reasonCode", reason, 20);
    }
    TillApprovals.Approval approval = TillApprovals.read(v, b);
    if (!v.isValid() && approval != null) {
      approval.wipe();
    }
    v.throwIfInvalid();
    return new PostVoid(reason, approval);
  }

  // ---- values ----

  private static Long id(Validation v, String field, JsonNode n, boolean required) {
    if (n == null || n.isNull()) {
      if (required) {
        v.add(field, "REQUIRED", "is required");
      }
      return null;
    }
    if (!n.canConvertToExactIntegral() || !n.canConvertToLong() || n.longValue() <= 0) {
      v.add(field, "INVALID_TYPE", "must be an id");
      return null;
    }
    return n.longValue();
  }

  /** Above zero, at most 4 decimals; 1 when left out. */
  private static BigDecimal quantity(Validation v, String field, JsonNode n) {
    if (n == null || n.isNull()) {
      return BigDecimal.ONE;
    }
    BigDecimal q;
    try {
      q = n.isNumber() ? n.decimalValue() : n.isTextual() ? new BigDecimal(n.textValue().strip()) : null;
    } catch (NumberFormatException e) {
      q = null;
    }
    if (q == null) {
      v.add(field, "INVALID_TYPE", "must be a number such as 2 or \"1.5\"");
      return null;
    }
    if (q.signum() <= 0) {
      v.add(field, "MUST_BE_POSITIVE", "must be above zero");
      return null;
    }
    if (q.stripTrailingZeros().scale() > 4) {
      v.add(field, "TOO_MANY_DECIMALS", "must have at most 4 decimals", Validation.params("scale", 4));
      return null;
    }
    if (q.compareTo(new BigDecimal("1000000")) > 0) {
      v.add(field, "TOO_LARGE", "must be at most 1000000", Validation.params("max", 1000000));
      return null;
    }
    return q;
  }

  private static String note(Validation v, String field, JsonNode n) {
    if (n == null || n.isNull()) {
      return null;
    }
    if (!n.isTextual()) {
      v.add(field, "INVALID_TYPE", "must be a string");
      return null;
    }
    String note = n.textValue().strip();
    v.maxLength(field, note, 255);
    return note.isEmpty() ? null : note;
  }

  private static Long version(Validation v, JsonNode n) {
    if (n == null || n.isNull()) {
      return null;
    }
    if (!n.canConvertToExactIntegral() || !n.canConvertToLong() || n.longValue() < 0) {
      v.add("version", "INVALID_VALUE", "must be an integer");
      return null;
    }
    return n.longValue();
  }

  private static void unknown(Validation v, JsonNode node, String prefix, Set<String> known) {
    for (Iterator<String> it = node.fieldNames(); it.hasNext();) {
      String f = it.next();
      if (!known.contains(f)) {
        v.add(prefix + f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
      }
    }
  }

  private static JsonNode object(JsonNode body) {
    if (body == null || body.isNull() || body.isMissingNode()) {
      return JsonNodeFactory.instance.objectNode();
    }
    if (!body.isObject()) {
      throw new ValidationFailedException("The request body must be a JSON object");
    }
    return body;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> asMap(JsonNode node) {
    return new LinkedHashMap<>(JSON.convertValue(node, Map.class));
  }
}
