package com.lesconstructionssapete.stempyerpserver.platform.pdf;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.lesconstructionssapete.stempyerpserver.platform.error.ServiceUnavailableException;

/**
 * Renders through Gotenberg's Chromium route (POST
 * {url}/forms/chromium/convert/html, multipart: index.html and its files),
 * docs/ARCHITECTURE.md §29. The page sets its own size and margins in CSS
 * ({@code @page}), so the request only asks Chromium to honour them.
 *
 * At most {@code maxConcurrent} renders are in flight from this instance; a
 * render waits for a slot within the same timeout as the call itself. Down,
 * busy, slow or refusing: 503 PDF_UNAVAILABLE, logged with Gotenberg's
 * answer. Nothing about the page is logged.
 */
public final class GotenbergRenderer implements PdfRenderer {

  private static final Logger LOG = LoggerFactory.getLogger(GotenbergRenderer.class);
  private static final String ROUTE = "/forms/chromium/convert/html";

  private final URI endpoint;
  private final Duration timeout;
  private final Semaphore slots;
  private final HttpClient http;

  public GotenbergRenderer(PdfSettings settings) {
    this.endpoint = URI.create(settings.url() + ROUTE);
    this.timeout = settings.timeout();
    this.slots = new Semaphore(settings.maxConcurrent(), true);
    this.http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(5))
        .followRedirects(HttpClient.Redirect.NEVER)
        .build();
  }

  @Override
  public byte[] render(PdfDocument document) {
    long started = System.nanoTime();
    try {
      if (!slots.tryAcquire(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
        LOG.warn("PDF renderer busy: no free slot within {}", timeout);
        throw unavailable("The PDF renderer is busy", null);
      }
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw unavailable("Interrupted while waiting for the PDF renderer", e);
    }
    try {
      Duration left = timeout.minusNanos(System.nanoTime() - started);
      if (left.isNegative() || left.isZero()) {
        throw unavailable("The PDF renderer is busy", null);
      }
      String boundary = "stempy-" + UUID.randomUUID();
      HttpRequest request = HttpRequest.newBuilder(endpoint)
          .timeout(left)
          .header("Content-Type", "multipart/form-data; boundary=" + boundary)
          .POST(HttpRequest.BodyPublishers.ofByteArray(multipart(boundary, document)))
          .build();
      HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
      byte[] body = response.body();
      if (response.statusCode() != 200 || !isPdf(body)) {
        LOG.warn("PDF renderer answered {}: {}", response.statusCode(), excerpt(body));
        throw unavailable("The PDF renderer refused the page (" + response.statusCode() + ")", null);
      }
      LOG.debug("PDF rendered in {} ms, {} bytes", (System.nanoTime() - started) / 1_000_000, body.length);
      return body;
    } catch (IOException e) {
      LOG.warn("PDF renderer unreachable at {}: {}", endpoint, e.toString());
      throw unavailable("The PDF renderer can't be reached", e);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw unavailable("Interrupted while rendering a PDF", e);
    } finally {
      slots.release();
    }
  }

  /** The form Gotenberg reads: the page and its files, then the options. */
  static byte[] multipart(String boundary, PdfDocument document) {
    Map<String, byte[]> files = new LinkedHashMap<>();
    files.put("index.html", document.html().getBytes(StandardCharsets.UTF_8));
    files.putAll(document.files());
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    for (Map.Entry<String, byte[]> f : files.entrySet()) {
      write(out, "--" + boundary + "\r\n"
          + "Content-Disposition: form-data; name=\"files\"; filename=\"" + f.getKey() + "\"\r\n"
          + "Content-Type: application/octet-stream\r\n\r\n");
      out.writeBytes(f.getValue());
      write(out, "\r\n");
    }
    for (Map.Entry<String, String> field : Map.of("preferCssPageSize", "true", "printBackground", "true")
        .entrySet()) {
      write(out, "--" + boundary + "\r\n"
          + "Content-Disposition: form-data; name=\"" + field.getKey() + "\"\r\n\r\n" + field.getValue() + "\r\n");
    }
    write(out, "--" + boundary + "--\r\n");
    return out.toByteArray();
  }

  private static void write(ByteArrayOutputStream out, String text) {
    out.writeBytes(text.getBytes(StandardCharsets.UTF_8));
  }

  private static boolean isPdf(byte[] body) {
    return body != null && body.length > 4 && body[0] == '%' && body[1] == 'P' && body[2] == 'D' && body[3] == 'F';
  }

  private static String excerpt(byte[] body) {
    if (body == null) {
      return "";
    }
    String text = new String(body, 0, Math.min(body.length, 300), StandardCharsets.UTF_8);
    return text.replaceAll("\\s+", " ");
  }

  private static ServiceUnavailableException unavailable(String message, Throwable cause) {
    return new ServiceUnavailableException(UNAVAILABLE, message, cause);
  }
}
