package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.time.Clock;
import java.time.Duration;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.modules.users.operations.AssignRoleOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindCompaniesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindRolesByCodeOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.ChangeOwnPasswordOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.CreateRoleOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.CreateSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.CreateUserOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.DeletePreferenceOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.EndPosSessionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.EndWorkstationPosSessionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindPosSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.RevokePosSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.OpenPosSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindCredentialOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindLoginCandidateOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.CheckActiveMemberOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindRoleGrantsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindRoleOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindUserAccountOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindUserSummariesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.GetUserProfileOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.ListMembersOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.ListPreferencesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.ListUserCompaniesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.LoadEffectivePermissionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.LoadUserGrantsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.LockAccessOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.PurgeDeadSessionsOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.PutPreferenceOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.ResolveLanguageOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.ResolveSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.ResolveTimeZonesOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.FindSessionExpiryOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.RevokeSessionOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.SetLanguageOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.SetPasswordOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.SetTimeZoneOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.SetWorkDateOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.UpgradeHashOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.SnapshotAccessOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.UpdateMemberOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.UpdateRoleOperation;
import com.lesconstructionssapete.stempyerpserver.modules.users.operations.UpdateUserOperation;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.DefaultSchedule;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.JobType;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.Scheduler;
import com.lesconstructionssapete.stempyerpserver.platform.security.CachedCompanyAccess;
import com.lesconstructionssapete.stempyerpserver.platform.security.CompanyAccess;
import com.lesconstructionssapete.stempyerpserver.platform.security.LoginThrottle;
import com.lesconstructionssapete.stempyerpserver.platform.security.PasswordHasher;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.security.SessionAuthenticator;
import com.lesconstructionssapete.stempyerpserver.platform.security.UserDirectory;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupStep;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * Users and authentication (credentials, sessions, /auth routes), each
 * user's own preferences (/auth/me/preferences), and access administration
 * (/access: user accounts, roles, the company's members; §16.15).
 *
 * Publishes:
 * - SessionAuthenticator, used by the platform's AuthFilter on every request
 * - CompanyAccess (cached), used by the AuthFilter to pick the request's
 * company and load the user's permissions in it
 * - UsersApi, the module's public API (set-password, assign-role; roles, for
 * limits, §32.7)
 *
 * Jobs: users.purge-expired-sessions (hourly by default).
 *
 * Most other entities point at User through created_by / updated_by, so it
 * comes first in AllModules.
 */
public class UsersModule implements ERPModule {

  /** The roles of a setup profile: company-setup/<profile>/roles.json (docs/ARCHITECTURE.md §34). */
  public static final String ROLES_SETUP = "roles";

  private final AuthSettings settings;
  private final PasswordHasher hasher;
  private final Clock clock;

  private AuthService authService; // built in registerServices, used by registerRoutes
  private PreferencesService preferencesService; // likewise
  private SessionCleanupService sessionCleanup; // built in registerServices, used by registerJobs
  private UserAccountService userAccounts; // built in registerServices, used by registerRoutes
  private RoleService roles; // likewise
  private MembershipService memberships; // likewise
  private CrossCompanyAccessService acrossCompanies; // likewise

  /** Tests pass a cheap hasher so seeding and logging in stay fast. */
  public UsersModule(AuthSettings settings, PasswordHasher hasher, Clock clock) {
    this.settings = Objects.requireNonNull(settings, "settings");
    this.hasher = Objects.requireNonNull(hasher, "hasher");
    this.clock = Timestamps.wholeSeconds(clock);
  }

  @Override
  public String name() {
    return "users";
  }

  /** Sign-in, the caller's own settings, users and access: install administrators work in the SYSTEM company. */
  @Override
  public boolean servesSystemCompany() {
    return true;
  }

  @Override
  public void registerPermissions(PermissionRegistry permissions) {
    permissions
        .declare(UserAccountService.READ, "View user accounts")
        .declare(UserAccountService.MANAGE,
            "Create user accounts, rename, enable and disable them, and set their passwords")
        .declare(RoleService.READ, "View roles and the permissions they give")
        .declare(RoleService.MANAGE, "Create and change roles and the permissions they give")
        .declare(MembershipService.READ, "See who may work in the company, with which roles and overrides")
        .declare(MembershipService.MANAGE,
            "Give and take away access to the company: memberships, roles and permission overrides");
  }

  @Override
  public void registerEntities(EntityRegistry entityRegistry) {
    entityRegistry.registerAll(User.class, Role.class);
  }

  @Override
  public void registerServices(ServiceRegistry serviceRegistry) {
    UnitOfWorkFactory uowFactory = serviceRegistry.get(UnitOfWorkFactory.class);
    PermissionRegistry permissions = serviceRegistry.get(PermissionRegistry.class);
    AuditLog audit = serviceRegistry.get(AuditLog.class);
    var accounts = new UserAccountRepository();
    var sessions = new SessionRepository();
    var access = new AccessRepository();
    var listCompanies = new ListUserCompaniesOperation(access);
    var setPassword = new SetPasswordOperation(accounts, sessions, audit);

    var resolveLanguage = new ResolveLanguageOperation(accounts);
    var companyAccess = new CachedCompanyAccess(
        new CompanyAccessService(uowFactory, new LoadEffectivePermissionsOperation(access, permissions), listCompanies,
            resolveLanguage, new ResolveTimeZonesOperation(accounts)),
        settings.permissionCacheTtl(), clock);

    var throttle = new LoginThrottle(settings.maxFailedLogins(), settings.lockout(), clock);
    var storeAccounts = new StoreAccountHints();
    var upgradeHash = new UpgradeHashOperation(accounts);
    authService = new AuthService(uowFactory, settings, hasher, new CredentialVerifier(hasher), throttle, clock,
        new FindLoginCandidateOperation(accounts),
        new CreateSessionOperation(sessions, settings),
        new RevokeSessionOperation(sessions),
        setPassword,
        new GetUserProfileOperation(accounts),
        listCompanies, resolveLanguage, new SetLanguageOperation(accounts, audit), companyAccess,
        new FindCredentialOperation(accounts), new ChangeOwnPasswordOperation(accounts, sessions, audit),
        new SetTimeZoneOperation(accounts, audit), new SetWorkDateOperation(sessions), upgradeHash,
        new FindSessionExpiryOperation(sessions), storeAccounts);
    var preferences = new PreferenceRepository();
    preferencesService = new PreferencesService(uowFactory, clock, new ListPreferencesOperation(preferences),
        new PutPreferenceOperation(preferences, PreferencesService.MAX_KEYS), new DeletePreferenceOperation(preferences));
    var authorization = new AuthorizationService(uowFactory, companyAccess, clock,
        new AssignRoleOperation(accounts, access, audit));

    PermissionChecker checker = serviceRegistry.get(PermissionChecker.class);
    var roleRepository = new RoleRepository();
    var lock = new LockAccessOperation(access);
    var snapshot = new SnapshotAccessOperation(access, permissions);
    userAccounts = new UserAccountService(uowFactory, checker, hasher, companyAccess, clock, lock, snapshot,
        new LoadUserGrantsOperation(access, permissions), new FindUserAccountOperation(accounts),
        new CreateUserOperation(accounts, audit), new UpdateUserOperation(accounts, sessions, audit), setPassword);
    roles = new RoleService(uowFactory, checker, permissions, serviceRegistry.get(EntityRegistry.class), companyAccess, clock, lock, snapshot,
        new FindRoleOperation(roleRepository), new CreateRoleOperation(roleRepository, audit),
        new UpdateRoleOperation(roleRepository, audit));
    var listMembers = new ListMembersOperation(access, permissions);
    var updateMember = new UpdateMemberOperation(accounts, access, roleRepository, audit);
    memberships = new MembershipService(uowFactory, checker, permissions, companyAccess, clock, lock, snapshot,
        listMembers, updateMember);
    acrossCompanies = new CrossCompanyAccessService(uowFactory, permissions, companyAccess, clock, lock, snapshot,
        new FindCompaniesOperation(access), new FindRolesByCodeOperation(roleRepository), listMembers, updateMember);

    serviceRegistry.register(SessionAuthenticator.class,
        new SessionService(uowFactory, new ResolveSessionOperation(sessions, settings),
            new RevokePosSessionOperation(sessions), new RevokeSessionOperation(sessions), clock));
    serviceRegistry.register(CompanyAccess.class, companyAccess);
    serviceRegistry.register(UsersApi.class, new UsersApiService(authService, authorization,
        new FindRoleGrantsOperation(accounts), new CheckActiveMemberOperation(accounts),
        new OpenPosSessionOperation(sessions, settings), new EndPosSessionsOperation(sessions),
        new EndWorkstationPosSessionsOperation(sessions), new FindPosSessionOperation(sessions), settings, clock,
        storeAccounts));
    sessionCleanup = new SessionCleanupService(uowFactory, settings, clock,
        new PurgeDeadSessionsOperation(sessions));

    serviceRegistry.register(UserDirectory.class,
        new UserDirectoryService(new FindUserSummariesOperation(accounts)));
  }

  @Override
  public void registerJobs(Scheduler scheduler, ServiceRegistry serviceRegistry) {
    scheduler.register(JobType.of(SessionCleanupService.JOB_KEY,
        "Deletes sessions that can no longer be used (logged out, expired or idle)", ctx -> {
          int deleted = sessionCleanup.purgeDeadSessions(ctx::throwIfCancelled);
          ctx.setResultSummary(deleted + " session(s) deleted");
        })
        .withTimeout(Duration.ofMinutes(10))
        .withScope(JobType.Scope.SYSTEM)
        .withDefaultSchedule(DefaultSchedule.cron("Purge dead sessions", "15 * * * *", "America/Toronto")));
  }

  /** A profile's roles.json: roles with their permissions (RoleService.createForSetup). */
  @Override
  public void registerSetupSteps(CompanySetupSteps steps, ServiceRegistry serviceRegistry) {
    steps.register(SetupStep.of(ROLES_SETUP, roles::existingForSetup, roles::createForSetup));
  }

  @Override
  public void registerRoutes(Routes routes, ServiceRegistry serviceRegistry) {
    new AuthController(authService).register(routes);
    new PreferencesController(preferencesService).register(routes);
    new AccessController(userAccounts, roles, memberships, acrossCompanies, serviceRegistry.get(EntityEndpoints.class))
        .register(routes);
  }
}
