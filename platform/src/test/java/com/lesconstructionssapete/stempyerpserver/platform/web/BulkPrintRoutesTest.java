package com.lesconstructionssapete.stempyerpserver.platform.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ServiceUnavailableException;
import com.lesconstructionssapete.stempyerpserver.platform.events.EventBus;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfPages;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfRenderer;
import com.lesconstructionssapete.stempyerpserver.platform.query.QueryLimits;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.FakeDataSource;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestPart;
import com.lesconstructionssapete.stempyerpserver.platform.testsupport.TestPdfs;

/**
 * POST {path}/pdf/bulk (docs/ARCHITECTURE.md §29.8) over real HTTP, with a
 * document print that refuses some ids and a renderer that makes a real PDF
 * per document: id n is one page {@code 100 * n} points wide (two for an odd
 * id), so the merged file shows which documents it holds, in what order.
 *
 * Ids: 2 is gone (404), 4 refused by its rules (409), both left out; 5 makes
 * the renderer fail (503) and 6 the print (a bug), each failing the whole
 * print.
 */
class BulkPrintRoutesTest {

  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();
  private static final Messages MESSAGES = Messages.load(BulkPrintRoutesTest.class.getClassLoader(),
      List.of("metatest"));
  private static final Pattern MARK = Pattern.compile("PART-(\\d+)-PART");

  private final HttpClient http = HttpClient.newHttpClient();
  /** The languages the documents were printed in, in order. */
  private final List<String> printed = new ArrayList<>();
  private WebServer server;

  private final DocumentPrint print = (rc, id, c) -> {
    if (id == 2) {
      throw new ResourceNotFoundException("NOT_FOUND", "part 2 not found");
    }
    if (id == 4) {
      throw new ConflictException("NOT_PRINTABLE", "part 4 can't be printed");
    }
    if (id == 6) {
      throw new IllegalStateException("boom");
    }
    printed.add(id + ":" + c.language().code());
    return new DocumentPrint.Printed("Pièce P-" + id, new PdfPages.Page(c.language(), "PART-" + id + "-PART", null,
        List.of(), null, null, false, "<p>x</p>", null));
  };

  private final PdfRenderer renderer = doc -> {
    Matcher m = MARK.matcher(doc.html());
    if (!m.find()) {
      throw new AssertionError("no mark in the page");
    }
    int id = Integer.parseInt(m.group(1));
    if (id == 5) {
      throw new ServiceUnavailableException(PdfRenderer.UNAVAILABLE, "down");
    }
    return TestPdfs.pdf(id % 2 == 1 ? 2 : 1, 100f * id);
  };

  @BeforeEach
  void start() {
    PermissionRegistry registry = new PermissionRegistry().declare(AuditLog.READ_PERMISSION, "See histories")
        .declareEntity("inv.part", "parts");
    var checker = new PermissionChecker(registry);
    var catalog = new ResourceCatalog();
    var eventBus = new EventBus();
    eventBus.freeze();
    var endpoints = new EntityEndpoints(new UnitOfWorkFactory(new FakeDataSource(List.of())),
        QueryLimits.defaults(), checker, eventBus, Clock.fixed(Instant.parse("2026-12-05T15:00:00Z"), ZoneOffset.UTC),
        new AuditLog(JSON), Optional::empty, catalog, MESSAGES);
    endpoints.usePdf(renderer, new PdfPages(MESSAGES), Optional::empty);
    server = new WebServer(new WebServerConfig("127.0.0.1", 0),
        new ExceptionMapper(new ErrorTranslator(), MESSAGES), new DevAuthFilter()::handle);
    server.start(routes -> {
      catalog.enterModule("inventory");
      endpoints.register(routes, "/parts", TestPart.DEF, "inv.part");
      endpoints.print(routes, "/parts", TestPart.DEF, "inv.part.read", print);
      catalog.freeze();
      new MetaRoutes(catalog, checker, MESSAGES).register(routes);
    });
  }

  @AfterEach
  void stop() {
    if (server != null) {
      server.stop();
    }
  }

  private HttpResponse<byte[]> send(String method, String path, String permissions, String body) throws Exception {
    HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + path))
        .headers(DevAuthFilter.USER_HEADER, "7", DevAuthFilter.COMPANY_HEADER, "42",
            DevAuthFilter.PERMISSIONS_HEADER, permissions, "Content-Type", "application/json");
    b.method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    return http.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
  }

  private HttpResponse<byte[]> bulk(String body) throws Exception {
    return send("POST", "/parts/pdf/bulk", "inv.part.read", body);
  }

  private static String text(HttpResponse<byte[]> r) {
    return new String(r.body(), StandardCharsets.UTF_8);
  }

  private static String header(HttpResponse<byte[]> r, String name) {
    return r.headers().firstValue(name).orElse(null);
  }

  @Test
  void theDocumentsArePrintedInTheOrderSentEachWithItsPagesInOnePdf() throws Exception {
    HttpResponse<byte[]> r = bulk("{\"ids\": [3, 2, 1, 4, 3]}");

    assertEquals(200, r.statusCode(), text(r));
    assertEquals("application/pdf", header(r, "Content-Type"));
    // 3 (two pages), then 1 (two pages); 2 and 4 left out and named; the repeated 3 printed once
    assertEquals(List.of(300f, 300f, 100f, 100f), TestPdfs.widths(r.body()));
    assertEquals("2:NOT_FOUND, 4:NOT_PRINTABLE", header(r, EntityEndpoints.SKIPPED_HEADER));
    assertEquals(List.of("3:fr", "1:fr"), printed);
    // several documents: the resource's name and the day, inline unless ?download=true
    assertTrue(header(r, "Content-Disposition").startsWith("inline; filename=\"Pi"), header(r, "Content-Disposition"));
    assertTrue(header(r, "Content-Disposition").contains("2026-12-05.pdf"), header(r, "Content-Disposition"));
  }

  @Test
  void oneDocumentKeepsItsOwnNameAndALanguageCanBeAsked() throws Exception {
    HttpResponse<byte[]> r = send("POST", "/parts/pdf/bulk?download=true", "inv.part.read",
        "{\"ids\": [2, 1], \"language\": \"en\"}");

    assertEquals(200, r.statusCode(), text(r));
    assertEquals(List.of(100f, 100f), TestPdfs.widths(r.body()));
    assertTrue(header(r, "Content-Disposition").startsWith("attachment; filename=\"Pi"), header(r,
        "Content-Disposition"));
    assertTrue(header(r, "Content-Disposition").contains("P-1.pdf"), header(r, "Content-Disposition"));
    assertEquals(List.of("1:en"), printed);
    assertEquals("2:NOT_FOUND", header(r, EntityEndpoints.SKIPPED_HEADER));
  }

  @Test
  void nothingLeftToPrintIs404AndSaysWhy() throws Exception {
    HttpResponse<byte[]> r = bulk("{\"ids\": [2, 4]}");

    assertEquals(404, r.statusCode(), text(r));
    assertEquals("NOTHING_TO_PRINT", JSON.readTree(r.body()).get("code").asText());
    assertEquals("2:NOT_FOUND, 4:NOT_PRINTABLE", header(r, EntityEndpoints.SKIPPED_HEADER));
  }

  @Test
  void aRendererOutageOrABugFailsTheWholePrint() throws Exception {
    HttpResponse<byte[]> down = bulk("{\"ids\": [1, 5]}");
    assertEquals(503, down.statusCode(), text(down));
    assertEquals("PDF_UNAVAILABLE", JSON.readTree(down.body()).get("code").asText());

    HttpResponse<byte[]> bug = bulk("{\"ids\": [1, 6]}");
    assertEquals(500, bug.statusCode(), text(bug));
    assertFalse(text(bug).contains("boom"));
  }

  @Test
  void theRequestIsCheckedBeforeAnythingIsPrinted() throws Exception {
    assertEquals(403, send("POST", "/parts/pdf/bulk", "inv.part.update", "{\"ids\": [1]}").statusCode());
    assertEquals(400, bulk("[1]").statusCode());
    assertEquals(422, bulk("{\"ids\": []}").statusCode());
    assertEquals(422, bulk("{\"ids\": [1], \"language\": \"de\"}").statusCode());
    assertEquals(422, bulk("{\"ids\": [1], \"language\": 3}").statusCode());
    StringBuilder tooMany = new StringBuilder("{\"ids\": [1");
    for (int i = 2; i <= EntityEndpoints.MAX_PRINT_IDS + 1; i++) {
      tooMany.append(',').append(i);
    }
    HttpResponse<byte[]> r = bulk(tooMany.append("]}").toString());
    assertEquals(422, r.statusCode());
    assertTrue(text(r).contains("TOO_MANY_IDS"), text(r));
    assertEquals(List.of(), printed);
  }

  @Test
  void metaSaysWhereAndHowManyAtOnce() throws Exception {
    JsonNode meta = JSON.readTree(send("GET", MetaRoutes.PATH, "inv.part.read", null).body());
    JsonNode part = null;
    for (JsonNode r : meta.get("resources")) {
      if (r.get("key").asText().equals("part")) {
        part = r;
      }
    }
    assertEquals("/parts/pdf/bulk", part.get("printBulk").get("path").asText());
    assertEquals(EntityEndpoints.MAX_PRINT_IDS, part.get("printBulk").get("max").asInt());
  }
}
