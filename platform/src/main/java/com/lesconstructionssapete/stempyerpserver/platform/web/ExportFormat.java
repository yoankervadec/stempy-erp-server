package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.util.Set;
import java.util.stream.Collectors;

import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;

/** The file formats a list or a report exports to (?format=..., docs/ARCHITECTURE.md §23.15 B6, §29). */
enum ExportFormat {
  CSV("csv", "text/csv; charset=utf-8"),
  XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"),
  PDF("pdf", "application/pdf");

  /** What a report exports to. */
  static final Set<ExportFormat> REPORT = Set.of(CSV, XLSX, PDF);
  /** What a list exports to. */
  static final Set<ExportFormat> LIST = Set.of(CSV, XLSX, PDF);

  final String extension;
  final String contentType;

  ExportFormat(String extension, String contentType) {
    this.extension = extension;
    this.contentType = contentType;
  }

  /** From the {@code format} query parameter; null when it is none of them. */
  static ExportFormat parse(String format) {
    for (ExportFormat f : values()) {
      if (f.extension.equalsIgnoreCase(format == null ? "" : format.strip())) {
        return f;
      }
    }
    return null;
  }

  /** As parse(...), one of {@code allowed}, or 422 INVALID_VALUE on "format". */
  static ExportFormat require(String format, Set<ExportFormat> allowed) {
    ExportFormat f = parse(format);
    if (f == null || !allowed.contains(f)) {
      throw ValidationFailedException.field("format", "INVALID_VALUE", "must be one of " + names(allowed));
    }
    return f;
  }

  /** The allowed formats' names, in declaration order: "csv, xlsx, pdf". */
  static String names(Set<ExportFormat> allowed) {
    return java.util.Arrays.stream(values()).filter(allowed::contains).map(f -> f.extension)
        .collect(Collectors.joining(", "));
  }
}
