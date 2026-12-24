package com.lesconstructionssapete.stempyerpserver.modules;

import java.time.Clock;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyModule;
import com.lesconstructionssapete.stempyerpserver.modules.devices.DevicesModule;
import com.lesconstructionssapete.stempyerpserver.modules.gl.GlModule;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryModule;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.currencies.CurrenciesModule;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersModule;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsModule;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.units.UnitsModule;
import com.lesconstructionssapete.stempyerpserver.modules.pos.CardTerminalMode;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosModule;
import com.lesconstructionssapete.stempyerpserver.modules.pricing.PricingModule;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesModule;
import com.lesconstructionssapete.stempyerpserver.modules.staff.StaffModule;
import com.lesconstructionssapete.stempyerpserver.modules.system.companies.CompaniesAdminModule;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.NumberingModule;
import com.lesconstructionssapete.stempyerpserver.modules.system.scheduling.SchedulingModule;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxModule;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersModule;
import com.lesconstructionssapete.stempyerpserver.platform.config.Settings;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.security.LoginThrottle;
import com.lesconstructionssapete.stempyerpserver.platform.security.PasswordHasher;

/**
 * THE list of business modules, used by Main and by the tests, so there is
 * one place to add a module.
 *
 * Dependency order: a module may only use what the modules listed BEFORE it
 * registered (services, and entities its relations point at).
 */
public final class AllModules {

  private AllModules() {
  }

  /**
   * @param settings each module reads its own keys (e.g. auth.*)
   * @param hasher   production passes {@code new PasswordHasher()}; tests a
   *                 cheap one
   */
  public static List<ERPModule> create(Settings settings, PasswordHasher hasher) {
    AuthSettings auth = AuthSettings.from(settings);
    return List.of(
        new UsersModule(auth, hasher, Clock.systemUTC()),
        new TaxModule(Clock.systemUTC()),
        new CurrenciesModule(),
        new UnitsModule(),
        new CompanyModule(Clock.systemUTC()),
        new CustomersModule(),
        new ItemsModule(),
        new SchedulingModule(Clock.systemUTC()),
        new NumberingModule(Clock.systemUTC()),
        new GlModule(Clock.systemUTC()),
        new InventoryModule(Clock.systemUTC()),
        new DevicesModule(Clock.systemUTC()), // after inventory: a workstation's store is a site
        new PricingModule(Clock.systemUTC()),
        // PIN checks are throttled as logins are (auth.login.maxFailures, auth.login.lockout)
        new StaffModule(hasher, new LoginThrottle(auth.maxFailedLogins(), auth.lockout(), Clock.systemUTC()),
            Clock.systemUTC()),
        new SalesModule(Clock.systemUTC()),
        // after users, devices, inventory and staff; a till locks after 20 failed sign-ins in the login lockout
        new PosModule(new LoginThrottle(PosModule.TILL_MAX_FAILURES, auth.lockout(), Clock.systemUTC()),
            Clock.systemUTC(), CardTerminalMode.from(settings)),
        new CompaniesAdminModule());
  }
}
