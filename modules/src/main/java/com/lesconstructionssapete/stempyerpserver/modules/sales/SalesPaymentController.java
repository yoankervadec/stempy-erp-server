package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Operator;
import com.lesconstructionssapete.stempyerpserver.platform.error.ErpException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.idempotency.IdempotencyKey;
import com.lesconstructionssapete.stempyerpserver.platform.web.ActionParam;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints.Action;
import com.lesconstructionssapete.stempyerpserver.platform.web.FactBox;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.Link;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceAction;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

import io.javalin.http.Context;

/**
 * HTTP for back-office payments and applying the customer ledger
 * (docs/ARCHITECTURE.md §33.15 step 7, docs/API_GUIDE.md §13):
 *
 * <pre>
 * QUERY  /sales/payments ... GET /sales/payments/{id}           the generic reads          sales.payment.read
 * POST   /sales/payments                                         posted at once, 201        sales.payment.post
 *        (Idempotency-Key header: a retry answers with the first payment, Idempotent-Replayed: true)
 * POST   /sales/payments/{id}/reverse  {version?, reversalDate?, reason?}                  sales.payment.reverse
 * POST   /sales/customer-ledger/{id}/apply  {applications?}      the entry                  sales.customerLedger.apply
 * POST   /sales/customer-ledger/{id}/unapply                     the entry                  sales.customerLedger.apply
 * QUERY  /sales/customer-ledger-applications ...                 the generic reads          sales.customerLedger.read
 * POST   /sales/customer-ledger-applications/{id}/unapply        the application            sales.customerLedger.apply
 * /sales/payment-methods                                         the generic routes         sales.paymentMethod.*
 * </pre>
 */
final class SalesPaymentController {

  static final String REPLAYED_HEADER = "Idempotent-Replayed";

  /** Take back a posted payment: a bounced cheque, a mistake. */
  static final ResourceAction REVERSE = ResourceAction.onRecord("reverse").post("/reverse")
      .permission(SalesPaymentService.REVERSE_PERMISSION)
      .param(ActionParam.date("reversalDate").required().defaultWorkDate())
      .param(ActionParam.string("reason").maxLength(255))
      .confirm()
      .when(row -> SalesPaymentStatus.POSTED.name().equals(row.get(SalesPayment.STATUS.name())));

  /** Settle what the customer has open the other way, the oldest due date first. */
  static final ResourceAction APPLY = ResourceAction.onRecord("apply").post("/apply")
      .permission(SalesPaymentService.APPLY_PERMISSION)
      .confirm()
      .when(row -> signum(row.get(CustomerLedgerEntry.OPEN_AMOUNT.name())) != 0);

  /** Undo every application of the entry: offered once something of it is settled. */
  static final ResourceAction UNAPPLY_ENTRY = ResourceAction.onRecord("unapply").post("/unapply")
      .permission(SalesPaymentService.APPLY_PERMISSION)
      .confirm()
      .when(row -> !same(row.get(CustomerLedgerEntry.AMOUNT.name()),
          row.get(CustomerLedgerEntry.OPEN_AMOUNT.name())));

  /** Undo one application. */
  static final ResourceAction UNAPPLY_ONE = ResourceAction.onRecord("unapply").post("/unapply")
      .permission(SalesPaymentService.APPLY_PERMISSION)
      .confirm()
      .when(row -> row.get(CustomerLedgerApplication.UNAPPLIED_AT.name()) == null);

  private final SalesPaymentService service;
  private final EntityEndpoints entities;

  SalesPaymentController(SalesPaymentService service, EntityEndpoints entities) {
    this.service = service;
    this.entities = entities;
  }

  void register(Routes routes) {
    String payments = SalesModule.PAYMENTS_PATH;
    entities.register(routes, payments, SalesPayment.DEF, SalesModule.PAYMENT, Action.READ);
    entities.rules(SalesPayment.DEF, new SalesPaymentRules());
    // the generic create form posts to the hand-written route below
    entities.declareWrite(SalesPayment.DEF, Action.CREATE, SalesPaymentService.POST_PERMISSION);
    entities.action(SalesPayment.DEF, REVERSE);
    entities.source(SalesPayment.DEF, SalesPaymentService.DOCUMENT_TYPE);
    entities.factbox(SalesPayment.DEF, FactBox.list("applications",
        Link.toList(CustomerLedgerApplication.DEF.name())
            .where(CustomerLedgerApplication.ENTRY_ID.name(), Operator.EQUALS,
                Link.row(SalesPayment.LEDGER_ENTRY_ID.name())))
        .columns(CustomerLedgerApplication.APPLIED_TO_ENTRY_ID.name(), CustomerLedgerApplication.AMOUNT.name(),
            CustomerLedgerApplication.APPLICATION_DATE.name(), CustomerLedgerApplication.UNAPPLIED_AT.name()));
    entities.layout(SalesPayment.DEF, RecordLayout.of(SalesPayment.DEF)
        .section("general", 2, SalesPayment.PAYMENT_NO, SalesPayment.STATUS, SalesPayment.CUSTOMER_ID,
            SalesPayment.PAYMENT_DATE, SalesPayment.PAYMENT_METHOD_ID, SalesPayment.REFERENCE, SalesPayment.AMOUNT)
        .section("notes", 1, SalesPayment.NOTES)
        .section("posting", 2, SalesPayment.JOURNAL_ENTRY_ID, SalesPayment.LEDGER_ENTRY_ID)
        .section("reversal", 2, SalesPayment.REVERSAL_DATE, SalesPayment.REVERSAL_REASON,
            SalesPayment.REVERSAL_JOURNAL_ENTRY_ID, SalesPayment.REVERSED_AT, SalesPayment.REVERSED_BY)
        .promoted(SalesPayment.CUSTOMER_ID, SalesPayment.PAYMENT_DATE, SalesPayment.AMOUNT));
    routes.post(payments, ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      var posted = service.post(rc, JsonBodies.read(ctx, JsonNode.class), ctx.header(IdempotencyKey.HEADER));
      ctx.status(201).header("Location", payments + "/" + posted.id());
      if (posted.replayed()) {
        ctx.header(REPLAYED_HEADER, "true");
      }
      ctx.json(read(rc, SalesPayment.DEF, posted.id()));
    });
    routes.post(payments + "/{id}/reverse", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = RequestParams.id(ctx, "salesPayment");
      try {
        service.reverse(rc, id, body(ctx));
      } catch (ErpException e) {
        throw entities.withCurrent(e, rc, SalesPayment.DEF, id);
      }
      ctx.json(read(rc, SalesPayment.DEF, id));
    });

    // applying the customer ledger
    String ledger = SalesModule.LEDGER_PATH;
    entities.action(CustomerLedgerEntry.DEF, APPLY);
    entities.action(CustomerLedgerEntry.DEF, UNAPPLY_ENTRY);
    entities.factbox(CustomerLedgerEntry.DEF, FactBox.list("appliedTo",
        Link.toList(CustomerLedgerApplication.DEF.name())
            .where(CustomerLedgerApplication.ENTRY_ID.name(), Operator.EQUALS, Link.row("id")))
        .columns(CustomerLedgerApplication.APPLIED_TO_ENTRY_ID.name(), CustomerLedgerApplication.AMOUNT.name(),
            CustomerLedgerApplication.APPLICATION_DATE.name(), CustomerLedgerApplication.UNAPPLIED_AT.name()));
    entities.factbox(CustomerLedgerEntry.DEF, FactBox.list("appliedFrom",
        Link.toList(CustomerLedgerApplication.DEF.name())
            .where(CustomerLedgerApplication.APPLIED_TO_ENTRY_ID.name(), Operator.EQUALS, Link.row("id")))
        .columns(CustomerLedgerApplication.ENTRY_ID.name(), CustomerLedgerApplication.AMOUNT.name(),
            CustomerLedgerApplication.APPLICATION_DATE.name(), CustomerLedgerApplication.UNAPPLIED_AT.name()));
    routes.post(ledger + "/{id}/apply", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = RequestParams.id(ctx, "customerLedgerEntry");
      service.apply(rc, id, body(ctx));
      ctx.json(read(rc, CustomerLedgerEntry.DEF, id));
    });
    routes.post(ledger + "/{id}/unapply", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = RequestParams.id(ctx, "customerLedgerEntry");
      service.unapplyEntry(rc, id);
      ctx.json(read(rc, CustomerLedgerEntry.DEF, id));
    });
    String applications = SalesModule.APPLICATIONS_PATH;
    entities.register(routes, applications, CustomerLedgerApplication.DEF, SalesModule.LEDGER, Action.READ);
    entities.action(CustomerLedgerApplication.DEF, UNAPPLY_ONE);
    routes.post(applications + "/{id}/unapply", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = RequestParams.id(ctx, "customerLedgerApplication");
      service.unapplyOne(rc, id);
      ctx.json(read(rc, CustomerLedgerApplication.DEF, id));
    });
  }

  /** An optional body: none, or an empty one, is null. */
  private static JsonNode body(Context ctx) {
    return ctx.body().isBlank() ? null : JsonBodies.read(ctx, JsonNode.class);
  }

  private Map<String, Object> read(RequestContext rc, EntityDefinition<?> entity, long id) {
    return entities.read(rc, entity, id)
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", entity.name() + " not found"));
  }

  private static int signum(Object amount) {
    return amount == null ? 0 : new BigDecimal(amount.toString()).signum();
  }

  private static boolean same(Object a, Object b) {
    return a != null && b != null && new BigDecimal(a.toString()).compareTo(new BigDecimal(b.toString())) == 0;
  }
}
