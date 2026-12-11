package com.lesconstructionssapete.stempyerpserver.modules.system.companies;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanySetupApi;
import com.lesconstructionssapete.stempyerpserver.platform.error.ForbiddenException;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import com.lesconstructionssapete.stempyerpserver.platform.setup.CompanySetupSteps;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupProfiles;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupStep;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Install administration of companies (CompaniesAdminModule): checks the
 * request is in the SYSTEM company and holds the permission there, then
 * hands the work to CompanySetupApi, which writes as the caller.
 */
public class CompaniesAdminService {

  public static final String CREATE = "system.company.create";
  public static final String SET_UP = "system.company.setUp";

  /** The body field naming the profiles; every other field of a create is the company's. */
  static final String PROFILES = "profiles";

  /** A profile as the client offers it: its text in the caller's language, and the resources it fills. */
  public record ProfileView(String name, String description, List<String> requires, List<String> resources,
      boolean alwaysApplied) {
  }

  private final CompanySetupApi setup;
  private final CompanySetupSteps steps;
  private final PermissionChecker permissions;

  public CompaniesAdminService(CompanySetupApi setup, CompanySetupSteps steps, PermissionChecker permissions) {
    this.setup = setup;
    this.steps = steps;
    this.permissions = permissions;
  }

  /** Every profile, base first; for whoever may create or set up a company. */
  public List<ProfileView> profiles(RequestContext rc) {
    requireSystemCompany(rc);
    if (!permissions.has(rc, CREATE)) {
      permissions.require(rc, SET_UP);
    }
    SetupProfiles profiles = setup.profiles();
    List<ProfileView> out = new ArrayList<>();
    for (SetupProfiles.Profile p : profiles.all()) {
      List<String> resources = new ArrayList<>();
      for (SetupStep step : steps.all()) {
        if (!profiles.rows(p, step.resource(), rc.language()).isEmpty()) {
          resources.add(step.resource());
        }
      }
      out.add(new ProfileView(p.name(), p.description(rc.language()), p.requires(), resources,
          p.name().equals(SetupProfiles.BASE)));
    }
    return out;
  }

  /** A new company: the company's fields and {@code profiles} in one body. */
  public CompanySetupApi.Result create(RequestContext rc, JsonNode body) {
    requireSystemCompany(rc);
    permissions.require(rc, CREATE);
    ObjectNode company = object(body).deepCopy();
    List<String> chosen = profiles(company.remove(PROFILES));
    return setup.create(company, chosen, rc.userId());
  }

  /** {@code profiles} added to company {@code companyId}: what it lacks, by code. */
  public CompanySetupApi.Result apply(RequestContext rc, long companyId, JsonNode body) {
    requireSystemCompany(rc);
    permissions.require(rc, SET_UP);
    ObjectNode o = object(body);
    Validation v = Validation.check();
    for (Iterator<String> it = o.fieldNames(); it.hasNext();) {
      String f = it.next();
      if (!f.equals(PROFILES)) {
        v.add(f, "UNKNOWN_FIELD", "unknown field '" + f + "'");
      }
    }
    if (o.get(PROFILES) == null) {
      v.add(PROFILES, "REQUIRED", "is required");
    }
    v.throwIfInvalid();
    return setup.apply(companyId, profiles(o.get(PROFILES)), rc.userId());
  }

  private static void requireSystemCompany(RequestContext rc) {
    if (rc.companyId() != SystemActor.COMPANY_ID) {
      throw new ForbiddenException("SYSTEM_COMPANY_REQUIRED",
          "Companies are created and set up in the SYSTEM company (X-Company-Id: " + SystemActor.COMPANY_ID + ")");
    }
  }

  private static ObjectNode object(JsonNode body) {
    if (body == null || !body.isObject()) {
      throw new ValidationFailedException("The body must be a JSON object");
    }
    return (ObjectNode) body;
  }

  /** The profile names a body gives: absent is none (base only); otherwise a list of texts. */
  private static List<String> profiles(JsonNode node) {
    List<String> out = new ArrayList<>();
    if (node == null || node.isNull()) {
      return out;
    }
    if (!node.isArray()) {
      throw ValidationFailedException.field(PROFILES, "INVALID_TYPE", "must be a list of profile names");
    }
    for (JsonNode n : node) {
      if (!n.isTextual()) {
        throw ValidationFailedException.field(PROFILES, "INVALID_TYPE", "must be a list of profile names");
      }
      out.add(n.textValue());
    }
    return out;
  }
}
