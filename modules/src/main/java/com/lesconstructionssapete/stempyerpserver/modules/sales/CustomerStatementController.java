package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.Customer;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Format;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.web.ActionParam;
import com.lesconstructionssapete.stempyerpserver.platform.web.BulkActions;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.Link;
import com.lesconstructionssapete.stempyerpserver.platform.web.Report;
import com.lesconstructionssapete.stempyerpserver.platform.web.ReportParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * HTTP for customer statements and the ageing (docs/ARCHITECTURE.md §33.15
 * step 7b2, docs/API_GUIDE.md §13), all with sales.customerLedger.read:
 *
 * <pre>
 * GET  /sales/reports/customer-statement?customerId&amp;from&amp;to       report salesCustomerStatement (and /export)
 * GET  /sales/reports/customer-statement/pdf?customerId&amp;from&amp;to&amp;language   the statement, customer's language
 * POST /sales/reports/customer-statement/pdf/bulk {ids?, from?, to?, offset?, language?}
 *      several in one PDF, each on its own pages; without ids, the customers with a balance at "to",
 *      30 at a time, X-Next-Offset when more follow
 * GET  /sales/reports/ageing?asOf&amp;customerId                        report salesAgeing (and /export)
 * </pre>
 */
final class CustomerStatementController {

  static final String STATEMENT_PATH = "/sales/reports/customer-statement";
  static final String AGEING_PATH = "/sales/reports/ageing";
  /** Statements per PDF: rendered one after the other, as bulk print (§29.8). */
  static final int MAX_STATEMENTS = EntityEndpoints.MAX_PRINT_IDS;

  private final CustomerStatementService service;
  private final EntityEndpoints entities;
  private final Messages messages;

  CustomerStatementController(CustomerStatementService service, EntityEndpoints entities, Messages messages) {
    this.service = service;
    this.entities = entities;
    this.messages = messages;
  }

  void register(Routes routes) {
    Report statement = statement();
    entities.report(routes, statement);
    entities.report(routes, ageing());

    routes.get(STATEMENT_PATH + "/pdf", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      service.requireRead(rc); // before the parameters: a caller without it learns nothing from them
      ReportParams p = ReportParams.from(ctx, statement);
      Long customerId = p.integer("customerId");
      if (customerId == null) {
        throw ValidationFailedException.field("customerId", "REQUIRED", "a customer is needed");
      }
      String asked = ctx.queryParam("language");
      Language language = asked == null || asked.isBlank() ? null : EntityEndpoints.printLanguage(rc, asked);
      var printables = service.printables(rc, List.of(customerId), p.date("from"), p.date("to"), language);
      if (printables.isEmpty()) {
        throw new ResourceNotFoundException("NOT_FOUND", "customer not found");
      }
      entities.sendPrinted(ctx, rc, jobs(printables), title(rc));
    });

    routes.post(STATEMENT_PATH + "/pdf/bulk", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      service.requireRead(rc);
      JsonNode body = BulkActions.object(ctx,
          "{\"ids\"?: [...], \"from\"?: \"2026-11-01\", \"to\"?: \"2026-11-30\", \"offset\"?: 0, \"language\"?: \"fr\"}");
      LocalDate from = date(body, "from");
      LocalDate to = date(body, "to");
      JsonNode asked = body.get("language");
      if (asked != null && !asked.isNull() && !asked.isTextual()) {
        throw ValidationFailedException.field("language", "INVALID_VALUE", "must be one of fr, en");
      }
      Language language = asked == null || asked.isNull() ? null : EntityEndpoints.printLanguage(rc, asked.asText());
      List<Long> ids;
      JsonNode given = body.get("ids");
      if (given != null && !given.isNull()) {
        ids = BulkActions.ids(body, MAX_STATEMENTS);
      } else {
        int offset = offset(body);
        var selection = service.withBalance(rc, to, offset, MAX_STATEMENTS);
        ids = selection.customerIds();
        if (selection.more()) {
          ctx.header(EntityEndpoints.NEXT_OFFSET_HEADER, String.valueOf(offset + ids.size()));
        }
      }
      var printables = service.printables(rc, ids, from, to, language);
      // an id that is no live customer is left out and named, as bulk print does (§29.8)
      var found = printables.stream().map(CustomerStatementService.Printable::customerId).toList();
      var skipped = ids.stream().filter(id -> !found.contains(id)).map(id -> id + ":NOT_FOUND").toList();
      if (!skipped.isEmpty()) {
        ctx.header(EntityEndpoints.SKIPPED_HEADER, String.join(", ", skipped));
      }
      if (printables.isEmpty()) {
        throw new ResourceNotFoundException("NOTHING_TO_PRINT", "No statement to print");
      }
      entities.sendPrinted(ctx, rc, jobs(printables), title(rc));
    });
  }

  /** One customer's activity for a period, with the ageing of what is open at its end. */
  Report statement() {
    return Report.of("salesCustomerStatement", STATEMENT_PATH)
        .permission(CustomerStatementService.READ)
        .param(ActionParam.reference("customerId", () -> Customer.DEF).required())
        .param(ActionParam.date("from"))
        .param(ActionParam.date("to").required().defaultWorkDate())
        .figure("opening", FieldType.DECIMAL, Format.MONEY)
        .figure("closing", FieldType.DECIMAL, Format.MONEY)
        .figure("ageing.current", FieldType.DECIMAL, Format.MONEY)
        .figure("ageing.days1To30", FieldType.DECIMAL, Format.MONEY)
        .figure("ageing.days31To60", FieldType.DECIMAL, Format.MONEY)
        .figure("ageing.days61To90", FieldType.DECIMAL, Format.MONEY)
        .figure("ageing.over90", FieldType.DECIMAL, Format.MONEY)
        .rows("lines")
        // a line opens its ledger entry, which opens its document
        .rowDrillDown(Link.toRecord(CustomerLedgerEntry.DEF.name(), Link.row("entryId")))
        .column("entryDate", FieldType.DATE)
        .column("description", FieldType.STRING)
        .column("dueDate", FieldType.DATE)
        .column("charge", FieldType.DECIMAL, Format.MONEY).summedAs("charges")
        .column("credit", FieldType.DECIMAL, Format.MONEY).summedAs("credits")
        .column("balance", FieldType.DECIMAL, Format.MONEY)
        .totals("totals")
        .currency("currency")
        .data((rc, p) -> service.statement(rc, p.integer("customerId"), p.date("from"), p.date("to")));
  }

  /**
   * What each customer had open at the end of a day, by days past due. A
   * row opens the customer's statement for the month up to that day: the
   * as-of date travels as a parameter, never as today.
   */
  Report ageing() {
    Link statementOfRow = Link.toReport("salesCustomerStatement")
        .param("customerId", Link.row("customerId"))
        .param("to", Link.param("asOf"));
    return Report.of("salesAgeing", AGEING_PATH)
        .permission(CustomerStatementService.READ)
        .param(ActionParam.date("asOf").required().defaultWorkDate())
        .param(ActionParam.reference("customerId", () -> Customer.DEF))
        .rows("rows")
        .rowDrillDown(statementOfRow)
        .column("customerNo", FieldType.STRING)
        .column("customerName", FieldType.STRING)
        .column("buckets.current", FieldType.DECIMAL, Format.MONEY).summedAs("current")
        .column("buckets.days1To30", FieldType.DECIMAL, Format.MONEY).summedAs("days1To30")
        .column("buckets.days31To60", FieldType.DECIMAL, Format.MONEY).summedAs("days31To60")
        .column("buckets.days61To90", FieldType.DECIMAL, Format.MONEY).summedAs("days61To90")
        .column("buckets.over90", FieldType.DECIMAL, Format.MONEY).summedAs("over90")
        .column("buckets.total", FieldType.DECIMAL, Format.MONEY).summedAs("total")
        .totals("totals")
        .currency("currency")
        .data((rc, p) -> service.ageing(rc, p.date("asOf"), p.integer("customerId")));
  }

  private static List<EntityEndpoints.PrintJob> jobs(List<CustomerStatementService.Printable> printables) {
    return printables.stream().map(p -> new EntityEndpoints.PrintJob(p.language(), p.page())).toList();
  }

  /** Several statements' file name: "Relevés de compte" and the day, in the caller's language. */
  private String title(RequestContext rc) {
    return messages.label(rc.language(), "statements", "report.salesCustomerStatement.print.many");
  }

  private static LocalDate date(JsonNode body, String field) {
    JsonNode v = body.get(field);
    if (v == null || v.isNull()) {
      return null;
    }
    try {
      if (v.isTextual()) {
        return LocalDate.parse(v.asText());
      }
    } catch (DateTimeParseException e) {
      // below
    }
    throw ValidationFailedException.field(field, "INVALID_VALUE", "a date like 2026-11-30");
  }

  private static int offset(JsonNode body) {
    JsonNode v = body.get("offset");
    if (v == null || v.isNull()) {
      return 0;
    }
    if (!v.isIntegralNumber() || !v.canConvertToInt() || v.asInt() < 0) {
      throw ValidationFailedException.field("offset", "INVALID_VALUE", "a whole number, 0 or more");
    }
    return v.asInt();
  }
}
