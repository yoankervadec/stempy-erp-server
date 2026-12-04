package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;

import io.javalin.http.Context;

/** An exported file, ready to send. */
record ExportFile(String fileName, String contentType, byte[] bytes) {

  /** "{title} {date}.{extension}", without the characters file systems refuse. */
  static String name(String title, LocalDate date, ExportFormat format) {
    return title.replaceAll("[\\\\/:*?\"<>|]", " ").strip() + " " + date + "." + format.extension;
  }

  /** attachment, with an ASCII name for old clients and the real one (RFC 6266 / 5987). */
  String contentDisposition() {
    String ascii = fileName.replaceAll("[^A-Za-z0-9 ._-]", "_");
    String encoded = URLEncoder.encode(fileName, StandardCharsets.UTF_8).replace("+", "%20");
    return "attachment; filename=\"" + ascii + "\"; filename*=UTF-8''" + encoded;
  }

  void send(Context ctx) {
    ctx.header("Content-Disposition", contentDisposition());
    ctx.contentType(contentType);
    ctx.result(bytes);
  }
}
