package com.lesconstructionssapete.stempyerpserver.modules.users.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A company the user may work in, as shown to the client. {@code isSystem}:
 * the SYSTEM company, where install administrators manage users, access and
 * install-wide schedules; never offered as a working company (it has no
 * books, docs/ARCHITECTURE.md §16.7).
 *
 * @param storeAccount the user's enabled store account there (§36.6); null,
 *                     and left out of the JSON, for any other user
 */
public record CompanySummary(long id, String code, String description, boolean isSystem,
    @JsonInclude(JsonInclude.Include.NON_NULL) StoreAccountRef storeAccount) {

  /** The store a store account belongs to. */
  public record StoreAccountRef(long siteId) {
  }

  /** No store account. */
  public CompanySummary(long id, String code, String description, boolean isSystem) {
    this(id, code, description, isSystem, null);
  }

  public CompanySummary withStoreAccount(long siteId) {
    return new CompanySummary(id, code, description, isSystem, new StoreAccountRef(siteId));
  }
}
