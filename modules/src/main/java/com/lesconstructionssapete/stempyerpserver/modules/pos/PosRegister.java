package com.lesconstructionssapete.stempyerpserver.modules.pos;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.devices.Workstation;
import com.lesconstructionssapete.stempyerpserver.modules.gl.Account;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A till of a store (docs/ARCHITECTURE.md §33.2): the workstation it runs on
 * (one register per workstation, of the store's site; §36) and its cash
 * drawer's account. Without a workstation it is set up but sells nowhere.
 */
public final class PosRegister extends StandardEntity {

  public static final EntityDefinition<PosRegister> DEF = Entities.define("posRegister", "pos_registers",
      PosRegister::new);

  public static final Field<PosRegister, String> CODE = DEF.string("code", "code", r -> r.code,
      (r, v) -> r.code = v).required().unique().maxLength(20).pattern("[A-Z0-9][A-Z0-9_-]{0,19}");
  public static final Field<PosRegister, String> NAME = DEF.string("name", "name", r -> r.name,
      (r, v) -> r.name = v).required().maxLength(100);
  public static final Field<PosRegister, Long> STORE_ID = DEF.integer("storeId", "store_id", r -> r.storeId,
      (r, v) -> r.storeId = v).required().immutable();
  /** The computer it runs on: a workstation of the store's site, one register each. */
  public static final Field<PosRegister, Long> WORKSTATION_ID = DEF.integer("workstationId", "workstation_id",
      r -> r.workstationId, (r, v) -> r.workstationId = v).unique();
  /** The drawer is counted, opened and closed (§33.3); without one, the register takes no cash. */
  public static final Field<PosRegister, Boolean> HAS_CASH_DRAWER = DEF.bool("hasCashDrawer", "has_cash_drawer",
      r -> r.hasCashDrawer, (r, v) -> r.hasCashDrawer = v);
  /** The till: where cash is while it is in the drawer. Needed with a drawer. */
  public static final Field<PosRegister, Long> CASH_ACCOUNT_ID = DEF.integer("cashAccountId", "cash_account_id",
      r -> r.cashAccountId, (r, v) -> r.cashAccountId = v);
  public static final Field<PosRegister, Boolean> IS_ENABLED = DEF.enabled(r -> r.isEnabled,
      (r, v) -> r.isEnabled = v);

  public static final Relation<PosRegister, PosStore> STORE_REL = DEF.manyToOne("store", () -> PosStore.DEF,
      "store_id");
  public static final Relation<PosRegister, Workstation> WORKSTATION_REL = DEF.manyToOne("workstation",
      () -> Workstation.DEF, "workstation_id");
  public static final Relation<PosRegister, Account> CASH_ACCOUNT_REL = DEF.manyToOne("cashAccount",
      () -> Account.DEF, "cash_account_id");

  /** UI hints (docs/ARCHITECTURE.md §23.4). */
  static {
    HAS_CASH_DRAWER.defaultValue(Boolean.TRUE);
    DEF.subtitleField(NAME).listColumns(CODE, NAME, STORE_ID, WORKSTATION_ID, HAS_CASH_DRAWER, IS_ENABLED)
        .defaultSort(SortKey.asc(CODE));
  }

  private String code;
  private String name;
  private Long storeId;
  private Long workstationId;
  private Boolean hasCashDrawer;
  private Long cashAccountId;
  private Boolean isEnabled;
}
