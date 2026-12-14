package com.lesconstructionssapete.stempyerpserver.modules.pos;

/** A drawer session's state (docs/ARCHITECTURE.md §33.3). A closed session never reopens. */
public enum SessionStatus {
  OPEN,
  CLOSED
}
