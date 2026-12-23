package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.math.BigDecimal;
import java.util.Iterator;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;

/**
 * The bodies of paying for a cart and completing it (docs/ARCHITECTURE.md
 * §33.5, §33.15 step 4d), read and checked before any transaction: every
 * problem as one 422. What depends on the tender type (a cheque's bank, a
 * card's last 4 digits, cash in nickels) is checked once it is known
 * (PosCheckoutService). Pure.
 */
final class CheckoutForms {

  static final BigDecimal MAX_AMOUNT = new BigDecimal("1000000.00");

  private CheckoutForms() {
  }

  /**
   * POST /pos/carts/{id}/payments. On a cart below zero, {@code amount} is
   * what is given back (a refund, stored below zero).
   *
   * @param reference a cheque's number, a card's approval code
   * @param bank      a cheque's bank
   * @param cardLast4 a card's last 4 digits
   */
  record Pay(long tenderTypeId, BigDecimal amount, String reference, String bank, String cardLast4,
      TillApprovals.Approval approval) {
  }

  /** POST /pos/carts/{id}/complete {version}: optional. */
  /** @param approval a deposit below the store's minimum's (§33.15 step 9d2); null: none */
  record Complete(Long version, TillApprovals.Approval approval) {
  }

  static Pay pay(JsonNode body) {
    JsonNode b = object(body);
    Validation v = Validation.check();
    unknown(v, b, Set.of("tenderTypeId", "amount", "reference", "bank", "cardLast4", TillApprovals.FIELD));
    Long tender = null;
    JsonNode t = b.get("tenderTypeId");
    if (t == null || t.isNull()) {
      v.add("tenderTypeId", "REQUIRED", "is required: how the customer pays");
    } else if (t.canConvertToExactIntegral() && t.canConvertToLong() && t.longValue() > 0) {
      tender = t.longValue();
    } else {
      v.add("tenderTypeId", "INVALID_TYPE", "must be an id");
    }
    BigDecimal amount = amount(v, b.get("amount"));
    String reference = text(v, "reference", b.get("reference"), 50);
    String bank = text(v, "bank", b.get("bank"), 100);
    String last4 = text(v, "cardLast4", b.get("cardLast4"), 4);
    TillApprovals.Approval approval = TillApprovals.read(v, b);
    if (!v.isValid() && approval != null) {
      approval.wipe();
    }
    v.throwIfInvalid();
    return new Pay(tender, amount, reference, bank, last4, approval);
  }

  static Complete complete(JsonNode body) {
    JsonNode b = object(body);
    Validation v = Validation.check();
    unknown(v, b, Set.of("version", TillApprovals.FIELD));
    Long version = null;
    JsonNode n = b.get("version");
    if (n != null && !n.isNull()) {
      if (n.canConvertToExactIntegral() && n.canConvertToLong() && n.longValue() >= 0) {
        version = n.longValue();
      } else {
        v.add("version", "INVALID_VALUE", "must be an integer");
      }
    }
    TillApprovals.Approval approval = TillApprovals.read(v, b);
    if (!v.isValid() && approval != null) {
      approval.wipe();
    }
    v.throwIfInvalid();
    return new Complete(version, approval);
  }

  /** Required, at least 0, at most 2 decimals; null when refused. */
  private static BigDecimal amount(Validation v, JsonNode n) {
    if (n == null || n.isNull()) {
      v.add("amount", "REQUIRED", "is required: what the customer hands over");
      return null;
    }
    BigDecimal value = null;
    try {
      value = n.isNumber() ? n.decimalValue() : n.isTextual() ? new BigDecimal(n.textValue().strip()) : null;
    } catch (NumberFormatException e) {
      value = null;
    }
    if (value == null) {
      v.add("amount", "INVALID_TYPE", "must be an amount such as \"20.00\"");
      return null;
    }
    if (value.signum() < 0) {
      v.add("amount", "TOO_SMALL", "must be at least 0", Validation.params("min", 0));
      return null;
    }
    if (value.stripTrailingZeros().scale() > 2) {
      v.add("amount", "TOO_MANY_DECIMALS", "must have at most 2 decimals", Validation.params("scale", 2));
      return null;
    }
    if (value.compareTo(MAX_AMOUNT) > 0) {
      v.add("amount", "TOO_LARGE", "must be at most " + MAX_AMOUNT.toPlainString(),
          Validation.params("max", MAX_AMOUNT));
      return null;
    }
    return value.setScale(2);
  }

  /** Stripped; null when left out or blank. */
  private static String text(Validation v, String field, JsonNode n, int max) {
    if (n == null || n.isNull()) {
      return null;
    }
    if (!n.isTextual()) {
      v.add(field, "INVALID_TYPE", "must be a string");
      return null;
    }
    String s = n.textValue().strip();
    v.maxLength(field, s, max);
    return s.isEmpty() ? null : s;
  }

  private static void unknown(Validation v, JsonNode node, Set<String> known) {
    for (Iterator<String> it = node.fieldNames(); it.hasNext();) {
      String f = it.next();
      if (!known.contains(f)) {
        v.add(f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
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
}
