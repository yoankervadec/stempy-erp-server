package com.lesconstructionssapete.stempyerpserver.shared;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CodingErrorAction;

/**
 * The bytes an ESC/POS receipt printer takes (docs/ARCHITECTURE.md §33.14),
 * pure: the server writes the whole job, the client only hands it to the
 * printer. Written for Epson's command set (TM-T88V and the printers that
 * follow it), in the printer's standard font, 12 by 24 dots.
 *
 * <ul>
 * <li>{@link #start()} resets the printer and picks code page 16, Windows-1252,
 * which holds French: a character it lacks prints as "?".</li>
 * <li>Text never carries a command: a control character in it (a product's
 * name, a store's footer) prints as a space.</li>
 * <li>A line ends with a line feed; bold and double size are switched only
 * when they change, and back off before the cut.</li>
 * </ul>
 */
public final class EscPos {

  /** The dots one character of the standard font takes across: the paper's dots are its columns times this. */
  public static final int DOTS_PER_COLUMN = 12;

  private static final byte ESC = 0x1B, GS = 0x1D, LF = 0x0A;
  private static final int CODE_PAGE_WPC1252 = 16;
  private static final Charset CHARSET = Charset.forName("windows-1252");
  /** CODE128: the start (11 modules), the check character (11), the stop (13). */
  private static final int CODE128_FRAME_MODULES = 35, CODE128_CHAR_MODULES = 11;
  /** The quiet zone a scanner needs on each side of a barcode, in modules. */
  private static final int QUIET_MODULES = 10;
  private static final int BARCODE_HEIGHT_DOTS = 80;

  private final ByteArrayOutputStream out = new ByteArrayOutputStream();
  private final CharsetEncoder encoder = CHARSET.newEncoder().onMalformedInput(CodingErrorAction.REPLACE)
      .onUnmappableCharacter(CodingErrorAction.REPLACE).replaceWith(new byte[] { '?' });
  private boolean bold;
  private boolean large;

  private EscPos() {
  }

  /** A new job: the printer reset (ESC @), then code page 16 (ESC t). */
  public static EscPos start() {
    EscPos p = new EscPos();
    p.write(ESC, '@');
    p.write(ESC, 't', CODE_PAGE_WPC1252);
    return p;
  }

  /** One printed line: bold, and at double width and height when large. */
  public EscPos line(String text, boolean bold, boolean large) {
    if (bold != this.bold) {
      write(ESC, 'E', bold ? 1 : 0);
      this.bold = bold;
    }
    if (large != this.large) {
      write(GS, '!', large ? 0x11 : 0x00);
      this.large = large;
    }
    out.writeBytes(encode(text));
    out.write(LF);
    return this;
  }

  /**
   * A CODE128 barcode, centred, its text printed below it. Its bars are as
   * wide as {@code dots} lets them, 2 or 3 dots a module.
   *
   * @param data printable ASCII only (a receipt number)
   */
  public EscPos barcode128(String data, int dots) {
    if (data.isEmpty() || !data.chars().allMatch(c -> c >= 0x20 && c <= 0x7E)) {
      throw new IllegalArgumentException("CODE128 takes printable ASCII: '" + data + "'");
    }
    // code set B; a "{" is written twice, as the printer reads "{" as the start of a code set switch
    String escaped = data.replace("{", "{{");
    int modules = CODE128_FRAME_MODULES + CODE128_CHAR_MODULES * data.length() + 2 * QUIET_MODULES;
    int width = Math.max(2, Math.min(3, dots / modules));
    byte[] payload = ("{B" + escaped).getBytes(CHARSET);
    if (payload.length > 255) {
      throw new IllegalArgumentException("CODE128 data too long: " + data.length() + " characters");
    }
    write(ESC, 'a', 1); // centred
    write(GS, 'H', 2); // its text below
    write(GS, 'f', 0); // in font A
    write(GS, 'h', BARCODE_HEIGHT_DOTS);
    write(GS, 'w', width);
    write(GS, 'k', 73, payload.length);
    out.writeBytes(payload);
    write(ESC, 'a', 0);
    return this;
  }

  /** Opens a cash drawer wired to the printer: a 50 ms pulse on its pin 2 (ESC p). */
  public EscPos kickDrawer() {
    write(ESC, 'p', 0, 25, 250);
    return this;
  }

  /** Bold and size back off, the paper fed past the cutter and partly cut (GS V 66). */
  public EscPos cut() {
    if (bold) {
      write(ESC, 'E', 0);
      bold = false;
    }
    if (large) {
      write(GS, '!', 0);
      large = false;
    }
    write(GS, 'V', 66, 0);
    return this;
  }

  public byte[] bytes() {
    return out.toByteArray();
  }

  /** The text in Windows-1252, every control character a space. */
  private byte[] encode(String text) {
    StringBuilder clean = new StringBuilder(text.length());
    text.codePoints().forEach(c -> clean.appendCodePoint(Character.isISOControl(c) ? ' ' : c));
    try {
      ByteBuffer b = encoder.reset().encode(CharBuffer.wrap(clean));
      byte[] bytes = new byte[b.remaining()];
      b.get(bytes);
      return bytes;
    } catch (CharacterCodingException e) {
      throw new IllegalStateException(e); // REPLACE never throws
    }
  }

  private void write(int... bytes) {
    for (int b : bytes) {
      out.write(b);
    }
  }
}
