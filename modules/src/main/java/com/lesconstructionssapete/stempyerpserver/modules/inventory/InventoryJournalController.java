package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.util.Set;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

import io.javalin.http.BadRequestResponse;

/**
 * The hand-written route of inventory journals (docs/ARCHITECTURE.md §30.8),
 * as sales journals' (§28.5): POST /inventory/journals/{id}/post with an
 * optional {"version": n}, answering with the posted journal as GET shows it;
 * a 409 VERSION_CONFLICT or ALREADY_POSTED carries the journal as it is now as
 * "current". The rest are document routes.
 */
public class InventoryJournalController {

  private static final ObjectMapper JSON = new ObjectMapper();

  /**
   * The refusals that mean "what you see is no longer the journal": they carry
   * the current one.
   */
  private static final Set<String> STALE = Set.of("VERSION_CONFLICT", "ALREADY_POSTED");

  private final InventoryJournalPostingService posting;
  private final DocumentEndpoints documents;
  private final Document journals;

  public InventoryJournalController(InventoryJournalPostingService posting, DocumentEndpoints documents, Document journals) {
    this.posting = posting;
    this.documents = documents;
    this.journals = journals;
  }

  public void register(Routes routes, String path) {
    routes.post(path + "/{id}/post", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = journalId(ctx.pathParam("id"));
      try {
        posting.post(rc, id, version(ctx.body()));
      } catch (ConflictException e) {
        // a stale view: the journal as it is now, for the client's conflict dialog
        // (§23.8, §23.9)
        if (e.current() == null && STALE.contains(e.code())) {
          throw e.withCurrent(documents.read(rc, journals, id));
        }
        throw e;
      }
      ctx.json(documents.read(rc, journals, id));
    });
  }

  /** A non-numeric id can't exist: 404, like a missing one. */
  private static long journalId(String raw) {
    try {
      return Long.parseLong(raw);
    } catch (NumberFormatException e) {
      throw new ResourceNotFoundException("NOT_FOUND", "inventoryJournal " + raw + " not found");
    }
  }

  /**
   * The optional {"version": n}: no body, or no version, posts the journal as it
   * stands.
   */
  private static Long version(String body) {
    if (body == null || body.isBlank()) {
      return null;
    }
    JsonNode node;
    try {
      node = JSON.readTree(body);
    } catch (JsonProcessingException e) {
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
