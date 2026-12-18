package com.lesconstructionssapete.stempyerpserver.modules.sales;

import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * What each line of a posted invoice may still be credited (docs/ARCHITECTURE.md
 * §28.7): GET /sales/posted-invoices/{id}/creditable-lines, for the back
 * office's credit note lines (creditedLineId).
 */
final class CreditableLinesController {

  private final SalesPostingService posting;

  CreditableLinesController(SalesPostingService posting) {
    this.posting = posting;
  }

  void register(Routes routes) {
    routes.get(SalesModule.POSTED_INVOICES_PATH + "/{id}/creditable-lines", ctx -> ctx.json(
        posting.creditableLines(RequestContexts.require(ctx), RequestParams.id(ctx, "Posted sales invoice"))));
  }
}
