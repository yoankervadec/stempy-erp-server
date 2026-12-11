package com.lesconstructionssapete.stempyerpserver.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanySetupApi;
import com.lesconstructionssapete.stempyerpserver.platform.error.ErpException;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.i18n.Language;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupProfiles;

/**
 * {@code create-company key=value... [profiles=p1,p2]}: creates a company and
 * fills it from the setup profiles (docs/ARCHITECTURE.md §34), base always
 * included, as SYSTEM. The keys are the company's fields as the API names
 * them (code, description, baseCurrencyCode, defaultLanguage, timeZone,
 * countryCode); an unknown one is refused with the others. For example:
 *
 * <pre>
 * create-company code=ACME "description=Acme inc." baseCurrencyCode=CAD defaultLanguage=fr \
 *     timeZone=America/Toronto countryCode=CA profiles=ca-tax,ca-accounts
 * </pre>
 *
 * The caller must have registered the modules' resources first
 * (ModuleHost.registerResources): the generic setup steps write through them.
 */
final class CreateCompanyCommand {

  static final String PROFILES = "profiles";

  private CreateCompanyCommand() {
  }

  /** The company's fields and the profiles chosen, from {@code key=value} arguments. */
  record Arguments(ObjectNode company, List<String> profiles) {
  }

  /**
   * Parses {@code args} (the command's own, after its name); null, with the
   * reason on stderr, when one is not {@code key=value} or a key repeats.
   */
  static Arguments parse(List<String> args) {
    ObjectNode company = JsonNodeFactory.instance.objectNode();
    List<String> profiles = new ArrayList<>();
    boolean profilesSeen = false;
    for (String arg : args) {
      int eq = arg.indexOf('=');
      if (eq <= 0) {
        System.err.println("Not key=value: " + arg);
        return null;
      }
      String key = arg.substring(0, eq);
      String value = arg.substring(eq + 1);
      if (key.equals(PROFILES)) {
        if (profilesSeen) {
          System.err.println("Repeated: " + key);
          return null;
        }
        profilesSeen = true;
        Arrays.stream(value.split(",")).map(String::trim).filter(p -> !p.isEmpty()).forEach(profiles::add);
      } else {
        if (company.has(key)) {
          System.err.println("Repeated: " + key);
          return null;
        }
        company.put(key, value);
      }
    }
    return new Arguments(company, profiles);
  }

  /** Returns the process exit code. */
  static int run(CompanySetupApi setup, Arguments args) {
    try {
      CompanySetupApi.Result result = setup.create(args.company(), args.profiles(), SystemActor.USER_ID);
      System.out.println("Company " + args.company().path("code").asText() + " created (id " + result.companyId()
          + ") with profiles " + String.join(", ", result.profiles()) + ": " + result.created() + " rows.");
      for (String skipped : result.skipped()) {
        System.out.println("Skipped (already there): " + skipped);
      }
      for (String warning : result.warnings()) {
        System.out.println("Warning: " + warning);
      }
      return 0;
    } catch (ValidationFailedException e) {
      System.err.println(e.getMessage());
      for (FieldError error : e.fieldErrors()) {
        System.err.println("  " + error.field() + ": " + error.code()
            + (error.params() == null || error.params().isEmpty() ? "" : " " + error.params())
            + (error.message() == null ? "" : " (" + error.message() + ")"));
      }
      printProfiles(setup.profiles());
      return 1;
    } catch (ErpException e) {
      System.err.println(e.getMessage());
      return 1;
    }
  }

  private static void printProfiles(SetupProfiles profiles) {
    System.err.println("Profiles (base is always applied):");
    for (SetupProfiles.Profile p : profiles.all()) {
      System.err.println("  " + p.name() + "  " + p.description(Language.EN));
    }
  }
}
