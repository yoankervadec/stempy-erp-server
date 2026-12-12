package com.lesconstructionssapete.stempyerpserver.modules.pos;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.error.ForbiddenException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.security.AuthFilter;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

import io.javalin.http.Context;

/**
 * POST /pos/sign-in {employeeNo, pin} -> 200 PosSignIn: with the store
 *      account's session, X-Device-Key and the company; 403 POS_SESSION with
 *      a POS session's token, then PosService.signIn's refusals
 * POST /pos/sign-out -> 204: a POS session's token ends it; an account
 *      session's ends its POS sessions (no company needed)
 * GET  /pos/session -> 200 PosSessionView: with a POS session's token, who
 *      is signed in and where (a till restoring a kept token); 404
 *      NO_POS_SESSION with an account session's
 *
 * All are open to any session: the sign-in makes its own checks.
 */
public class PosController {

  private final PosService service;

  public PosController(PosService service) {
    this.service = service;
  }

  public void register(Routes routes) {
    routes.post("/pos/sign-in", this::signIn);
    routes.post("/pos/sign-out", this::signOut);
    routes.get("/pos/session", this::session);
  }

  private void session(Context ctx) {
    RequestContexts.requireUserId(ctx); // 401 without a session
    if (!RequestContexts.isPosSession(ctx)) {
      throw new ResourceNotFoundException("NO_POS_SESSION", "No employee is signed in to the POS with this session");
    }
    RequestContexts.require(ctx); // the session's company, with the account's membership there
    ctx.json(service.session(AuthFilter.bearerToken(ctx).orElseThrow()));
  }

  private void signIn(Context ctx) {
    RequestContexts.requireUserId(ctx); // 401 without a session
    if (RequestContexts.isPosSession(ctx)) {
      throw new ForbiddenException("POS_SESSION", "Sign in to the POS with the store account's session");
    }
    var response = service.signIn(RequestContexts.require(ctx), AuthFilter.bearerToken(ctx).orElseThrow(),
        DeviceKeys.fromRequest(ctx).orElse(null), JsonBodies.read(ctx, JsonNode.class), ctx.ip(), ctx.userAgent());
    ctx.header("Cache-Control", "no-store"); // the body holds a credential
    ctx.json(response);
  }

  private void signOut(Context ctx) {
    RequestContexts.requireUserId(ctx); // 401 without a session; any company is fine
    service.signOut(AuthFilter.bearerToken(ctx).orElseThrow());
    ctx.status(204);
  }
}
