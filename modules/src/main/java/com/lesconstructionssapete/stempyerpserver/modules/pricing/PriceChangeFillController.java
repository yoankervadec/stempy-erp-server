package com.lesconstructionssapete.stempyerpserver.modules.pricing;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceAction;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * The routes of a draft price change's fill actions (docs/ARCHITECTURE.md
 * §32.4): POST /pricing/price-changes/{id}{suffix} with the action's body,
 * answering with the change as GET shows it; a VERSION_CONFLICT or
 * NOT_A_DRAFT carries it as it is now ("current"), as a posting's refusals do.
 */
public class PriceChangeFillController {

  /** A fill action's work on one draft: the caller, the change, the request's body (null when empty). */
  @FunctionalInterface
  public interface Fill {
    void run(RequestContext rc, long changeId, JsonNode body);
  }

  private final EntityEndpoints crud;
  private final DocumentEndpoints documents;
  private final Document changes;

  PriceChangeFillController(EntityEndpoints crud, DocumentEndpoints documents, Document changes) {
    this.crud = crud;
    this.documents = documents;
    this.changes = changes;
  }

  /** Offers the action on drafts (/meta) and serves its route. */
  PriceChangeFillController register(Routes routes, ResourceAction action, Fill fill) {
    crud.action(PriceChange.DEF, action);
    routes.post(PricingModule.CHANGES_PATH + "/{id}" + action.suffix(), ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = RequestParams.id(ctx, "Price change");
      JsonNode body = ctx.body().isBlank() ? null : JsonBodies.read(ctx, JsonNode.class);
      try {
        fill.run(rc, id, body);
      } catch (ConflictException e) {
        if (e.current() == null && ("VERSION_CONFLICT".equals(e.code()) || "NOT_A_DRAFT".equals(e.code()))) {
          throw e.withCurrent(documents.read(rc, changes, id));
        }
        throw e;
      }
      ctx.json(documents.read(rc, changes, id));
    });
    return this;
  }
}
