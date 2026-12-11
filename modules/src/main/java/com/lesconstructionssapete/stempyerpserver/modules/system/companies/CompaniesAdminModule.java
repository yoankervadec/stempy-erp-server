package com.lesconstructionssapete.stempyerpserver.modules.system.companies;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanySetupApi;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * The install's companies (docs/ARCHITECTURE.md §34.5): creating one from
 * setup profiles, listing the profiles, and adding profiles to a company in
 * use, under /system. Install administration, so it serves the SYSTEM company
 * and only there: a request in another company is refused
 * (SYSTEM_COMPANY_REQUIRED), whatever its roles hold.
 *
 * Permissions, held in the SYSTEM company: system.company.create (create a
 * company), system.company.setUp (add profiles to one); either lists the
 * profiles. Listed after every module whose setup steps it relies on.
 */
public class CompaniesAdminModule implements ERPModule {

  private CompaniesAdminService service; // built in registerServices, used by registerRoutes

  @Override
  public String name() {
    return "system.companies";
  }

  @Override
  public boolean servesSystemCompany() {
    return true;
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions
        .declare(CompaniesAdminService.CREATE, "Create companies from setup profiles (in the SYSTEM company)")
        .declare(CompaniesAdminService.SET_UP, "Add setup profiles to a company in use (in the SYSTEM company)");
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    // none: companies are the company module's; this one only creates them
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    service = new CompaniesAdminService(serviceRegistry.get(CompanySetupApi.class),
        serviceRegistry.get(CompanySetupSteps.class), serviceRegistry.get(PermissionChecker.class));
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    new CompaniesAdminController(service).register(routes);
  }
}
