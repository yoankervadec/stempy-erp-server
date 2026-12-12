package com.lesconstructionssapete.stempyerpserver.modules.users;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.users.dto.LoginRequest;
import com.lesconstructionssapete.stempyerpserver.platform.error.ForbiddenException;
import com.lesconstructionssapete.stempyerpserver.platform.security.AuthFilter;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

import io.javalin.http.Context;

/**
 * POST /auth/login {"userNo","password"} -> 200 {token, expiresAt, idleTimeoutSeconds, user, companies,
 *                                                defaultCompanyId, language}
 * POST /auth/logout (Bearer token)       -> 204   (no company needed)
 * GET  /auth/session (Bearer token)      -> 200 {expiresAt, idleTimeoutSeconds, user, companies,
 *                                                defaultCompanyId, language}: the login answer without
 *                                                the token, for a kept token (no company needed)
 * GET  /auth/me     (Bearer token)       -> 200 {user, company, permissions, language} for the request's
 *                                                company (X-Company-Id, else the default)
 * PATCH /auth/me    any of {"language": "fr" | "en" | null, "timeZone": "America/Vancouver" | null,
 *                    "workDate": "2026-11-30" | null}  -> 200 as GET: the caller's own language and
 *                                                time zone (null: follow each company's), this
 *                                                session's work date (null: today), §23.15 C13
 * POST /auth/me/password {"currentPassword","newPassword"} -> 204   (no company needed): ends the
 *                                                caller's other sessions, keeps this one; 403
 *                                                POS_SESSION with a POS session's token
 *
 * With a POS session's token (docs/ARCHITECTURE.md §37.6), logout ends that
 * POS session only, and /auth/session answers with its own expiry and idle
 * timeout.
 *
 * Login is public. Don't send an Authorization header with it: a stale token
 * is rejected (401 SESSION_INVALID) before login runs.
 */
public class AuthController {

  private final AuthService auth;
  public AuthController(AuthService auth) {
    this.auth = auth;
  }

  public void register(Routes routes) {
    routes.post("/auth/login", this::login);
    routes.post("/auth/logout", this::logout);
    routes.get("/auth/session", this::session);
    routes.get("/auth/me", this::me);
    routes.patch("/auth/me", this::updateMe);
    routes.post("/auth/me/password", this::changePassword);
  }

  private void login(Context ctx) {
    LoginRequest request = JsonBodies.read(ctx, LoginRequest.class);
    var response = auth.login(request, ctx.ip(), ctx.userAgent());
    ctx.header("Cache-Control", "no-store"); // the body holds a credential
    ctx.json(response);
  }

  private void session(Context ctx) {
    long userId = RequestContexts.requireUserId(ctx); // 401 if no valid session; any company is fine
    ctx.json(auth.session(userId, AuthFilter.bearerToken(ctx).orElseThrow(), RequestContexts.isPosSession(ctx)));
  }

  private void logout(Context ctx) {
    RequestContexts.requireUserId(ctx); // 401 if no valid session; any company is fine
    auth.logout(AuthFilter.bearerToken(ctx).orElseThrow());
    ctx.status(204);
  }

  private void me(Context ctx) {
    ctx.json(auth.profile(RequestContexts.require(ctx)));
  }

  private void changePassword(Context ctx) {
    long userId = RequestContexts.requireUserId(ctx); // 401 if no valid session; any company is fine
    if (RequestContexts.isPosSession(ctx)) { // it would end the account session the till runs under
      throw new ForbiddenException("POS_SESSION", "Change the password with the account's own session");
    }
    auth.changeOwnPassword(userId, AuthFilter.bearerToken(ctx).orElseThrow(), RequestContexts.requestId(ctx),
        JsonBodies.read(ctx, JsonNode.class));
    ctx.status(204);
  }

  private void updateMe(Context ctx) {
    ctx.json(auth.updateProfile(RequestContexts.require(ctx), AuthFilter.bearerToken(ctx).orElseThrow(),
        JsonBodies.read(ctx, JsonNode.class)));
  }
}
