package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The "_meta" of a row a hand-written route answers with (docs/ARCHITECTURE.md
 * §23.9, §23.12), shaped like a generic record's: what the caller may do with
 * this row ({@code can}, names the screen's routes give meaning to: update,
 * delete, run...), and which fields can't change in its state
 * ({@code locked}). The routes still check everything.
 */
public record RowMeta(Map<String, Boolean> can, List<String> locked) {

  public RowMeta {
    can = Collections.unmodifiableMap(new LinkedHashMap<>(can)); // keeps the order given
    locked = List.copyOf(locked);
  }
}
