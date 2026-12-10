package com.lesconstructionssapete.stempyerpserver.modules.users;

import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * Install-wide (one account, member of several companies), so every row is
 * the SYSTEM company's (systemScope): the createdByUser relation of a
 * company's rows finds a user whatever company the request is in.
 *
 * Uses StandardEntity.defineSystem rather than Entities.define: it is the
 * target of the createdByUser / updatedByUser relations, not a holder of them.
 *
 * The generic routes only read it (/access/users); writes are
 * UserAccountService's, which also handles passwords and sessions. Users are
 * disabled, never deleted.
 */
public class User extends StandardEntity {

  /** Letters, digits, '.', '_', '-' and '@', starting with a letter or digit: the login name. */
  static final String USER_NO_PATTERN = "[A-Za-z0-9][A-Za-z0-9._@-]{0,49}";

  private boolean isEnabled = true;
  private String userNo;
  private String name;

  public static final EntityDefinition<User> DEF = StandardEntity.defineSystem(
      "user", "users", User::new);

  public static final Field<User, Boolean> IS_ENABLED = DEF.enabled(
      User::isEnabled, User::setEnabled);

  public static final Field<User, String> USER_NO = DEF.string(
      "userNo", "user_no", User::userNo, User::setUserNo)
      .required().unique().immutable().maxLength(50).pattern(USER_NO_PATTERN);

  public static final Field<User, String> NAME = DEF.string(
      "name", "name", User::name, User::setName)
      .required().maxLength(255);

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    DEF.subtitleField(NAME).listColumns(USER_NO, NAME, IS_ENABLED).defaultSort(SortKey.asc(USER_NO));
  }

  public boolean isEnabled() {
    return isEnabled;
  }

  public void setEnabled(boolean isEnabled) {
    this.isEnabled = isEnabled;
  }

  public String userNo() {
    return userNo;
  }

  public void setUserNo(String userNo) {
    this.userNo = userNo;
  }

  public String name() {
    return name;
  }

  public void setName(String name) {
    this.name = name;
  }
}
