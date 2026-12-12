package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Objects;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;

/**
 * Who is calling, for which company, and which request this is. Built once per
 * request by the auth filter, then passed explicitly to orchestrators (never
 * stashed in a ThreadLocal).
 *
 * Immutable and cheap to copy, so scheduler jobs can build their own with a
 * system user id.
 *
 * @param requestId   correlation id for logs and error responses
 * @param userId      the authenticated user (users.id), also used for
 *                    created_by / updated_by
 * @param companyId   the company this request operates on; every repository
 *                    query filters on it
 * @param permissions permission names granted to this user for this company
 * @param language    what the server writes texts in for this request
 *                    (labels, translated errors): the user's own language,
 *                    else the company's (docs/ARCHITECTURE.md §23.5)
 * @param companyZone the company's time zone: what day it is for its
 *                    documents and postings (§23.15 C13)
 * @param zone        the user's time zone, else the company's: how moments
 *                    are shown to them ("printed at" on a PDF, timestamps in
 *                    an export, a file's date)
 * @param today       the company's day when the request started
 * @param chosenWorkDate the session's work date; null: it follows today
 * @param employeeId  the employee signed in to the POS (a POS session,
 *                    docs/ARCHITECTURE.md §37.6); null outside the POS
 */
public record RequestContext(String requestId, long userId, long companyId, Set<String> permissions,
    Language language, ZoneId companyZone, ZoneId zone, LocalDate today, LocalDate chosenWorkDate,
    Long employeeId) {

  public RequestContext {
    Objects.requireNonNull(requestId, "requestId");
    permissions = Set.copyOf(Objects.requireNonNull(permissions, "permissions"));
    Objects.requireNonNull(language, "language");
    Objects.requireNonNull(companyZone, "companyZone");
    Objects.requireNonNull(zone, "zone");
    Objects.requireNonNull(today, "today");
  }

  /** Outside the POS: an account session, a job, a delivery. */
  public RequestContext(String requestId, long userId, long companyId, Set<String> permissions,
      Language language, ZoneId companyZone, ZoneId zone, LocalDate today, LocalDate chosenWorkDate) {
    this(requestId, userId, companyId, permissions, language, companyZone, zone, today, chosenWorkDate, null);
  }

  /**
   * In UTC, without a work date: for event deliveries and tests. Today is read
   * from the system clock.
   */
  public RequestContext(String requestId, long userId, long companyId, Set<String> permissions,
      Language language) {
    this(requestId, userId, companyId, permissions, language, ZoneOffset.UTC, ZoneOffset.UTC,
        LocalDate.now(ZoneOffset.UTC), null);
  }

  /** As above, in the default language. */
  public RequestContext(String requestId, long userId, long companyId, Set<String> permissions) {
    this(requestId, userId, companyId, permissions, Language.DEFAULT);
  }

  /**
   * The date documents and postings default to (§23.15 C13): the session's
   * work date, else the company's today.
   */
  public LocalDate workDate() {
    return chosenWorkDate != null ? chosenWorkDate : today;
  }

  /**
   * Cheap read-only check. For enforcement, call PermissionChecker (the single
   * choke point),
   * so rules like "admins can do everything" live in one place instead of every
   * caller.
   */
  public boolean hasPermission(String permission) {
    return permissions.contains(permission);
  }
}
