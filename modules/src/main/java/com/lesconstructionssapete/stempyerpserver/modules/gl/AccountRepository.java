package com.lesconstructionssapete.stempyerpserver.modules.gl;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Insert;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Update;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * SQL for gl_accounts writes. Reads for clients go through the generic entity routes.
 * Every lookup and change is scoped to a company (Select / Update / Insert add
 * it), so a row of another company is never returned or changed.
 */
public class AccountRepository {

  private static StoredAccount stored(Account a) {
    var fields = new AccountFields(a.accountNo(), a.name(), a.description(), a.accountType(), a.parentId(),
        a.isHeading(), a.manualPosting(), a.isEnabled());
    return new StoredAccount(a.id(), a.version().intValue(), a.companyId(), fields);
  }

  private static Select<Account> byId(long id) {
    return Select.from(Account.DEF).where(Account.DEF.id().eq(id));
  }

  public Optional<StoredAccount> find(UnitOfWork uow, long companyId, long id) {
    return byId(id).first(uow, companyId).map(AccountRepository::stored);
  }

  /** Locks the row until the transaction ends. */
  public Optional<StoredAccount> findForUpdate(UnitOfWork uow, long companyId, long id) {
    return byId(id).forUpdate().first(uow, companyId).map(AccountRepository::stored);
  }

  /**
   * A row by id with a shared lock: a parent can't stop being a heading (or
   * move) while a child is attached to it.
   */
  public Optional<StoredAccount> findForShare(UnitOfWork uow, long companyId, long id) {
    return byId(id).forShare().first(uow, companyId).map(AccountRepository::stored);
  }

  /**
   * Whether another account of the company uses this number (case-insensitive,
   * like the unique key). Deleted accounts count too, as they always have.
   */
  public boolean accountNoTaken(UnitOfWork uow, long companyId, String accountNo, long excludeId) {
    return Select.from(Account.DEF)
        .includeDeleted()
        .where(Account.ACCOUNT_NO.eq(accountNo))
        .where(Account.DEF.id().ne(excludeId))
        .exists(uow, companyId);
  }

  /** Whether any account, deleted ones included, has this one as its parent. */
  public boolean hasChildren(UnitOfWork uow, long companyId, long id) {
    return Select.from(Account.DEF).includeDeleted().where(Account.PARENT_ID.eq(id)).exists(uow, companyId);
  }

  public long insert(UnitOfWork uow, WriteContext ctx, AccountFields f) {
    return Insert.into(Account.DEF)
        .set(Account.ACCOUNT_NO, f.accountNo())
        .set(Account.NAME, f.name())
        .set(Account.DESCRIPTION, f.description())
        .set(Account.ACCOUNT_TYPE, f.accountType())
        .set(Account.PARENT_ID, f.parentId())
        .set(Account.IS_HEADING, f.isHeading())
        .set(Account.MANUAL_POSTING, f.manualPosting())
        .set(Account.IS_ENABLED, f.isEnabled())
        .run(uow, ctx);
  }

  /** Replaces the editable columns if the row is still at {@code version}. Returns the rows changed. */
  public int update(UnitOfWork uow, WriteContext ctx, long id, int version, AccountFields f) {
    return Update.of(Account.DEF)
        .set(Account.ACCOUNT_NO, f.accountNo())
        .set(Account.NAME, f.name())
        .set(Account.DESCRIPTION, f.description())
        .set(Account.ACCOUNT_TYPE, f.accountType())
        .set(Account.PARENT_ID, f.parentId())
        .set(Account.IS_HEADING, f.isHeading())
        .set(Account.MANUAL_POSTING, f.manualPosting())
        .set(Account.IS_ENABLED, f.isEnabled())
        .where(Account.DEF.id().eq(id))
        .where(Account.DEF.versionField().eq((long) version))
        .run(uow, ctx);
  }

  /**
   * Bumps the version and update stamps of a row this transaction has locked:
   * for changes kept in other tables (dimension rules) that are still changes
   * to the account.
   */
  public void touch(UnitOfWork uow, WriteContext ctx, long id) {
    Update.touch(Account.DEF).where(Account.DEF.id().eq(id)).run(uow, ctx);
  }

  /**
   * The company's accounts with these numbers (case-insensitive), read with a
   * shared lock: none can become a heading or change type while an entry is
   * being posted to it.
   */
  public List<StoredAccount> findByNumbersForPosting(UnitOfWork uow, long companyId, Collection<String> numbers) {
    if (numbers.isEmpty()) {
      return List.of();
    }
    return Select.from(Account.DEF).where(Account.ACCOUNT_NO.in(numbers)).forShare().list(uow, companyId).stream()
        .map(AccountRepository::stored).toList();
  }

  /** As findByNumbersForPosting, by id (a module's setup names accounts by id). */
  public List<StoredAccount> findByIdsForPosting(UnitOfWork uow, long companyId, Collection<Long> ids) {
    if (ids.isEmpty()) {
      return List.of();
    }
    return Select.from(Account.DEF).where(Account.DEF.id().in(ids)).forShare().list(uow, companyId).stream()
        .map(AccountRepository::stored).toList();
  }

  /** Whether any journal line of the company uses the account. */
  public boolean hasPostings(UnitOfWork uow, long companyId, long id) {
    return Select.from(JournalLine.DEF).where(JournalLine.ACCOUNT_ID.eq(id)).exists(uow, companyId);
  }
}
