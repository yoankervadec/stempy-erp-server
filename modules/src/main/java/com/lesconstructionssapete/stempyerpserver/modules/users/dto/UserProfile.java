package com.lesconstructionssapete.stempyerpserver.modules.users.dto;

/**
 * Who is logged in, as shown to the client. Users are install-wide.
 *
 * @param language the language the user chose ("fr", "en"), or null: each
 *                 company's default applies
 * @param timeZone the time zone the user chose ("America/Vancouver"), or
 *                 null: each company's applies (§23.15 C13)
 */
public record UserProfile(long id, String userNo, String name, String language, String timeZone) {
}
