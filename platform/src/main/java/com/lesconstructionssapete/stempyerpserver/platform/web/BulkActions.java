package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.BadRequestException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ErpException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;

import io.javalin.http.Context;
import io.javalin.http.Handler;

/**
 * A record action run on selected rows (docs/ARCHITECTURE.md §23.9, §23.15
 * B8): POST {path}{suffix}/bulk with {"ids": [...], "params": {...}}.
 *
 * <ul>
 * <li>The whole request is refused before any work on a bad body (400), a
 * missing permission (403) or more than {@link #MAX_IDS} ids (422
 * TOO_MANY_IDS).</li>
 * <li>Then each id runs on its own, one after the other, in the order sent
 * (repeats dropped): the handler opens its own transaction, so one refusal
 * undoes only that id. Numbers taken in a series follow the order sent.</li>
 * <li>The answer is 200 with one result per id, {"id", "ok"} plus, on a
 * refusal, "error": the problem body a single call would have answered,
 * translated (without "current": the client reloads the list).</li>
 * </ul>
 */
public final class BulkActions {

  /** Ids per request: about what one confirmation should cover, and well within a request's time. */
  public static final int MAX_IDS = 200;

  /**
   * Runs the action on one id, as its single-record route does, in a
   * transaction of its own (not the caller's: there is none).
   */
  @FunctionalInterface
  public interface BulkHandler {
    /**
     * @param params the request's "params" object (empty when absent): what the
     *               single route takes as its body
     */
    void run(RequestContext rc, long id, JsonNode params);
  }

  /** One id's outcome; error is null when ok. */
  public record Result(long id, boolean ok, ApiError error) {
  }

  private final PermissionChecker permissions;
  private final ErrorTranslator translator = new ErrorTranslator();
  private final ErrorLocalizer localizer;

  BulkActions(PermissionChecker permissions, Messages messages) {
    this.permissions = Objects.requireNonNull(permissions, "permissions");
    this.localizer = new ErrorLocalizer(messages);
  }

  Handler handler(ResourceAction action, BulkHandler run) {
    Objects.requireNonNull(run, "run");
    return ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      permissions.require(rc, action.permission());
      Request request = parse(ctx);
      List<Result> results = run(rc, ctx.path(), request, run);
      long ok = results.stream().filter(Result::ok).count();
      Map<String, Object> body = new LinkedHashMap<>();
      body.put("results", results.stream().map(BulkActions::json).toList());
      body.put("summary", Map.of("ok", ok, "failed", results.size() - ok));
      ctx.json(body);
    };
  }

  /** The ids (repeats dropped, order kept) and the params. */
  record Request(List<Long> ids, JsonNode params) {
  }

  static Request parse(Context ctx) {
    JsonNode body = object(ctx, "{\"ids\": [...], \"params\": {...}}");
    List<Long> ids = ids(body, MAX_IDS);
    JsonNode params = body.get("params");
    if (params == null || params.isNull()) {
      params = JsonNodeFactory.instance.objectNode();
    } else if (!params.isObject()) {
      throw ValidationFailedException.field("params", "INVALID_VALUE", "params is an object");
    }
    return new Request(ids, params);
  }

  /**
   * The body's "ids": at least one, positive whole numbers, repeats dropped
   * (order kept), at most {@code max} (422 TOO_MANY_IDS, params.max). Shared
   * with bulk print.
   */
  public static List<Long> ids(JsonNode body, int max) {
    JsonNode ids = body.get("ids");
    if (ids == null || !ids.isArray() || ids.isEmpty()) {
      throw ValidationFailedException.field("ids", "REQUIRED", "at least one id is needed");
    }
    Set<Long> unique = new LinkedHashSet<>();
    for (JsonNode id : ids) {
      if (!id.isIntegralNumber() || !id.canConvertToLong() || id.asLong() <= 0) {
        throw ValidationFailedException.field("ids", "INVALID_VALUE", "ids are positive whole numbers");
      }
      unique.add(id.asLong());
    }
    if (unique.size() > max) {
      throw ValidationFailedException.field("ids", "TOO_MANY_IDS", "at most " + max + " ids at a time",
          Map.of("max", max));
    }
    return List.copyOf(unique);
  }

  /** The body as a JSON object; 400 INVALID_BODY otherwise. */
  public static JsonNode object(Context ctx, String expected) {
    JsonNode body = JsonBodies.read(ctx, JsonNode.class);
    if (!body.isObject()) {
      throw new BadRequestException("INVALID_BODY", "Expected " + expected);
    }
    return body;
  }

  List<Result> run(RequestContext rc, String path, Request request, BulkHandler run) {
    List<Result> results = new ArrayList<>(request.ids().size());
    for (long id : request.ids()) {
      try {
        // a copy: one id's handler can't change what the next one gets
        run.run(rc, id, request.params().deepCopy());
        results.add(new Result(id, true, null));
      } catch (Exception e) {
        // translated as the single call would answer; logged there, with the request id
        ApiError error = translator.translate(e, rc.requestId(), path + "#" + id).body();
        Map<String, Object> params = e instanceof ErpException erp ? erp.params() : Map.of();
        results.add(new Result(id, false, localizer.localize(error, rc.language(), params)));
      }
    }
    return results;
  }

  private static Map<String, Object> json(Result r) {
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("id", r.id());
    out.put("ok", r.ok());
    if (r.error() != null) {
      out.put("error", r.error());
    }
    return out;
  }
}
