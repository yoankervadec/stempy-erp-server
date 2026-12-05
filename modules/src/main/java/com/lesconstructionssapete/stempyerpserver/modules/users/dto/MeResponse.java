package com.lesconstructionssapete.stempyerpserver.modules.users.dto;

import java.time.LocalDate;
import java.util.SortedSet;

/**
 * GET /auth/me result: the user, the request's company, what they may do
 * there, and the language the server answers them in there ("fr", "en").
 *
 * @param timeZone the zone moments are shown to them in: their own, else the
 *                 company's (§23.15 C13)
 * @param today    the company's today
 * @param workDate the session's work date; null: it follows today
 */
public record MeResponse(UserProfile user, CompanySummary company, SortedSet<String> permissions, String language,
    String timeZone, LocalDate today, LocalDate workDate) {
}
