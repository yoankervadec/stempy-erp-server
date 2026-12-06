package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.util.Objects;

/**
 * A supervisor's approval sent with a save (docs/ARCHITECTURE.md §32.7):
 * {"approval": {"userNo": "...", "pin": "..."}} next to the document's
 * fields, when the first try was refused with APPROVAL_REQUIRED. The
 * document's rules decide what needs one and check it (Draft.approval()); the
 * platform only carries it. Never printed: toString hides the PIN.
 */
public record Approval(String userNo, String pin) {

  /** The key of the request body that carries it. */
  public static final String KEY = "approval";

  public Approval {
    Objects.requireNonNull(userNo, "userNo");
    Objects.requireNonNull(pin, "pin");
  }

  @Override
  public String toString() {
    return "Approval[userNo=" + userNo + "]";
  }
}
