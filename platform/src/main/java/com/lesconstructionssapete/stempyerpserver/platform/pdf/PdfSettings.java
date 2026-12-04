package com.lesconstructionssapete.stempyerpserver.platform.pdf;

import java.net.URI;
import java.time.Duration;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.platform.config.Settings;

/**
 * Where PDFs are rendered (docs/ARCHITECTURE.md §29): Gotenberg's base URL,
 * how long one render may take (waiting for a free slot included), and how
 * many renders this instance sends at once.
 *
 * <ul>
 * <li>{@code PDF_URL}: like DATABASE_HOST, set per deployment (default
 * http://127.0.0.1:3000, the dev container; deploy/compose.yaml:
 * http://gotenberg:3000).</li>
 * <li>{@code pdf.timeout} (PT30S), {@code pdf.maxConcurrent} (2) in
 * application.properties.</li>
 * </ul>
 */
public record PdfSettings(URI url, Duration timeout, int maxConcurrent) {

  public static final String DEFAULT_URL = "http://127.0.0.1:3000";

  public PdfSettings {
    Objects.requireNonNull(url, "url");
    Objects.requireNonNull(timeout, "timeout");
    String scheme = url.getScheme();
    if (!"http".equals(scheme) && !"https".equals(scheme) || url.getHost() == null) {
      throw new IllegalArgumentException("PDF_URL must be an http(s) URL such as " + DEFAULT_URL + ", was " + url);
    }
    if (timeout.isNegative() || timeout.isZero()) {
      throw new IllegalArgumentException("pdf.timeout must be positive, was " + timeout);
    }
    if (maxConcurrent < 1) {
      throw new IllegalArgumentException("pdf.maxConcurrent must be at least 1, was " + maxConcurrent);
    }
  }

  public static PdfSettings from(Settings s) {
    String url = s.get("PDF_URL", DEFAULT_URL).strip();
    return new PdfSettings(URI.create(url.endsWith("/") ? url.substring(0, url.length() - 1) : url),
        s.getDuration("pdf.timeout", Duration.ofSeconds(30)), s.getInt("pdf.maxConcurrent", 2));
  }
}
