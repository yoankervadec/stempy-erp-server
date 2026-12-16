package com.lesconstructionssapete.stempyerpserver.modules.pos;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.IdempotencyKey;
import com.lesconstructionssapete.stempyerpserver.platform.security.DeviceKeys;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

import io.javalin.http.Context;

/**
 * Receipts and the electronic journal (docs/ARCHITECTURE.md §33.14). The till's
 * routes take a POS session's token and the workstation's X-Device-Key:
 *
 * <pre>
 * POST /pos/carts/{id}/receipts        pos.sale.make (a copy: pos.receipt.reprint, or an approval)
 *      {gift, language, columns} -> {print, receipt, layout}; Idempotency-Key optional
 * GET  /pos/journal                    pos.report.read
 *      ?registerId=&amp;sessionId=&amp;employeeId=&amp;status=&amp;from=&amp;to=&amp;receiptNo=&amp;cursor=&amp;limit=
 * GET  /pos/transactions/{id}/receipt  posAdmin.transaction.read, the back office's preview
 *      ?gift=&amp;language=&amp;columns= -> {receipt, layout, prints}
 * </pre>
 */
public class PosReceiptController {

  public static final String JOURNAL_PATH = "/pos/journal";

  private final PosReceiptService receipts;
  private final PermissionChecker permissions;

  public PosReceiptController(PosReceiptService receipts, PermissionChecker permissions) {
    this.receipts = receipts;
    this.permissions = permissions;
  }

  public void register(Routes routes) {
    routes.post(PosCartController.CARTS_PATH + "/{id}/receipts", ctx -> {
      RequestContext rc = require(ctx, PosService.SIGN_IN);
      PosReceiptService.Answer answer = receipts.print(rc, deviceKey(ctx), RequestParams.id(ctx, "Cart"),
          body(ctx), ctx.header(IdempotencyKey.HEADER));
      if (answer.replayed()) {
        ctx.header(PosDrawerController.REPLAYED_HEADER, "true");
      }
      ctx.json(answer.body());
    });
    routes.get(JOURNAL_PATH, ctx -> {
      RequestContext rc = require(ctx, PosDrawerController.REPORT);
      ctx.json(receipts.journal(rc, deviceKey(ctx), ctx::queryParam));
    });
    routes.get(PosModule.TRANSACTIONS_PATH + "/{id}/receipt", ctx -> {
      RequestContext rc = require(ctx, PosModule.TRANSACTION + ".read");
      ctx.json(receipts.preview(rc, RequestParams.id(ctx, "Transaction"), ctx::queryParam));
    });
  }

  private RequestContext require(Context ctx, String permission) {
    RequestContext rc = RequestContexts.require(ctx);
    permissions.require(rc, permission);
    return rc;
  }

  private static String deviceKey(Context ctx) {
    return DeviceKeys.fromRequest(ctx).orElse(null);
  }

  private static JsonNode body(Context ctx) {
    return ctx.body().isBlank() ? null : JsonBodies.read(ctx, JsonNode.class);
  }
}
