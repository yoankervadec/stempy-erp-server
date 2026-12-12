package com.lesconstructionssapete.stempyerpserver.modules.users.dto;

import java.time.Instant;
import java.util.List;

/**
 * GET /auth/session result: the login answer without the token, for a client
 * that kept its token across a restart ("Stay signed in"). Same fields, same
 * shapes as {@link LoginResponse}, computed now: a company added since the
 * sign-in is listed.
 */
public record SessionResponse(Instant expiresAt, long idleTimeoutSeconds, UserProfile user,
    List<CompanySummary> companies, Long defaultCompanyId, String language) {
}
