package com.lesconstructionssapete.stempyerpserver.platform.web;

import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;

/** The file formats a list or a report exports to (?format=..., docs/ARCHITECTURE.md §23.15 B6, §29). */
enum ExportFormat {
  CSV("csv", "text/csv; charset=utf-8"),
  XLSX("xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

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

  /** As parse(...), or 422 INVALID_VALUE on "format". */
  static ExportFormat require(String format) {
    ExportFormat f = parse(format);
    if (f == null) {
      throw ValidationFailedException.field("format", "INVALID_VALUE", "must be csv or xlsx");
    }
    return f;
  }
}
