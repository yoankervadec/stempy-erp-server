package com.lesconstructionssapete.stempyerpserver.modules.staff;

/** The staff module's own audit actions (docs/ARCHITECTURE.md §37), beyond CREATED and UPDATED. */
public final class StaffAudit {

  /** An employee's PIN set (or replaced), on entity "employee"; only pinSetAt is recorded. */
  public static final String PIN_SET = "PIN_SET";
  /** An employee's PIN cleared, on entity "employee". */
  public static final String PIN_CLEARED = "PIN_CLEARED";
  /**
   * An employee signed in to the POS (§37.6), on entity "employee", by the
   * store account; records the workstation as workstationId.
   */
  public static final String POS_SIGNED_IN = "POS_SIGNED_IN";

  private StaffAudit() {
  }
}
