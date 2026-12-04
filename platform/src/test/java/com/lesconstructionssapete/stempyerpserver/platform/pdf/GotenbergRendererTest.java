package com.lesconstructionssapete.stempyerpserver.platform.pdf;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.platform.error.ServiceUnavailableException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Messages;
import com.sun.net.httpserver.HttpServer;

/**
 * GotenbergRenderer against a fake Gotenberg (the JDK's HttpServer: what is
 * sent, refusals, timeouts, the concurrency cap), then one real render against
 * the dev container (./dev deps up), skipped when it isn't running unless
 * -Dtests.requirePdf=true (or STEMPY_REQUIRE_PDF=true).
 */
class GotenbergRendererTest {

  private HttpServer fake;

  @AfterEach
  void stopFake() {
    if (fake != null) {
      fake.stop(0);
    }
  }

  /** A fake Gotenberg answering every render with {@code status} and {@code body}, after {@code delayMs}. */
  private PdfSettings fake(int status, String body, long delayMs, int maxConcurrent, Duration timeout,
      AtomicReference<String> received, AtomicInteger inFlightMax) throws IOException {
    fake = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    fake.setExecutor(Executors.newFixedThreadPool(8));
    AtomicInteger inFlight = new AtomicInteger();
    fake.createContext("/forms/chromium/convert/html", exchange -> {
      int now = inFlight.incrementAndGet();
      inFlightMax.accumulateAndGet(now, Math::max);
      try {
        received.set(exchange.getRequestHeaders().getFirst("Content-Type") + "\n"
            + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1));
        Thread.sleep(delayMs);
        byte[] out = body.getBytes(StandardCharsets.ISO_8859_1);
        exchange.sendResponseHeaders(status, out.length);
        exchange.getResponseBody().write(out);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      } finally {
        inFlight.decrementAndGet();
        exchange.close();
      }
    });
    fake.start();
    return new PdfSettings(URI.create("http://127.0.0.1:" + fake.getAddress().getPort()), timeout, maxConcurrent);
  }

  private static PdfDocument doc() {
    return new PdfDocument("<p>Bonjour é</p>", Map.of("logo.png", new byte[] { 'P', 'N', 'G' }));
  }

  @Test
  void itSendsThePageItsFilesAndTheOptionsAndReturnsThePdf() throws Exception {
    AtomicReference<String> received = new AtomicReference<>();
    PdfSettings s = fake(200, "%PDF-1.7 fake", 0, 2, Duration.ofSeconds(5), received, new AtomicInteger());

    byte[] pdf = new GotenbergRenderer(s).render(doc());

    assertEquals("%PDF-1.7 fake", new String(pdf, StandardCharsets.ISO_8859_1));
    String request = received.get();
    assertTrue(request.startsWith("multipart/form-data; boundary=stempy-"), request);
    assertTrue(request.contains("name=\"files\"; filename=\"index.html\""), request);
    assertTrue(request.contains("<p>Bonjour Ã©</p>"), request); // UTF-8 bytes of é
    assertTrue(request.contains("name=\"files\"; filename=\"logo.png\""), request);
    assertTrue(request.contains("name=\"preferCssPageSize\"\r\n\r\ntrue"), request);
  }

  @Test
  void aRefusalOrSomethingElseThanAPdfIs503() throws Exception {
    PdfSettings refused = fake(400, "Bad Request: invalid form", 0, 2, Duration.ofSeconds(5), new AtomicReference<>(),
        new AtomicInteger());
    ServiceUnavailableException e = assertThrows(ServiceUnavailableException.class,
        () -> new GotenbergRenderer(refused).render(doc()));
    assertEquals("PDF_UNAVAILABLE", e.code());
    stopFake();

    PdfSettings garbage = fake(200, "<html>oops</html>", 0, 2, Duration.ofSeconds(5), new AtomicReference<>(),
        new AtomicInteger());
    assertThrows(ServiceUnavailableException.class, () -> new GotenbergRenderer(garbage).render(doc()));
  }

  @Test
  void aSlowRendererIs503AfterTheTimeout() throws Exception {
    PdfSettings slow = fake(200, "%PDF-late", 2_000, 2, Duration.ofMillis(300), new AtomicReference<>(),
        new AtomicInteger());
    long started = System.nanoTime();
    assertThrows(ServiceUnavailableException.class, () -> new GotenbergRenderer(slow).render(doc()));
    assertTrue(System.nanoTime() - started < 1_500_000_000L, "gave up after the timeout");
  }

  @Test
  void atMostMaxConcurrentRendersAreInFlight() throws Exception {
    AtomicInteger inFlightMax = new AtomicInteger();
    PdfSettings s = fake(200, "%PDF-ok", 200, 2, Duration.ofSeconds(10), new AtomicReference<>(), inFlightMax);
    GotenbergRenderer renderer = new GotenbergRenderer(s);
    ExecutorService pool = Executors.newFixedThreadPool(6);
    CountDownLatch go = new CountDownLatch(1);
    try {
      List<Future<byte[]>> renders = new java.util.ArrayList<>();
      for (int i = 0; i < 6; i++) {
        renders.add(pool.submit(() -> {
          go.await();
          return renderer.render(doc());
        }));
      }
      go.countDown();
      for (Future<byte[]> f : renders) {
        assertEquals("%PDF-ok", new String(f.get(10, TimeUnit.SECONDS), StandardCharsets.ISO_8859_1));
      }
    } finally {
      pool.shutdownNow();
    }
    assertEquals(2, inFlightMax.get());
  }

  @Test
  void anUnreachableRendererIs503() throws Exception {
    int port;
    try (ServerSocket s = new ServerSocket(0)) {
      port = s.getLocalPort(); // free once closed: nothing listens there
    }
    var settings = new PdfSettings(URI.create("http://127.0.0.1:" + port), Duration.ofSeconds(5), 1);
    assertThrows(ServiceUnavailableException.class, () -> new GotenbergRenderer(settings).render(doc()));
    assertThrows(ServiceUnavailableException.class, () -> PdfRenderer.unconfigured().render(doc()));
  }

  @Test
  void settingsAreChecked() {
    assertThrows(IllegalArgumentException.class,
        () -> new PdfSettings(URI.create("ftp://x"), Duration.ofSeconds(1), 1));
    assertThrows(IllegalArgumentException.class,
        () -> new PdfSettings(URI.create("http://x"), Duration.ZERO, 1));
    assertThrows(IllegalArgumentException.class,
        () -> new PdfSettings(URI.create("http://x"), Duration.ofSeconds(1), 0));
  }

  // ---- the real Gotenberg ----

  @Test
  void theDevGotenbergRendersASharedPageWithItsFonts() throws Exception {
    String url = System.getenv().getOrDefault("PDF_URL", PdfSettings.DEFAULT_URL);
    assumeGotenberg(url);
    var pages = new PdfPages(Messages.load(GotenbergRendererTest.class.getClassLoader(), List.of("platform")));
    StringBuilder rows = new StringBuilder("<table><thead><tr><th>N°</th><th class=num>Montant</th></tr></thead><tbody>");
    for (int i = 0; i < 120; i++) {
      rows.append("<tr><td>Ligne ").append(i).append(" é à ç</td><td class=num>1 234,50 $</td></tr>");
    }
    rows.append("<tr class=total><td>Total</td><td class=num>148 140,00 $</td></tr></tbody></table>");
    PdfDocument doc = pages.document(new PdfPages.Page(Language.FR, "Essai de rendu", "Les Constructions Sapete inc.",
        List.of(new PdfPages.Detail("Du", "1 janvier 2026")), "Essai · janvier 2026", "Sapete · imprimé par test",
        false, rows.toString(), null));

    byte[] pdf = new GotenbergRenderer(new PdfSettings(URI.create(url), Duration.ofSeconds(30), 2)).render(doc);

    String text = new String(pdf, StandardCharsets.ISO_8859_1);
    assertTrue(text.startsWith("%PDF-"), text.substring(0, Math.min(20, text.length())));
    assertTrue(text.contains("NotoSans-Regular") && text.contains("NotoSans-Bold"), "the embedded fonts");
    assertTrue(text.contains("/FontFile2"), "embedded as TrueType, not Type 3");
    int pagesCount = text.split("/Type\\s*/Page[^s]", -1).length - 1;
    assertTrue(pagesCount >= 3, "120 rows run over several pages: " + pagesCount);
  }

  private static void assumeGotenberg(String url) {
    boolean up;
    try {
      HttpResponse<Void> r = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()
          .send(HttpRequest.newBuilder(URI.create(url + "/health")).timeout(Duration.ofSeconds(3)).build(),
              HttpResponse.BodyHandlers.discarding());
      up = r.statusCode() == 200;
    } catch (IOException | InterruptedException e) {
      up = false;
    }
    boolean required = Boolean.getBoolean("tests.requirePdf") || Boolean.parseBoolean(System.getenv("STEMPY_REQUIRE_PDF"));
    if (!up && required) {
      throw new IllegalStateException("Gotenberg is required (tests.requirePdf) but not reachable at " + url);
    }
    assumeTrue(up, "Gotenberg not reachable at " + url + " (./dev deps up)");
  }
}
