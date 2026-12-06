package com.lesconstructionssapete.stempyerpserver.modules.gl;

import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;


/**
 * HTTP for the chart of accounts (docs/API_GUIDE.md, "General ledger"):
 *
 * <pre>
 * QUERY  /gl/accounts                  search (generic)                 gl.account.read
 * GET    /gl/accounts/{id}             one (generic)                    gl.account.read
 * GET    /gl/accounts/{id}/history     audit entries (generic)          gl.account.read + audit.history.read
 * POST   /gl/accounts                  create          201 + Location   gl.account.manage
 * PATCH  /gl/accounts/{id}             change { version, field: value } gl.account.manage
 * </pre>
 *
 * Writes answer with the row as GET shows it. Accounts are never deleted:
 * disable them ({@code isEnabled: false}).
 */
public class AccountController {

  public static final String PATH = "/gl/accounts";

  private final AccountService service;
  private final EntityEndpoints entities;

  public AccountController(AccountService service, EntityEndpoints entities) {
    this.service = service;
    this.entities = entities;
  }

  public void register(Routes routes) {
    entities.register(routes, PATH, Account.DEF, "gl.account", EntityEndpoints.Action.READ);
    // Same path and body shape as the generic writes, so the generic UI form serves them (§23.3).
    entities.writes(routes, PATH, Account.DEF, "gl.account.manage", service::createAccount, service::updateAccount);
    entities.rules(Account.DEF, service);
    entities.layout(Account.DEF, RecordLayout.of(Account.DEF)
        .section("general", 2, Account.ACCOUNT_NO, Account.NAME, Account.ACCOUNT_TYPE, Account.PARENT_ID,
            Account.DESCRIPTION)
        .section("posting", 3, Account.IS_HEADING, Account.MANUAL_POSTING, Account.IS_ENABLED)
        .promoted(Account.ACCOUNT_TYPE)
        .collection(Account.CHILDREN_REL, c -> c
            .columns(Account.ACCOUNT_NO, Account.NAME, Account.ACCOUNT_TYPE, Account.IS_ENABLED)));
  }


}
