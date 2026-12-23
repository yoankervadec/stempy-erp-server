package com.lesconstructionssapete.stempyerpserver.modules.company;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupProfiles;

/**
 * Creates a company from the setup profiles it chooses (docs/ARCHITECTURE.md
 * §34). Published by the company module; the steps that write each resource
 * are every module's (ERPModule.registerSetupSteps). The generic writes take
 * their rules from route registration: the web server's, or
 * ModuleHost.registerResources for a CLI command. Checks no permission: the
 * caller decides who may create a company.
 */
public interface CompanySetupApi {

  /**
   * What a setup did: the company, the profiles applied (base first), how
   * many rows it created, the rows it skipped because the company had them
   * ("ca-tax/tax-rates[0]: GST_5"), and what it left out (warnings: a
   * permission no module declares...).
   */
  record Result(long companyId, List<String> profiles, int created, List<String> skipped, List<String> warnings) {
  }

  /** The profiles a company may choose from. */
  SetupProfiles profiles();

  /**
   * A new company ({@code company}: CompanyForm's fields) filled from
   * {@code profiles} and base, in one transaction, as {@code userId}: either
   * all of it or none. 422 for the company's fields (ALREADY_EXISTS on code),
   * UNKNOWN_PROFILE, or a profile row its resource refuses, the field named
   * {@code <profile>/<resource>[row].<field>}.
   */
  Result create(JsonNode company, List<String> profiles, long userId);

  /**
   * Adds {@code profiles} (and base) to a company that exists, in use or
   * not, in one transaction: the rows it doesn't have yet, by code; the
   * others are skipped and reported, never changed. 404 for no such company,
   * 422 NOT_A_WORKING_COMPANY for the SYSTEM company, then as create.
   */
  Result apply(long companyId, List<String> profiles, long userId);

  /** As {@link #apply(long, List, long)}, the company named by its code; 404 for no such working company. */
  Result apply(String companyCode, List<String> profiles, long userId);
}
