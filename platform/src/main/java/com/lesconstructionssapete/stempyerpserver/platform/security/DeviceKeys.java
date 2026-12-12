package com.lesconstructionssapete.stempyerpserver.platform.security;

import java.util.Optional;

import io.javalin.http.Context;

/**
 * The device key a paired computer sends on its company's requests
 * (docs/ARCHITECTURE.md §36.4). A credential of the computer, not of a user:
 * it never signs anyone in by itself, and it is never logged. Generated and
 * hashed as session tokens are (SessionTokens).
 */
public final class DeviceKeys {

  public static final String HEADER = "X-Device-Key";

  private DeviceKeys() {
  }

  /** The header's value, if sent and not blank. */
  public static Optional<String> fromRequest(Context ctx) {
    return Optional.ofNullable(ctx.header(HEADER)).map(String::strip).filter(s -> !s.isEmpty());
  }
}
