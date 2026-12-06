package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.Supplier;

import com.lesconstructionssapete.stempyerpserver.platform.error.BadRequestException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;

import io.javalin.http.Context;

/**
 * Path and query parameters of hand-written routes, read the way the generic
 * routes read theirs: an id that isn't a positive number is 404, like an
 * unknown one; a query parameter that doesn't parse is 400
 * INVALID_PARAMETER; a blank one counts as absent.
 */
public final class RequestParams {

  private RequestParams() {
  }

  /** The {id} path parameter; 404 NOT_FOUND "{what} {raw} not found" when it can't be an id. */
  public static long id(Context ctx, String what) {
    String raw = ctx.pathParam("id");
    return id(ctx, () -> new ResourceNotFoundException("NOT_FOUND", what + " " + raw + " not found"));
  }

  /** The {id} path parameter; {@code notFound} when it can't be an id. */
  public static long id(Context ctx, Supplier<? extends RuntimeException> notFound) {
    try {
      long id = Long.parseLong(ctx.pathParam("id"));
      if (id > 0) {
        return id;
      }
    } catch (NumberFormatException ignored) {
      // fall through
    }
    throw notFound.get();
  }

  /** ?limit= and ?offset=. */
  public static PageRequest page(Context ctx) {
    return new PageRequest(integer(ctx, "limit", PageRequest.DEFAULT_LIMIT, 1, PageRequest.MAX_LIMIT),
        integer(ctx, "offset", 0, 0, Integer.MAX_VALUE));
  }

  /** A whole number from min to max; {@code fallback} when absent. */
  public static int integer(Context ctx, String name, int fallback, int min, int max) {
    Integer value = optionalInteger(ctx, name, min, max);
    return value == null ? fallback : value;
  }

  /** A whole number from min to max, or null. */
  public static Integer optionalInteger(Context ctx, String name, int min, int max) {
    String raw = raw(ctx, name);
    if (raw == null) {
      return null;
    }
    try {
      int value = Integer.parseInt(raw);
      if (value >= min && value <= max) {
        return value;
      }
    } catch (NumberFormatException e) {
      // reported below
    }
    throw invalid(name, "must be a whole number from " + min + " to " + max);
  }

  public static Long optionalLong(Context ctx, String name) {
    String raw = raw(ctx, name);
    if (raw == null) {
      return null;
    }
    try {
      return Long.parseLong(raw);
    } catch (NumberFormatException e) {
      throw invalid(name, "must be a whole number");
    }
  }

  public static LocalDate optionalDate(Context ctx, String name) {
    String raw = raw(ctx, name);
    if (raw == null) {
      return null;
    }
    try {
      return LocalDate.parse(raw);
    } catch (DateTimeParseException e) {
      throw invalid(name, "must be a date such as 2026-04-30");
    }
  }

  /** One of the enum's constants, case ignored, or null. */
  public static <E extends Enum<E>> E optionalEnum(Context ctx, String name, Class<E> type) {
    String raw = raw(ctx, name);
    if (raw == null) {
      return null;
    }
    try {
      return Enum.valueOf(type, raw.toUpperCase(Locale.ROOT));
    } catch (IllegalArgumentException e) {
      throw invalid(name, "must be one of " + Arrays.toString(type.getEnumConstants()));
    }
  }

  /** Stripped, or null when absent or blank. */
  public static String optionalString(Context ctx, String name) {
    return raw(ctx, name);
  }

  /** 400 INVALID_PARAMETER "{name} {message}". */
  public static BadRequestException invalid(String name, String message) {
    return new BadRequestException("INVALID_PARAMETER", name + " " + message);
  }

  private static String raw(Context ctx, String name) {
    String raw = ctx.queryParam(name);
    return raw == null || raw.isBlank() ? null : raw.strip();
  }
}
