package com.lesconstructionssapete.stempyerpserver.modules.company;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupProfiles;

/**
 * Creates a company from the setup profiles it chooses (docs/FOUNDATION.md
 * F11). Published by the company module; the steps that write each resource
 * are every module's (ERPModule.registerSetupSteps). The generic writes take
 * their rules from route registration: the web server's, or
 * ModuleHost.registerResources for a CLI command. Checks no permission: the
 * caller decides who may create a company.
 */
public interface CompanySetupApi {

  /** What a setup did: the company, the profiles applied (base first), and what was left out. */
  record Result(long companyId, List<String> profiles, List<String> warnings) {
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
   * Fills a company that exists but holds none of the profiles' rows yet (a
   * company inserted by hand, the tests' companies), as create does after
   * inserting it. Applying a profile to a company already in use (skipping
   * the rows it has) is F11b.
   */
  Result setUp(long companyId, List<String> profiles, long userId);
}
