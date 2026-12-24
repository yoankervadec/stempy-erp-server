package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.util.Arrays;

import com.lesconstructionssapete.stempyerpserver.platform.config.Settings;

/** How cards are taken at the tills, the pos.cardTerminal setting (docs/ARCHITECTURE.md §33.5). */
public enum CardTerminalMode {
  /** Standalone: the amount typed on the terminal, its approval code and the last 4 digits recorded. */
  NONE,
  /** MockCardTerminal: cards approved after a few seconds, nobody charged. Never where real sales are made. */
  MOCK;

  static final String KEY = "pos.cardTerminal";

  /** NONE when absent; anything unknown stops the startup. */
  public static CardTerminalMode from(Settings settings) {
    String value = settings.get(KEY, NONE.name());
    return Arrays.stream(values()).filter(m -> m.name().equals(value)).findFirst()
        .orElseThrow(() -> new IllegalStateException("Setting " + KEY + " must be one of "
            + Arrays.toString(values()) + ", got '" + value + "'"));
  }
}
