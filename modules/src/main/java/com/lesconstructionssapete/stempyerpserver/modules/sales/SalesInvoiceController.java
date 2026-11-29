package com.lesconstructionssapete.stempyerpserver.modules.sales;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

import io.javalin.http.BadRequestResponse;

/**
 * The hand-written route of sales invoices (docs/ARCHITECTURE.md §28.5):
 * POST /sales/invoices/{id}/post with an optional {"version": n}, answering
 * with the posted invoice as GET shows it. The rest are document routes.
 */
public class SalesInvoiceController {

  private static final ObjectMapper JSON = new ObjectMapper();

  private final SalesPostingService posting;
  private final DocumentEndpoints documents;
  private final Document invoices;

  public SalesInvoiceController(SalesPostingService posting, DocumentEndpoints documents, Document invoices) {
    this.posting = posting;
    this.documents = documents;
    this.invoices = invoices;
  }

  public void register(Routes routes, String path) {
    routes.post(path + "/{id}/post", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = invoiceId(ctx.pathParam("id"));
      posting.post(rc, id, version(ctx.body()));
      ctx.json(documents.read(rc, invoices, id));
    });
  }

  /** A non-numeric id can't exist: 404, like a missing one. */
  private static long invoiceId(String raw) {
    try {
      return Long.parseLong(raw);
    } catch (NumberFormatException e) {
      throw new ResourceNotFoundException("NOT_FOUND", "salesInvoice " + raw + " not found");
    }
  }

  /** The optional {"version": n}: no body, or no version, posts the invoice as it stands. */
  private static Long version(String body) {
    if (body == null || body.isBlank()) {
      return null;
    }
    JsonNode node;
    try {
      node = JSON.readTree(body);
    } catch (Exception e) {
      throw new BadRequestResponse("Request body is not valid JSON for this endpoint");
    }
    JsonNode version = node == null ? null : node.get("version");
    if (version == null || version.isNull()) {
      return null;
    }
    if (!version.isIntegralNumber() || !version.canConvertToLong()) {
      throw ValidationFailedException.field("version", "INVALID_VALUE", "must be an integer");
    }
    return version.asLong();
  }
}
