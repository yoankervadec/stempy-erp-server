package com.lesconstructionssapete.stempyerpserver.modules.devices;

import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import com.lesconstructionssapete.stempyerpserver.shared.EscPos;

/**
 * The receipt printer's test page (docs/ARCHITECTURE.md §36.2), pure: what
 * setting up a till needs to see on paper. A ruler exactly as wide as the
 * columns (it wraps when the paper width is wrong), the accents in the
 * printer's code page, bold and double size, a barcode, and the cash drawer
 * kicked when one is wired to the printer.
 */
final class WorkstationTestPage {

  /** Without a paper width the layout falls back to 48 columns, as receipts do. */
  static final int DEFAULT_COLUMNS = 48;
  static final String BARCODE = "TEST-0123456789";
  static final String ACCENTS = "àâäçéèêëîïôöùûüÿ ÀÂÇÉÈÊÔ «» $";

  private WorkstationTestPage() {
  }

  /**
   * @param printer where the bytes go; null: none set, the page is only a preview
   * @param plain   the page as text, for a preview on screen
   * @param escpos  the bytes to send to the printer, base64
   */
  record Page(DevicesApi.ReceiptPrinter printer, int columns, String plain, String escpos) {
  }

  private record Line(String text, boolean bold, boolean large) {
  }

  /**
   * @param labels "testPrint.{key}" texts in the caller's language, with their
   *               {params} filled
   */
  static Page of(String workstationCode, Integer receiptColumns, DevicesApi.ReceiptPrinter printer,
      boolean drawerWired, BiFunction<String, Map<String, ?>, String> labels) {
    int columns = receiptColumns != null ? receiptColumns : DEFAULT_COLUMNS;
    List<Line> lines = new ArrayList<>();
    String title = labels.apply("title", Map.of());
    lines.add(new Line(" ".repeat(Math.max(0, (columns / 2 - title.length()) / 2)) + title, true, true));
    add(lines, labels.apply("workstation", Map.of("code", workstationCode)), columns);
    add(lines, printer == null ? labels.apply("noPrinter", Map.of())
        : printer.queue() != null ? labels.apply("queue", Map.of("queue", printer.queue()))
            : labels.apply("address", Map.of("address", printer.address())), columns);
    add(lines, receiptColumns == null ? labels.apply("noWidth", Map.of("columns", columns))
        : labels.apply("width", Map.of("columns", columns, "dots", columns * EscPos.DOTS_PER_COLUMN)), columns);
    lines.add(new Line("-".repeat(columns), false, false));
    add(lines, labels.apply("ruler", Map.of()), columns);
    lines.add(new Line(ruler(columns), false, false));
    lines.add(new Line("-".repeat(columns), false, false));
    add(lines, ACCENTS, columns);
    lines.add(new Line(labels.apply("bold", Map.of()), true, false));
    lines.add(new Line(labels.apply("large", Map.of()), false, true));
    add(lines, labels.apply(drawerWired ? "drawer" : "noDrawer", Map.of()), columns);

    EscPos job = EscPos.start();
    if (drawerWired) {
      job.kickDrawer();
    }
    StringBuilder plain = new StringBuilder();
    for (Line l : lines) {
      job.line(l.text(), l.bold(), l.large());
      plain.append(l.large() ? spaced(l.text()) : l.text()).append('\n');
    }
    job.barcode128(BARCODE, columns * EscPos.DOTS_PER_COLUMN).cut();
    String shown = "*" + BARCODE + "*";
    plain.append(" ".repeat(Math.max(0, (columns - shown.length()) / 2))).append(shown);
    return new Page(printer, columns, plain.toString(), Base64.getEncoder().encodeToString(job.bytes()));
  }

  /** "1234567890123..." exactly as wide as the columns. */
  static String ruler(int columns) {
    StringBuilder r = new StringBuilder(columns);
    for (int i = 1; i <= columns; i++) {
      r.append(i % 10);
    }
    return r.toString();
  }

  /** Cut to the columns, as many lines as it takes. */
  private static void add(List<Line> lines, String text, int columns) {
    for (int i = 0; i < text.length(); i += columns) {
      lines.add(new Line(text.substring(i, Math.min(text.length(), i + columns)), false, false));
    }
  }

  /** A double-width line as the paper shows it: each character two columns wide. */
  private static String spaced(String text) {
    StringBuilder s = new StringBuilder();
    text.chars().forEach(c -> s.append((char) c).append(' '));
    return s.toString().stripTrailing();
  }
}
