package com.lesconstructionssapete.stempyerpserver.platform.security;

/**
 * The SYSTEM user and the SYSTEM company, seeded by the first migration at
 * fixed ids (docs/ARCHITECTURE.md §35.2). Work nobody asked for in person
 * (scheduled jobs, outbox deliveries, CLI commands, the server's own rows such
 * as a default number series) is done as the SYSTEM user: its id goes in
 * RequestContext.userId and in created_by / updated_by.
 *
 * The SYSTEM user cannot log in: it is disabled and has no credentials. The
 * SYSTEM company owns what is install-wide; it never has books.
 */
public final class SystemActor {

  /** users.id of the SYSTEM user. */
  public static final long USER_ID = 1L;

  /** users.user_no of the SYSTEM user. */
  public static final String USER_NO = "SYSTEM";

  /** companies.id of the SYSTEM company. */
  public static final long COMPANY_ID = 1L;

  /** companies.code of the SYSTEM company. */
  public static final String COMPANY_CODE = "SYSTEM";

  private SystemActor() {
  }
}
