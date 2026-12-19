package com.lesconstructionssapete.stempyerpserver.modules.sales;

import static com.lesconstructionssapete.stempyerpserver.platform.web.FormFields.requireObject;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.sales.LedgerApplications.Ask;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;

/**
 * Request bodies of back-office payments and of applying ledger entries
 * (docs/ARCHITECTURE.md §33.15 step 7): types only, every problem at once.
 * The rules are SalesPaymentService's and CustomerLedgerService's. Amounts as
 * strings ("100.00") or JSON numbers.
 */
final class PaymentForms {

  /** The body's array of applications; absent from a body: the oldest due date first. */
  static final String APPLICATIONS = "applications";

  private PaymentForms() {
  }

  /**
   * POST /sales/payments.
   *
   * @param paymentDate null: the work date
   * @param asks        null: the oldest due date first; empty: none, all of it left open
   */
  record Receipt(Long customerId, LocalDate paymentDate, Long paymentMethodId, BigDecimal amount, String reference,
      String notes, List<Ask> asks) {
  }

  static Receipt receipt(JsonNode body) {
    requireObject(body);
    var v = Validation.check();
    Long customer = null;
    LocalDate date = null;
    Long method = null;
    BigDecimal amount = null;
    String reference = null;
    String notes = null;
    List<Ask> asks = null;
    for (Map.Entry<String, JsonNode> e : body.properties()) {
      String f = e.getKey();
      JsonNode n = e.getValue();
      switch (f) {
        case "customerId" -> customer = id(v, f, n);
        case "paymentDate" -> date = date(v, f, n);
        case "paymentMethodId" -> method = id(v, f, n);
        case "amount" -> amount = amount(v, f, n);
        case "reference" -> reference = text(v, f, n);
        case "notes" -> notes = text(v, f, n);
        case APPLICATIONS -> asks = asks(v, f, n);
        default -> v.add(f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
      }
    }
    v.required("customerId", customer).required("paymentMethodId", method).required("amount", amount)
        .maxLength("reference", reference, SalesPayment.REFERENCE.maxLength())
        .maxLength("notes", notes, SalesPayment.NOTES.maxLength());
    if (amount != null && amount.signum() <= 0) {
      v.add("amount", "TOO_SMALL", "must be above zero", Map.of("min", "0.01"));
    }
    v.throwIfInvalid();
    return new Receipt(customer, date, method, amount, blankToNull(reference), blankToNull(notes), asks);
  }

  /**
   * POST /sales/payments/{id}/reverse.
   *
   * @param version      null: the payment as it stands
   * @param reversalDate null: the work date
   */
  record Reversal(Long version, LocalDate reversalDate, String reason) {
  }

  static Reversal reversal(JsonNode body) {
    if (body == null || body.isNull() || body.isMissingNode()) {
      return new Reversal(null, null, null);
    }
    requireObject(body);
    var v = Validation.check();
    Long version = null;
    LocalDate date = null;
    String reason = null;
    for (Map.Entry<String, JsonNode> e : body.properties()) {
      String f = e.getKey();
      JsonNode n = e.getValue();
      switch (f) {
        case "version" -> version = id(v, f, n);
        case "reversalDate" -> date = date(v, f, n);
        case "reason" -> reason = text(v, f, n);
        default -> v.add(f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
      }
    }
    v.maxLength("reason", reason, SalesPayment.REVERSAL_REASON.maxLength());
    v.throwIfInvalid();
    return new Reversal(version, date, blankToNull(reason));
  }

  /** POST /sales/customer-ledger/{id}/apply: the applications, null for the oldest due date first. */
  static List<Ask> application(JsonNode body) {
    if (body == null || body.isNull() || body.isMissingNode()) {
      return null;
    }
    requireObject(body);
    var v = Validation.check();
    List<Ask> asks = null;
    for (Map.Entry<String, JsonNode> e : body.properties()) {
      if (e.getKey().equals(APPLICATIONS)) {
        asks = asks(v, e.getKey(), e.getValue());
      } else {
        v.add(e.getKey(), "UNKNOWN_FIELD", "unknown field '" + e.getKey() + "'");
      }
    }
    v.throwIfInvalid();
    return asks;
  }

  private static List<Ask> asks(Validation v, String field, JsonNode n) {
    if (n.isNull()) {
      return null;
    }
    if (!n.isArray()) {
      v.add(field, "INVALID_TYPE", "must be an array of {entryId, amount}");
      return null;
    }
    List<Ask> out = new ArrayList<>();
    for (int i = 0; i < n.size(); i++) {
      String at = field + "[" + i + "]";
      JsonNode row = n.get(i);
      if (!row.isObject()) {
        v.add(at, "INVALID_TYPE", "must be an object");
        continue;
      }
      Long entry = null;
      BigDecimal amount = null;
      for (Map.Entry<String, JsonNode> e : row.properties()) {
        String f = at + "." + e.getKey();
        switch (e.getKey()) {
          case "entryId" -> entry = id(v, f, e.getValue());
          case "amount" -> amount = amount(v, f, e.getValue());
          default -> v.add(f, "UNKNOWN_FIELD", "unknown field '" + e.getKey() + "'");
        }
      }
      out.add(new Ask(entry, amount));
    }
    return out;
  }

  private static Long id(Validation v, String field, JsonNode n) {
    if (n.isNull()) {
      return null;
    }
    if (n.isIntegralNumber() && n.canConvertToLong()) {
      return n.longValue();
    }
    if (n.isTextual() && n.textValue().matches("\\d{1,18}")) {
      return Long.parseLong(n.textValue());
    }
    v.add(field, "INVALID_TYPE", "must be a whole number");
    return null;
  }

  private static String text(Validation v, String field, JsonNode n) {
    if (n.isNull()) {
      return null;
    }
    if (!n.isTextual()) {
      v.add(field, "INVALID_TYPE", "must be a string");
      return null;
    }
    return n.textValue();
  }

  private static LocalDate date(Validation v, String field, JsonNode n) {
    if (n.isNull()) {
      return null;
    }
    try {
      if (n.isTextual()) {
        return LocalDate.parse(n.textValue());
      }
    } catch (DateTimeParseException e) {
      // reported below
    }
    v.add(field, "INVALID_FORMAT", "must be a date such as 2026-04-30");
    return null;
  }

  private static BigDecimal amount(Validation v, String field, JsonNode n) {
    if (n.isNull()) {
      return null;
    }
    try {
      if (n.isNumber()) {
        return n.decimalValue();
      }
      if (n.isTextual()) {
        return new BigDecimal(n.textValue().strip());
      }
    } catch (NumberFormatException e) {
      // reported below
    }
    v.add(field, "INVALID_TYPE", "must be an amount such as \"100.00\"");
    return null;
  }

  private static String blankToNull(String s) {
    return s == null || s.isBlank() ? null : s.strip();
  }
}
