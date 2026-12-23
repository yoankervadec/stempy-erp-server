package com.lesconstructionssapete.stempyerpserver.app;

import java.util.Arrays;
import java.util.List;
import java.util.function.ToIntFunction;

import com.lesconstructionssapete.stempyerpserver.app.config.AppSettings;
import com.lesconstructionssapete.stempyerpserver.modules.AllModules;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanySetupApi;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi;
import com.lesconstructionssapete.stempyerpserver.platform.config.Settings;
import com.lesconstructionssapete.stempyerpserver.platform.db.DataSources;
import com.lesconstructionssapete.stempyerpserver.platform.db.DatabaseConfig;
import com.lesconstructionssapete.stempyerpserver.platform.db.DatabaseMigrator;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.module.ModuleHost;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditSettings;
import com.lesconstructionssapete.stempyerpserver.platform.events.outbox.Outbox;
import com.lesconstructionssapete.stempyerpserver.platform.events.outbox.OutboxSettings;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfSettings;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.Scheduler;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.SchedulerSettings;
import com.lesconstructionssapete.stempyerpserver.platform.security.PasswordHasher;
import com.lesconstructionssapete.stempyerpserver.platform.web.WebServer;
import com.lesconstructionssapete.stempyerpserver.platform.web.WebServerConfig;
import com.zaxxer.hikari.HikariDataSource;

/**
 * Usage:
 *
 * <pre>
 * java -jar stempy.jar                                            // start the server
 * java -jar stempy.jar set-password USER_NO                       // set a user's password (prompts, no echo)
 * java -jar stempy.jar assign-role USER_NO COMPANY_CODE ROLE_CODE // give a user a role in a company
 * java -jar stempy.jar create-company code=ACME ... profiles=...   // create a company from setup profiles
 * java -jar stempy.jar apply-profiles COMPANY_CODE p1,p2          // add setup profiles to a company
 * </pre>
 *
 * Every mode runs the same startup (modules, migrations, pool, services); a
 * command then stops short of the web server and the scheduler (one that
 * writes through the modules' resources registers them without serving).
 */
public class Main {

  private static final String USAGE = """
      Usage:
        (no arguments)                               start the server
        set-password USER_NO                         set a user's password
        assign-role USER_NO COMPANY_CODE ROLE_CODE   give a user a role in a company
        create-company code=CODE [key=value...] [profiles=p1,p2]
                                                     create a company from setup profiles; keys:
                                                     description, baseCurrencyCode, defaultLanguage,
                                                     timeZone, countryCode
        apply-profiles COMPANY_CODE p1,p2            add setup profiles to a company (rows it has are kept)""";

  public static void main(String[] args) {
    ToIntFunction<ModuleHost> command = command(args);

    Settings settings = AppSettings.load();
    var host = new ModuleHost(AllModules.create(settings, new PasswordHasher()));
    host.configurePdf(PdfSettings.from(settings));

    DatabaseConfig db = DatabaseConfig.from(settings);
    DatabaseMigrator.migrate(db);
    HikariDataSource dataSource = DataSources.create(db);
    HikariDataSource autonomousDataSource = DataSources.createAutonomous(db);
    host.start(new UnitOfWorkFactory(dataSource, autonomousDataSource));

    if (command != null) {
      int exitCode;
      try (autonomousDataSource; dataSource) {
        exitCode = command.applyAsInt(host);
      }
      System.exit(exitCode);
    }

    WebServer webServer = host.startWebServer(WebServerConfig.ofPort(settings.getInt("server.port"))
        .withCorsOrigins(settings.get("server.cors.origins", ""))
        .withBehindProxy(Boolean.parseBoolean(settings.get("server.behindProxy", "false"))));
    host.configureAudit(AuditSettings.from(settings));
    Scheduler scheduler = host.startScheduler(SchedulerSettings.from(settings));
    Outbox outbox = host.startOutbox(OutboxSettings.from(settings));
    // Stop taking requests, starting jobs and delivering messages first, then release the pool they were using.
    // Requests and jobs may still enqueue messages while they finish, so the outbox stops last.
    Runtime.getRuntime().addShutdownHook(new Thread(() -> {
      try (autonomousDataSource; dataSource) {
        try {
          webServer.stop();
        } finally {
          try {
            scheduler.stop();
          } finally {
            outbox.stop();
          }
        }
      }
    }, "shutdown"));
  }

  /**
   * The CLI command to run, or null to start the server; exits 2 on bad usage.
   */
  private static ToIntFunction<ModuleHost> command(String[] args) {
    if (args.length == 0) {
      return null;
    }
    if (args[0].equals("set-password") && args.length == 2) {
      return host -> SetPasswordCommand.run(host.services().get(UsersApi.class), args[1]);
    }
    if (args[0].equals("assign-role") && args.length == 4) {
      return host -> AssignRoleCommand.run(host.services().get(UsersApi.class), args[1], args[2], args[3]);
    }
    if (args[0].equals("create-company") && args.length >= 2) {
      CreateCompanyCommand.Arguments parsed = CreateCompanyCommand.parse(Arrays.asList(args).subList(1, args.length));
      if (parsed != null) {
        return host -> {
          host.registerResources(); // the generic setup steps write through the resources' rules
          return CreateCompanyCommand.run(host.services().get(CompanySetupApi.class), parsed);
        };
      }
    }
    if (args[0].equals("apply-profiles") && args.length == 3) {
      List<String> profiles = ApplyProfilesCommand.profiles(args[2]);
      return host -> {
        host.registerResources(); // the generic setup steps write through the resources' rules
        return ApplyProfilesCommand.run(host.services().get(CompanySetupApi.class), args[1], profiles);
      };
    }
    System.err.println(USAGE);
    System.exit(2);
    return null; // unreachable
  }
}
