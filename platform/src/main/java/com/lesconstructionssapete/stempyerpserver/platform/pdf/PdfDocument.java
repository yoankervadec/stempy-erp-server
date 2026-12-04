package com.lesconstructionssapete.stempyerpserver.platform.pdf;

import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * One page to render: its HTML and every file it uses (fonts, a logo), by the
 * name the HTML gives them ({@code src: url('NotoSans-Regular.ttf')}). The
 * renderer sends them all together; Chromium loads nothing else.
 */
public record PdfDocument(String html, Map<String, byte[]> files) {

  private static final Pattern FILE_NAME = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,99}");

  public PdfDocument {
    Objects.requireNonNull(html, "html");
    files = Map.copyOf(files);
    for (String name : files.keySet()) {
      if (!FILE_NAME.matcher(name).matches() || name.equals("index.html")) {
        throw new IllegalArgumentException("Invalid PDF file name: " + name);
      }
    }
  }
}
