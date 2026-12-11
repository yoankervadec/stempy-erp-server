package com.lesconstructionssapete.stempyerpserver.modules.users.dto;

/**
 * A company the user may work in, as shown to the client. {@code isSystem}:
 * the SYSTEM company, where install administrators manage users, access and
 * install-wide schedules; never offered as a working company (it has no
 * books, docs/ARCHITECTURE.md §16.7).
 */
public record CompanySummary(long id, String code, String description, boolean isSystem) {
}
