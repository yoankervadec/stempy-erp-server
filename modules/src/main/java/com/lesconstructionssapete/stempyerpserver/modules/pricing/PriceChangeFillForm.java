package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.Iterator;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;

/**
 * The bodies of a price change's fill actions (docs/ARCHITECTURE.md §32.4),
 * each also taking the optional "version" the caller last read.
 */
final class PriceChangeFillForm {

  static final String VERSION = "version";
  static final String CATEGORY = "productCategoryId";
  static final String PERCENT = "percent";
  static final String ENDING = "ending";
  static final String ROUNDING = "rounding";

  static final BigDecimal MIN_PERCENT = new BigDecimal("-99.99");
  static final BigDecimal MAX_PERCENT = new BigDecimal("1000");
  static final BigDecimal MAX_ENDING = new BigDecimal("0.99");

  /** {"productCategoryId": n}: the category's enabled products not on the change yet. */
  record AddCategory(Long version, long productCategoryId) {
  }

  /**
   * {"percent"?, "ending"?, "rounding"?, "productCategoryId"?}: each line's
   * new price, from its current price raised by the percentage, then brought
   * to the ending; without a percentage, the line's new price brought to the
   * ending. On every line, or only the category's.
   */
  record Adjust(Long version, BigDecimal percent, BigDecimal ending, PriceRounding rounding, Long productCategoryId) {
  }

  private PriceChangeFillForm() {
  }

  static AddCategory addCategory(JsonNode body) {
    Validation v = Validation.check();
    Long version = null;
    Long category = null;
    for (Iterator<Map.Entry<String, JsonNode>> it = fields(body); it.hasNext();) {
      var e = it.next();
      switch (e.getKey()) {
        case VERSION -> version = id(v, e.getKey(), e.getValue());
        case CATEGORY -> category = id(v, e.getKey(), e.getValue());
        default -> v.add(e.getKey(), "UNKNOWN_FIELD", "unknown field '" + e.getKey() + "'");
      }
    }
    v.required(CATEGORY, category);
    v.throwIfInvalid();
    return new AddCategory(version, category);
  }

  static Adjust adjust(JsonNode body) {
    Validation v = Validation.check();
    Long version = null;
    Long category = null;
    BigDecimal percent = null;
    BigDecimal ending = null;
    PriceRounding rounding = PriceRounding.UP;
    for (Iterator<Map.Entry<String, JsonNode>> it = fields(body); it.hasNext();) {
      var e = it.next();
      JsonNode n = e.getValue();
      switch (e.getKey()) {
        case VERSION -> version = id(v, e.getKey(), n);
        case CATEGORY -> category = id(v, e.getKey(), n);
        case PERCENT -> percent = decimal(v, e.getKey(), n);
        case ENDING -> ending = decimal(v, e.getKey(), n);
        case ROUNDING -> {
          if (!n.isNull()) {
            try {
              rounding = PriceRounding.valueOf(n.asText());
            } catch (IllegalArgumentException ex) {
              v.add(e.getKey(), "INVALID_VALUE", "must be UP, NEAREST or DOWN");
            }
          }
        }
        default -> v.add(e.getKey(), "UNKNOWN_FIELD", "unknown field '" + e.getKey() + "'");
      }
    }
    v.min(PERCENT, percent, MIN_PERCENT).max(PERCENT, percent, MAX_PERCENT).maxScale(PERCENT, percent, 2)
        .min(ENDING, ending, BigDecimal.ZERO).max(ENDING, ending, MAX_ENDING).maxScale(ENDING, ending, 2);
    if (percent == null && ending == null && v.isValid()) {
      v.add(PERCENT, "REQUIRED", "give a percentage, an ending, or both");
    }
    v.throwIfInvalid();
    return new Adjust(version, percent, ending, rounding, category);
  }

  private static Iterator<Map.Entry<String, JsonNode>> fields(JsonNode body) {
    if (body == null || body.isNull() || body.isMissingNode()) {
      return Collections.emptyIterator();
    }
    if (!body.isObject()) {
      throw ValidationFailedException.field("", "INVALID_TYPE", "the body is an object");
    }
    return body.fields();
  }

  private static Long id(Validation v, String field, JsonNode n) {
    if (n.isNull()) {
      return null;
    }
    if (n.isIntegralNumber() && n.canConvertToLong()) {
      return n.longValue();
    }
    if (n.isTextual() && n.textValue().strip().matches("\\d{1,18}")) {
      return Long.parseLong(n.textValue().strip());
    }
    v.add(field, "INVALID_TYPE", "must be an integer");
    return null;
  }

  private static BigDecimal decimal(Validation v, String field, JsonNode n) {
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
    v.add(field, "INVALID_TYPE", "must be a number such as \"5.00\"");
    return null;
  }
}
