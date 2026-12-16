package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;

/**
 * The bodies of the drawer routes (docs/ARCHITECTURE.md §33.3), read and
 * checked before any transaction: every problem as one 422. Pure.
 *
 * A count (a float, a tender counted at the close) is {"amount": "150.00"} or
 * {"denominations": [{"value": "20.00", "count": 5}, ...]}, not both
 * (AMOUNT_OR_DENOMINATIONS). Amounts are numbers or strings, at least 0, with
 * at most 2 decimals.
 */
final class DrawerForms {

  static final int MAX_DENOMINATIONS = 30;
  static final long MAX_PIECES = 1_000_000;
  /** DECIMAL(19,4) holds 15 integer digits. */
  static final BigDecimal MAX_AMOUNT = new BigDecimal("999999999999999.99");

  private DrawerForms() {
  }

  /** A count: its amount, and its denominations (normalized: values as "20.00", largest first), or null. */
  record Count(BigDecimal amount, JsonNode denominations) {
  }

  /** POST /pos/drawer/open {openingFloat}: openingFloat optional (none: 0). */
  record Open(Count openingFloat) {
  }

  /** POST /pos/drawer/drops, /paid-ins, /paid-outs, /no-sales. */
  /** @param approval a paid out's or no sale's approval (§33.15 step 4f); null: none */
  record Movement(BigDecimal amount, Long accountId, String reasonCode, String note,
      TillApprovals.Approval approval) {
  }

  /** One counted tender of POST /pos/drawer/close. */
  record CountedTender(long tenderTypeId, Count count) {
  }

  /** POST /pos/drawer/close {counts: [{tenderTypeId, amount | denominations}], closingFloat}. */
  record Close(List<CountedTender> counts, BigDecimal closingFloat) {
  }

  static Open open(JsonNode body) {
    JsonNode b = object(body);
    Validation v = Validation.check();
    unknown(v, b, "", Set.of("openingFloat"));
    Count count = b.hasNonNull("openingFloat") ? count(v, "openingFloat", b.get("openingFloat")) : null;
    v.throwIfInvalid();
    return new Open(count);
  }

  static Movement movement(JsonNode body, CashMovementKind kind) {
    JsonNode b = object(body);
    Validation v = Validation.check();
    Set<String> fields = switch (kind) {
      case DROP -> Set.of("amount", "note");
      case PAID_IN -> Set.of("amount", "accountId", "note");
      case PAID_OUT -> Set.of("amount", "accountId", "reasonCode", "note", TillApprovals.FIELD);
      case NO_SALE -> Set.of("reasonCode", "note", TillApprovals.FIELD);
    };
    unknown(v, b, "", fields);
    BigDecimal amount = null;
    if (kind != CashMovementKind.NO_SALE) {
      amount = amount(v, "amount", b.get("amount"));
      v.required("amount", amount);
      if (amount != null && amount.signum() <= 0) {
        v.add("amount", "MUST_BE_POSITIVE", "must be above zero");
      }
    }
    Long accountId = null;
    if (kind == CashMovementKind.PAID_IN || kind == CashMovementKind.PAID_OUT) {
      accountId = id(v, "accountId", b.get("accountId"));
      v.required("accountId", accountId);
    }
    String reason = null;
    if (kind == CashMovementKind.PAID_OUT || kind == CashMovementKind.NO_SALE) {
      reason = text(v, "reasonCode", b.get("reasonCode"));
      v.required("reasonCode", reason).maxLength("reasonCode", reason, 20);
    }
    String note = text(v, "note", b.get("note"));
    v.maxLength("note", note, 255);
    TillApprovals.Approval approval = fields.contains(TillApprovals.FIELD) ? TillApprovals.read(v, b) : null;
    if (!v.isValid() && approval != null) {
      approval.wipe();
    }
    v.throwIfInvalid();
    return new Movement(amount, accountId, reason, note == null || note.isBlank() ? null : note.strip(), approval);
  }

  static Close close(JsonNode body) {
    JsonNode b = object(body);
    Validation v = Validation.check();
    unknown(v, b, "", Set.of("counts", "closingFloat"));
    List<CountedTender> counts = new ArrayList<>();
    JsonNode list = b.get("counts");
    if (list == null || list.isNull()) {
      v.add("counts", "REQUIRED", "is required: one count per counted tender type");
    } else if (!list.isArray()) {
      v.add("counts", "INVALID_TYPE", "must be an array");
    } else {
      Set<Long> seen = new HashSet<>();
      for (int i = 0; i < list.size(); i++) {
        String at = "counts[" + i + "]";
        JsonNode c = list.get(i);
        if (!c.isObject()) {
          v.add(at, "INVALID_TYPE", "must be an object");
          continue;
        }
        unknown(v, c, at + ".", Set.of("tenderTypeId", "amount", "denominations"));
        Long tender = id(v, at + ".tenderTypeId", c.get("tenderTypeId"));
        v.required(at + ".tenderTypeId", tender);
        if (tender != null && !seen.add(tender)) {
          v.add(at + ".tenderTypeId", "DUPLICATE_TENDER", "is counted twice");
        }
        Count count = count(v, at, c);
        if (tender != null && count != null) {
          counts.add(new CountedTender(tender, count));
        }
      }
    }
    BigDecimal closingFloat = b.has("closingFloat") ? amount(v, "closingFloat", b.get("closingFloat")) : null;
    if (closingFloat != null) {
      checkAmount(v, "closingFloat", closingFloat);
    }
    v.throwIfInvalid();
    return new Close(List.copyOf(counts), closingFloat);
  }

  // ---- a count ----

  /** {amount} or {denominations}; errors under {@code at} ("openingFloat", "counts[2]"). */
  private static Count count(Validation v, String at, JsonNode node) {
    if (!node.isObject()) {
      v.add(at, "INVALID_TYPE", "must be an object: {amount} or {denominations}");
      return null;
    }
    String prefix = at + ".";
    if (at.equals("openingFloat")) {
      unknown(v, node, prefix, Set.of("amount", "denominations"));
    }
    boolean hasAmount = node.hasNonNull("amount");
    boolean hasDenominations = node.hasNonNull("denominations");
    if (hasAmount == hasDenominations) {
      v.add(at, "AMOUNT_OR_DENOMINATIONS", "give either an amount or denominations");
      return null;
    }
    if (hasAmount) {
      BigDecimal amount = amount(v, prefix + "amount", node.get("amount"));
      return amount != null && checkAmount(v, prefix + "amount", amount) ? new Count(amount, null) : null;
    }
    JsonNode list = node.get("denominations");
    String field = prefix + "denominations";
    if (!list.isArray() || list.isEmpty()) {
      v.add(field, "INVALID_TYPE", "must be a list of {value, count}");
      return null;
    }
    if (list.size() > MAX_DENOMINATIONS) {
      v.add(field, "TOO_MANY", "at most " + MAX_DENOMINATIONS + " denominations",
          Validation.params("max", MAX_DENOMINATIONS));
      return null;
    }
    record Piece(BigDecimal value, long count) {
    }
    List<Piece> pieces = new ArrayList<>();
    Set<BigDecimal> values = new HashSet<>();
    boolean valid = true;
    for (int i = 0; i < list.size(); i++) {
      String d = field + "[" + i + "]";
      JsonNode n = list.get(i);
      if (!n.isObject()) {
        v.add(d, "INVALID_TYPE", "must be an object {value, count}");
        valid = false;
        continue;
      }
      unknown(v, n, d + ".", Set.of("value", "count"));
      BigDecimal value = amount(v, d + ".value", n.get("value"));
      v.required(d + ".value", value);
      if (value != null && value.signum() <= 0) {
        v.add(d + ".value", "MUST_BE_POSITIVE", "must be above zero");
        value = null;
      } else if (value != null && !checkAmount(v, d + ".value", value)) {
        value = null;
      } else if (value != null && !values.add(value.stripTrailingZeros())) {
        v.add(d + ".value", "DUPLICATE_DENOMINATION", "is listed twice");
        value = null;
      }
      JsonNode c = n.get("count");
      Long count = null;
      if (c == null || c.isNull()) {
        v.add(d + ".count", "REQUIRED", "is required");
      } else if (!c.canConvertToExactIntegral() || !c.canConvertToLong()) {
        v.add(d + ".count", "INVALID_TYPE", "must be a whole number");
      } else if (c.longValue() < 0 || c.longValue() > MAX_PIECES) {
        v.add(d + ".count", "OUT_OF_RANGE", "must be 0 to " + MAX_PIECES,
            Validation.params("min", 0, "max", MAX_PIECES));
      } else {
        count = c.longValue();
      }
      if (value == null || count == null) {
        valid = false;
      } else {
        pieces.add(new Piece(value, count));
      }
    }
    if (!valid) {
      return null;
    }
    pieces.sort(Comparator.comparing(Piece::value).reversed());
    BigDecimal total = BigDecimal.ZERO;
    ArrayNode detail = JsonNodeFactory.instance.arrayNode();
    for (Piece p : pieces) {
      total = total.add(p.value().multiply(BigDecimal.valueOf(p.count())));
      ObjectNode o = detail.addObject();
      o.put("value", p.value().setScale(2).toPlainString());
      o.put("count", p.count());
    }
    if (total.compareTo(MAX_AMOUNT) > 0) {
      v.add(field, "TOO_LARGE", "the count is too large");
      return null;
    }
    return new Count(total.setScale(2), detail);
  }

  // ---- values ----

  private static JsonNode object(JsonNode body) {
    if (body == null || body.isNull() || body.isMissingNode()) {
      return JsonNodeFactory.instance.objectNode();
    }
    if (!body.isObject()) {
      throw new ValidationFailedException("The request body must be a JSON object");
    }
    return body;
  }

  private static void unknown(Validation v, JsonNode node, String prefix, Set<String> known) {
    for (Iterator<String> it = node.fieldNames(); it.hasNext();) {
      String f = it.next();
      if (!known.contains(f)) {
        v.add(prefix + f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
      }
    }
  }

  /** At least 0, at most 2 decimals, not too large; false when refused. */
  private static boolean checkAmount(Validation v, String field, BigDecimal amount) {
    if (amount.signum() < 0) {
      v.add(field, "TOO_SMALL", "must be at least 0", Validation.params("min", 0));
      return false;
    }
    if (amount.stripTrailingZeros().scale() > 2) {
      v.add(field, "TOO_MANY_DECIMALS", "must have at most 2 decimals", Validation.params("scale", 2));
      return false;
    }
    if (amount.compareTo(MAX_AMOUNT) > 0) {
      v.add(field, "TOO_LARGE", "must be at most " + MAX_AMOUNT.toPlainString(),
          Validation.params("max", MAX_AMOUNT));
      return false;
    }
    return true;
  }

  /** A number or a string such as "100.00"; null when missing (or refused). */
  private static BigDecimal amount(Validation v, String field, JsonNode n) {
    if (n == null || n.isNull()) {
      return null;
    }
    try {
      BigDecimal value = n.isNumber() ? n.decimalValue() : n.isTextual() ? new BigDecimal(n.textValue().strip())
          : null;
      if (value != null) {
        if (value.stripTrailingZeros().scale() > 2) {
          v.add(field, "TOO_MANY_DECIMALS", "must have at most 2 decimals", Validation.params("scale", 2));
          return null;
        }
        if (value.abs().compareTo(MAX_AMOUNT) > 0) {
          v.add(field, "TOO_LARGE", "must be at most " + MAX_AMOUNT.toPlainString(),
              Validation.params("max", MAX_AMOUNT));
          return null;
        }
        return value.setScale(2);
      }
    } catch (NumberFormatException e) {
      // reported below
    }
    v.add(field, "INVALID_TYPE", "must be an amount such as \"100.00\"");
    return null;
  }

  private static Long id(Validation v, String field, JsonNode n) {
    if (n == null || n.isNull()) {
      return null;
    }
    if (n.canConvertToExactIntegral() && n.canConvertToLong() && n.longValue() > 0) {
      return n.longValue();
    }
    v.add(field, "INVALID_TYPE", "must be an id");
    return null;
  }

  private static String text(Validation v, String field, JsonNode n) {
    if (n == null || n.isNull()) {
      return null;
    }
    if (!n.isTextual()) {
      v.add(field, "INVALID_TYPE", "must be a string");
      return null;
    }
    return n.textValue();
  }
}
