package com.lesconstructionssapete.stempyerpserver.app;

import java.util.Arrays;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanySetupApi;
import com.lesconstructionssapete.stempyerpserver.platform.error.ErpException;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/**
 * {@code apply-profiles COMPANY_CODE p1,p2}: adds setup profiles (and base) to
 * a company that exists, as SYSTEM, as POST /system/companies/{id}/apply-profiles
 * does: the rows it doesn't have yet are created, the others skipped and listed.
 * The caller must have registered the modules' resources first.
 */
final class ApplyProfilesCommand {

  private ApplyProfilesCommand() {
  }

  /** The profiles named in {@code list}, comma separated. */
  static List<String> profiles(String list) {
    return Arrays.stream(list.split(",")).map(String::trim).filter(p -> !p.isEmpty()).toList();
  }

  /** Returns the process exit code. */
  static int run(CompanySetupApi setup, String companyCode, List<String> profiles) {
    try {
      CompanySetupApi.Result result = setup.apply(companyCode, profiles, SystemActor.USER_ID);
      System.out.println("Profiles " + String.join(", ", result.profiles()) + " applied to company " + companyCode
          + " (id " + result.companyId() + "): " + result.created() + " rows.");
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
      return 1;
    } catch (ErpException e) {
      System.err.println(e.getMessage());
      return 1;
    }
  }
}
