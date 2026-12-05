package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.users.operations.ListUserCompaniesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.LoadEffectivePermissionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.ResolveLanguageOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.ResolveTimeZonesOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.security.CompanyAccess;

/**
 * ORCHESTRATOR behind the platform's AuthFilter for company selection and
 * permissions. Published wrapped in a CachedCompanyAccess, so it runs on a
 * cache miss only.
 */
public class CompanyAccessService implements CompanyAccess {

  private final UnitOfWorkFactory uowFactory;
  private final LoadEffectivePermissionsOperation loadPermissions;
  private final ListUserCompaniesOperation listCompanies;
  private final ResolveLanguageOperation resolveLanguage;
  private final ResolveTimeZonesOperation resolveTimeZones;

  public CompanyAccessService(UnitOfWorkFactory uowFactory, LoadEffectivePermissionsOperation loadPermissions,
      ListUserCompaniesOperation listCompanies, ResolveLanguageOperation resolveLanguage,
      ResolveTimeZonesOperation resolveTimeZones) {
    this.uowFactory = uowFactory;
    this.loadPermissions = loadPermissions;
    this.listCompanies = listCompanies;
    this.resolveLanguage = resolveLanguage;
    this.resolveTimeZones = resolveTimeZones;
  }

  @Override
  public Optional<Zones> zones(long userId, long companyId) {
    return uowFactory.executeReadOnly(
        uow -> resolveTimeZones.execute(uow, new ResolveTimeZonesOperation.Input(userId, companyId)));
  }

  @Override
  public Optional<Language> language(long userId, long companyId) {
    return uowFactory.executeReadOnly(
        uow -> resolveLanguage.execute(uow, new ResolveLanguageOperation.Input(userId, companyId)));
  }

  @Override
  public Optional<Set<String>> permissions(long userId, long companyId) {
    return uowFactory.executeReadOnly(
        uow -> loadPermissions.execute(uow, new LoadEffectivePermissionsOperation.Input(userId, companyId)));
  }

  @Override
  public OptionalLong defaultCompany(long userId) {
    Long id = uowFactory.executeReadOnly(uow -> listCompanies.execute(uow, userId)).defaultCompanyId();
    return id == null ? OptionalLong.empty() : OptionalLong.of(id);
  }
}
