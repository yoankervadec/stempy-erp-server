package com.lesconstructionssapete.stempyerpserver.platform.web;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;

/**
 * Fields of a hand-written form's JSON body (AccountForm, SeriesForm...): a
 * field of the wrong type or missing is collected in the Validation, and the
 * value it had ({@code current}) is kept, so every problem is reported at once.
 */
public final class FormFields {

  private FormFields() {
  }

  /** 400 VALIDATION_FAILED unless the body is a JSON object. */
  public static void requireObject(JsonNode body) {
    if (body == null || !body.isObject()) {
      throw new ValidationFailedException("The request body must be a JSON object");
    }
  }

  /**
   * A string, stripped. Null or blank: null when {@code nullable}, else
   * REQUIRED; not a string: INVALID_TYPE.
   */
  public static String text(Validation v, String field, JsonNode n, boolean nullable, String current) {
    if (n.isNull() || (n.isTextual() && n.textValue().isBlank())) {
      if (!nullable) {
        v.add(field, "REQUIRED", "is required");
        return current;
      }
      return null;
    }
    if (!n.isTextual()) {
      v.add(field, "INVALID_TYPE", "must be a string");
      return current;
    }
    return n.textValue().strip();
  }

  /** true or false; anything else INVALID_TYPE. */
  public static boolean bool(Validation v, String field, JsonNode n, boolean current) {
    if (n.isBoolean()) {
      return n.booleanValue();
    }
    v.add(field, "INVALID_TYPE", "must be true or false");
    return current;
  }
}
