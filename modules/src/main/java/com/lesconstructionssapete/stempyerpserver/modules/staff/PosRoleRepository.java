package com.lesconstructionssapete.stempyerpserver.modules.staff;

import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.query.Insert;
import com.lesconstructionssapete.stempyerpserver.platform.query.Update;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/** pos_roles and their permission rows (docs/ARCHITECTURE.md §37.2). No rules: PosRoleService has them. */
public class PosRoleRepository {

  public record StoredPosRole(long id, int version, PosRoleFields fields) {
  }

  public Optional<StoredPosRole> find(UnitOfWork uow, long companyId, long id) {
    return Select.from(PosRole.DEF).where(PosRole.DEF.id().eq(id)).first(uow, companyId)
        .map(PosRoleRepository::stored);
  }

  public Optional<StoredPosRole> findForUpdate(UnitOfWork uow, long companyId, long id) {
    return Select.from(PosRole.DEF).where(PosRole.DEF.id().eq(id)).forUpdate().first(uow, companyId)
        .map(PosRoleRepository::stored);
  }

  /** Among the company's live POS roles: the unique key ends with live_key. */
  public boolean codeTaken(UnitOfWork uow, long companyId, String code) {
    return Select.from(PosRole.DEF).where(PosRole.CODE.eq(code)).exists(uow, companyId);
  }

  public long insert(UnitOfWork uow, long companyId, PosRoleFields f, long userId, Instant now) {
    return Insert.into(PosRole.DEF)
        .set(PosRole.CODE, f.code())
        .set(PosRole.NAME, f.name())
        .set(PosRole.ALL_PERMISSIONS, f.allPermissions())
        .set(PosRole.MAX_LINE_DISCOUNT_PERCENT, f.maxLineDiscountPercent())
        .set(PosRole.MAX_DOCUMENT_DISCOUNT_PERCENT, f.maxDocumentDiscountPercent())
        .set(PosRole.MAY_OVERRIDE_PRICE, f.mayOverridePrice())
        .set(PosRole.MAX_PRICE_OVERRIDE_PERCENT, f.maxPriceOverridePercent())
        .set(PosRole.MAY_SELL_BELOW_COST, f.maySellBelowCost())
        .set(PosRole.IS_ENABLED, f.isEnabled())
        .run(uow, new WriteContext(companyId, userId, now));
  }

  /** Replaces the editable columns and bumps the version if the row is still at {@code version}. */
  public int update(UnitOfWork uow, long companyId, long id, int version, PosRoleFields f, long userId,
      Instant now) {
    return Update.of(PosRole.DEF)
        .set(PosRole.NAME, f.name())
        .set(PosRole.ALL_PERMISSIONS, f.allPermissions())
        .set(PosRole.MAX_LINE_DISCOUNT_PERCENT, f.maxLineDiscountPercent())
        .set(PosRole.MAX_DOCUMENT_DISCOUNT_PERCENT, f.maxDocumentDiscountPercent())
        .set(PosRole.MAY_OVERRIDE_PRICE, f.mayOverridePrice())
        .set(PosRole.MAX_PRICE_OVERRIDE_PERCENT, f.maxPriceOverridePercent())
        .set(PosRole.MAY_SELL_BELOW_COST, f.maySellBelowCost())
        .set(PosRole.IS_ENABLED, f.isEnabled())
        .where(PosRole.DEF.id().eq(id))
        .where(PosRole.DEF.versionField().eq((long) version))
        .run(uow, new WriteContext(companyId, userId, now));
  }

  /** Stored names, sorted; may include names the code no longer declares. */
  public Set<String> permissions(UnitOfWork uow, long companyId, long posRoleId) {
    return new TreeSet<>(Jdbc.queryList(uow,
        "SELECT permission FROM pos_role_permissions WHERE company_id = ? AND pos_role_id = ?",
        rs -> rs.getString("permission"), companyId, posRoleId));
  }

  public void replacePermissions(UnitOfWork uow, long companyId, long posRoleId, Set<String> permissions,
      long actingUserId, Instant now) {
    Jdbc.update(uow, "DELETE FROM pos_role_permissions WHERE company_id = ? AND pos_role_id = ?", companyId,
        posRoleId);
    for (String p : permissions) {
      Jdbc.update(uow, """
          INSERT INTO pos_role_permissions (pos_role_id, company_id, permission, created_at, created_by)
          VALUES (?, ?, ?, ?, ?)""",
          posRoleId, companyId, p, now, actingUserId);
    }
  }

  private static StoredPosRole stored(PosRole r) {
    return new StoredPosRole(r.id(), r.version().intValue(), new PosRoleFields(PosRole.CODE.get(r),
        PosRole.NAME.get(r), Boolean.TRUE.equals(PosRole.ALL_PERMISSIONS.get(r)),
        PosRole.MAX_LINE_DISCOUNT_PERCENT.get(r), PosRole.MAX_DOCUMENT_DISCOUNT_PERCENT.get(r),
        Boolean.TRUE.equals(PosRole.MAY_OVERRIDE_PRICE.get(r)), PosRole.MAX_PRICE_OVERRIDE_PERCENT.get(r),
        Boolean.TRUE.equals(PosRole.MAY_SELL_BELOW_COST.get(r)), Boolean.TRUE.equals(PosRole.IS_ENABLED.get(r))));
  }
}
