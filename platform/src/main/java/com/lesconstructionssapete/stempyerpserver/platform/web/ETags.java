package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

import io.javalin.http.Context;

/**
 * JSON answers with an ETag, a hash of the body: a client sending it back in
 * If-None-Match gets 304 until the answer changes. The answer is still
 * computed each time; what is saved is sending and reading it. The body must
 * always come out the same for the same content (a fixed key order).
 */
public final class ETags {

  private ETags() {
  }

  /** Answers 200 with this JSON body and its ETag, or 304 when the client has it. */
  public static void json(Context ctx, byte[] body) {
    String etag = of(body);
    ctx.header("ETag", etag);
    ctx.header("Cache-Control", "private, no-cache");
    if (etag.equals(ctx.header("If-None-Match"))) {
      ctx.status(304);
      return;
    }
    ctx.contentType("application/json").result(body);
  }

  static String of(byte[] body) {
    try {
      byte[] hash = MessageDigest.getInstance("SHA-256").digest(body);
      return "\"" + Base64.getUrlEncoder().withoutPadding().encodeToString(hash) + "\"";
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is not available", e);
    }
  }
}
