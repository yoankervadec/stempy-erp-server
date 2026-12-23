package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Iterator;
import java.util.Set;
import java.util.function.Function;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;

/**
 * The requests of receipts and the electronic journal (docs/ARCHITECTURE.md
 * §33.14), read and checked before any transaction: every problem as one
 * 422. Pure.
 */
final class ReceiptForms {

  static final int DEFAULT_LIMIT = 50;
  static final int MAX_LIMIT = 200;

  private ReceiptForms() {
  }

  /**
   * A receipt to print or preview.
   *
   * @param language null: the customer's, else the company's
   * @param columns  null: the workstation's printer, else 48
   */
  record Print(ReceiptKind kind, Language language, Integer columns, TillApprovals.Approval approval) {
  }

  /** The journal's search; null: any. */
  record Journal(Long registerId, Long sessionId, Long employeeId, TransactionStatus status, LocalDate from,
      LocalDate to, String receiptNo, Long beforeId, int limit) {
  }

  /** POST /pos/carts/{id}/receipts {gift, language, columns, approval}, all optional. */
  static Print print(JsonNode body) {
    JsonNode b = object(body);
    Validation v = Validation.check();
    for (Iterator<String> it = b.fieldNames(); it.hasNext();) {
      String f = it.next();
      if (!Set.of("gift", "language", "columns", TillApprovals.FIELD).contains(f)) {
        v.add(f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
      }
    }
    boolean gift = false;
    JsonNode g = b.get("gift");
    if (g != null && !g.isNull()) {
      if (g.isBoolean()) {
        gift = g.booleanValue();
      } else {
        v.add("gift", "INVALID_TYPE", "must be true or false");
      }
    }
    JsonNode l = b.get("language");
    Language language = language(v, l == null || l.isNull() ? null : l.isTextual() ? l.textValue() : "?");
    JsonNode c = b.get("columns");
    Integer columns = null;
    if (c != null && !c.isNull()) {
      if (c.isNumber() && c.canConvertToExactIntegral()) {
        columns = columns(v, c.canConvertToInt() ? c.intValue() : Integer.MAX_VALUE);
      } else {
        v.add("columns", "INVALID_TYPE", "must be a whole number");
      }
    }
    TillApprovals.Approval approval = TillApprovals.read(v, b);
    if (!v.isValid() && approval != null) {
      approval.wipe();
    }
    v.throwIfInvalid();
    return new Print(gift ? ReceiptKind.GIFT : ReceiptKind.RECEIPT, language, columns, approval);
  }

  /** GET /pos/transactions/{id}/receipt?gift=&language=&columns=. */
  static Print preview(Function<String, String> query) {
    Validation v = Validation.check();
    String g = query.apply("gift");
    boolean gift = false;
    if (g != null && !g.isBlank()) {
      if ("true".equals(g) || "false".equals(g)) {
        gift = Boolean.parseBoolean(g);
      } else {
        v.add("gift", "INVALID_VALUE", "must be true or false");
      }
    }
    Language language = language(v, blankToNull(query.apply("language")));
    Integer columns = null;
    String c = blankToNull(query.apply("columns"));
    if (c != null) {
      try {
        columns = columns(v, Integer.parseInt(c));
      } catch (NumberFormatException e) {
        v.add("columns", "INVALID_VALUE", "must be a whole number");
      }
    }
    v.throwIfInvalid();
    return new Print(gift ? ReceiptKind.GIFT : ReceiptKind.RECEIPT, language, columns, null);
  }

  /**
   * GET /pos/journal?registerId=&sessionId=&employeeId=&status=&from=&to=
   * &receiptNo=&cursor=&limit=.
   */
  static Journal journal(Function<String, String> query) {
    Validation v = Validation.check();
    Long register = id(v, "registerId", query.apply("registerId"));
    Long session = id(v, "sessionId", query.apply("sessionId"));
    Long employee = id(v, "employeeId", query.apply("employeeId"));
    TransactionStatus status = null;
    String s = blankToNull(query.apply("status"));
    if (s != null) {
      if (s.equals(TransactionStatus.COMPLETED.name()) || s.equals(TransactionStatus.VOIDED.name())) {
        status = TransactionStatus.valueOf(s);
      } else {
        v.add("status", "INVALID_VALUE", "must be COMPLETED or VOIDED");
      }
    }
    LocalDate from = date(v, "from", query.apply("from"));
    LocalDate to = date(v, "to", query.apply("to"));
    if (from != null && to != null && to.isBefore(from)) {
      v.add("to", "BEFORE_FROM", "must not be before from");
    }
    String receiptNo = blankToNull(query.apply("receiptNo"));
    if (receiptNo != null) {
      receiptNo = receiptNo.strip();
      v.maxLength("receiptNo", receiptNo, 50);
    }
    Long before = id(v, "cursor", query.apply("cursor"));
    int limit = DEFAULT_LIMIT;
    String l = blankToNull(query.apply("limit"));
    if (l != null) {
      try {
        limit = Integer.parseInt(l);
        if (limit < 1 || limit > MAX_LIMIT) {
          v.add("limit", "INVALID_VALUE", "must be from 1 to " + MAX_LIMIT, Validation.params("max", MAX_LIMIT));
        }
      } catch (NumberFormatException e) {
        v.add("limit", "INVALID_VALUE", "must be a whole number");
      }
    }
    v.throwIfInvalid();
    return new Journal(register, session, employee, status, from, to, receiptNo, before, limit);
  }

  /**
   * GET /pos/carts/quotes?quoteNo=&customerId=&from=&to=&limit=: the
   * company's saved quotes (§33.15 step 9c); each filter optional, the dates
   * the quotes' (quotedOn).
   */
  static PosCartRepository.QuoteQuery quotes(long companyId, Function<String, String> query) {
    Validation v = Validation.check();
    String quoteNo = blankToNull(query.apply("quoteNo"));
    if (quoteNo != null) {
      quoteNo = quoteNo.strip();
      v.maxLength("quoteNo", quoteNo, 50);
    }
    Long customer = id(v, "customerId", query.apply("customerId"));
    LocalDate from = date(v, "from", query.apply("from"));
    LocalDate to = date(v, "to", query.apply("to"));
    if (from != null && to != null && to.isBefore(from)) {
      v.add("to", "BEFORE_FROM", "must not be before from");
    }
    int limit = DEFAULT_LIMIT;
    String l = blankToNull(query.apply("limit"));
    if (l != null) {
      try {
        limit = Integer.parseInt(l);
        if (limit < 1 || limit > MAX_LIMIT) {
          v.add("limit", "INVALID_VALUE", "must be from 1 to " + MAX_LIMIT, Validation.params("max", MAX_LIMIT));
        }
      } catch (NumberFormatException e) {
        v.add("limit", "INVALID_VALUE", "must be a whole number");
      }
    }
    v.throwIfInvalid();
    return new PosCartRepository.QuoteQuery(companyId, quoteNo, customer, from, to, limit);
  }

  /**
   * GET /pos/receipts?receiptNo=&customerId=&date=&total=&limit=: what a
   * return looks for (§33.10); each filter optional.
   */
  static PosReturnRepository.ReceiptSearch receipts(Function<String, String> query) {
    Validation v = Validation.check();
    String receiptNo = blankToNull(query.apply("receiptNo"));
    if (receiptNo != null) {
      receiptNo = receiptNo.strip();
      v.maxLength("receiptNo", receiptNo, 50);
    }
    Long customer = id(v, "customerId", query.apply("customerId"));
    LocalDate date = date(v, "date", query.apply("date"));
    java.math.BigDecimal total = null;
    String t = blankToNull(query.apply("total"));
    if (t != null) {
      try {
        total = new java.math.BigDecimal(t.strip());
      } catch (NumberFormatException e) {
        v.add("total", "INVALID_VALUE", "must be an amount such as 12.34");
      }
    }
    int limit = DEFAULT_LIMIT;
    String l = blankToNull(query.apply("limit"));
    if (l != null) {
      try {
        limit = Integer.parseInt(l);
        if (limit < 1 || limit > MAX_LIMIT) {
          v.add("limit", "INVALID_VALUE", "must be from 1 to " + MAX_LIMIT, Validation.params("max", MAX_LIMIT));
        }
      } catch (NumberFormatException e) {
        v.add("limit", "INVALID_VALUE", "must be a whole number");
      }
    }
    v.throwIfInvalid();
    return new PosReturnRepository.ReceiptSearch(receiptNo, customer, date, total, limit);
  }

  private static Language language(Validation v, String code) {
    if (code == null) {
      return null;
    }
    return Language.fromCode(code).orElseGet(() -> {
      v.add("language", "INVALID_VALUE", "must be fr or en");
      return null;
    });
  }

  private static Integer columns(Validation v, int columns) {
    if (columns < ReceiptLayout.MIN_COLUMNS) {
      v.add("columns", "TOO_SMALL", "must be at least " + ReceiptLayout.MIN_COLUMNS,
          Validation.params("min", ReceiptLayout.MIN_COLUMNS));
      return null;
    }
    if (columns > ReceiptLayout.MAX_COLUMNS) {
      v.add("columns", "TOO_LARGE", "must be at most " + ReceiptLayout.MAX_COLUMNS,
          Validation.params("max", ReceiptLayout.MAX_COLUMNS));
      return null;
    }
    return columns;
  }

  private static Long id(Validation v, String field, String raw) {
    String s = blankToNull(raw);
    if (s == null) {
      return null;
    }
    try {
      long id = Long.parseLong(s);
      if (id > 0) {
        return id;
      }
    } catch (NumberFormatException e) {
      // below
    }
    v.add(field, "INVALID_VALUE", "must be an id");
    return null;
  }

  private static LocalDate date(Validation v, String field, String raw) {
    String s = blankToNull(raw);
    if (s == null) {
      return null;
    }
    try {
      return LocalDate.parse(s);
    } catch (DateTimeParseException e) {
      v.add(field, "INVALID_VALUE", "must be a date such as 2026-12-16");
      return null;
    }
  }

  private static String blankToNull(String s) {
    return s == null || s.isBlank() ? null : s;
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
