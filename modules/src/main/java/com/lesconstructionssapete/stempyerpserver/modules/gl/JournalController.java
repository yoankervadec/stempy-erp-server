package com.lesconstructionssapete.stempyerpserver.modules.gl;

import java.util.Map;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.IdempotencyKey;
import com.lesconstructionssapete.stempyerpserver.platform.web.ActionParam;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Operator;
import com.lesconstructionssapete.stempyerpserver.platform.web.Cue;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;
import com.lesconstructionssapete.stempyerpserver.platform.web.Link;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceAction;
import com.lesconstructionssapete.stempyerpserver.platform.web.Listing;
import com.lesconstructionssapete.stempyerpserver.platform.web.PageRequest;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;


/**
 * HTTP for journal entries (docs/API_GUIDE.md, "General ledger"):
 *
 * <pre>
 * POST   /gl/journal-entries                     a manual entry  201 + Location   gl.journal.post
 *        (Idempotency-Key header: a retry answers with the first entry, Idempotent-Replayed: true)
 * GET    /gl/journal-entries?from=&amp;to=&amp;sourceType=&amp;limit=&amp;offset=   newest first      gl.journal.read
 * GET    /gl/journal-entries/{id}                one, with its lines                gl.journal.read
 * POST   /gl/journal-entries/{id}/reverse        { postingDate, description? }  201 gl.journal.reverse
 * GET    /gl/journal-entries/{id}/history        POSTED / REVERSED entries          + audit.history.read
 * </pre>
 */
public class JournalController {

  public static final String PATH = "/gl/journal-entries";
  public static final String REPLAYED_HEADER = "Idempotent-Replayed";


  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();
  private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {
  };

  /** Reverse an entry not yet reversed and not itself a reversal (§22.5). */
  static final ResourceAction REVERSE = ResourceAction.onRecord("reverse").post("/reverse")
      .permission(JournalService.REVERSE)
      .param(ActionParam.date("postingDate").required().defaultWorkDate())
      .param(ActionParam.string("description").maxLength(255))
      .confirm()
      .when(row -> row.get("reversedById") == null && row.get("reversalOfId") == null);

  private final JournalService service;
  private final EntityEndpoints entities;

  public JournalController(JournalService service, EntityEndpoints entities) {
    this.service = service;
    this.entities = entities;
  }

  public void register(Routes routes) {
    // the generic list, the Reverse button and the entry page (docs/ARCHITECTURE.md §23.13, GL pilot)
    entities.registerQuery(routes, PATH, JournalEntry.DEF, "gl.journal");
    entities.action(JournalEntry.DEF, REVERSE);
    // entries posted by documents (§23.15 C12): each document's Navigate lists its own, and an entry's
    // source number opens the document
    entities.entries(JournalEntry.DEF, JournalEntry.SOURCE_TYPE, JournalEntry.SOURCE_ID, JournalEntry.SOURCE_NO);
    // Role Center (§23.15 D15): what was posted this month
    entities.cue(Cue.of("glEntriesThisMonth", Link.toList(JournalEntry.DEF.name()).where(
        JournalEntry.POSTING_DATE.name(), Operator.GREATER_THAN_OR_EQUALS, Link.startOfMonth())));
    entities.layout(JournalEntry.DEF, RecordLayout.of(JournalEntry.DEF)
        .section("general", 2, JournalEntry.ENTRY_NO, JournalEntry.POSTING_DATE, JournalEntry.PERIOD_ID,
            JournalEntry.TOTAL, JournalEntry.DESCRIPTION)
        .section("source", 2, JournalEntry.SOURCE_TYPE, JournalEntry.SOURCE_NO, JournalEntry.REVERSAL_OF_ID,
            JournalEntry.REVERSED_BY_ID)
        .collection(JournalEntry.LINES_REL, c -> c
            .columns(JournalLine.LINE_NO, JournalLine.ACCOUNT_ID, JournalLine.DESCRIPTION, JournalLine.DEBIT,
                JournalLine.CREDIT)
            .footerSum(JournalLine.DEBIT, JournalLine.CREDIT)));
    routes.post(PATH, ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      var posted = service.postManual(rc, JsonBodies.read(ctx, JsonNode.class), ctx.header(IdempotencyKey.HEADER));
      ctx.status(201).header("Location", PATH + "/" + posted.entry().id());
      if (posted.replayed()) {
        ctx.header(REPLAYED_HEADER, "true");
      }
      ctx.json(decorated(rc, posted.entry()));
    });
    routes.get(PATH, ctx -> {
      PageRequest page = RequestParams.page(ctx);
      ctx.json(new Listing<>(service.listEntries(RequestContexts.require(ctx), RequestParams.optionalDate(ctx, "from"),
          RequestParams.optionalDate(ctx, "to"), RequestParams.optionalString(ctx, "sourceType"), page.limit(),
          page.offset()), page));
    });
    routes.get(PATH + "/{id}", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      ctx.json(decorated(rc, service.getEntry(rc, RequestParams.id(ctx, "Journal entry"))));
    });
    routes.post(PATH + "/{id}/reverse", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      var reversal = service.reverse(rc, RequestParams.id(ctx, "Journal entry"), JsonBodies.read(ctx, JsonNode.class));
      ctx.status(201).header("Location", PATH + "/" + reversal.id()).json(decorated(rc, reversal));
    });
    routes.get(PATH + "/{id}/history", ctx -> {
      PageRequest page = RequestParams.page(ctx);
      ctx.json(new Listing<>(service.history(RequestContexts.require(ctx), RequestParams.id(ctx, "Journal entry"), page.limit(), page.offset()),
          page));
    });
  }

  /** An entry as every answer shows it: the view with _refs (entry and lines) and _meta (§23.9). */
  private Map<String, Object> decorated(RequestContext rc, Object view) {
    Map<String, Object> entry = JSON.convertValue(view, MAP);
    return entities.decorate(rc, JournalEntry.DEF, entry, Map.of("lines", JournalLine.DEF));
  }



}
