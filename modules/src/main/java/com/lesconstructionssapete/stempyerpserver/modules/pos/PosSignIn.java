package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.time.Instant;

/**
 * POST /pos/sign-in's answer (docs/ARCHITECTURE.md §37.6): the POS session's
 * token, who signed in, where, and in which company.
 */
public record PosSignIn(String token, Instant expiresAt, long idleTimeoutSeconds, SignedInEmployee employee,
    Till workstation, Store store, long companyId) {

  @Override
  public String toString() {
    return "PosSignIn[employee=" + employee + ", workstation=" + workstation + ", expiresAt=" + expiresAt + "]";
  }

  public record SignedInEmployee(long id, String employeeNo, String name, PosRole posRole) {
  }

  public record PosRole(long id, String code, String name) {
  }

  public record Till(long id, String code) {
  }

  public record Store(long id, String code, String name) {
  }
}
