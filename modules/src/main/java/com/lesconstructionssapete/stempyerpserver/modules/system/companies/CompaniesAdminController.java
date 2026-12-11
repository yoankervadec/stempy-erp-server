package com.lesconstructionssapete.stempyerpserver.modules.system.companies;

import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/**
 * <pre>
 * GET  /system/setup-profiles                         {data: [{name, description, requires, resources, ...}]}
 * POST /system/companies                              {code, ..., profiles: [...]} -> 201 the setup's result
 * POST /system/companies/{id}/apply-profiles          {profiles: [...]}            -> 200 the setup's result
 * </pre>
 */
final class CompaniesAdminController {

  static final String PROFILES = "/system/setup-profiles";
  static final String COMPANIES = "/system/companies";

  private final CompaniesAdminService service;

  CompaniesAdminController(CompaniesAdminService service) {
    this.service = service;
  }

  void register(Routes routes) {
    routes.get(PROFILES, ctx -> ctx.json(Map.of("data", service.profiles(RequestContexts.require(ctx)))));
    routes.post(COMPANIES, ctx -> ctx.status(201).json(service.create(RequestContexts.require(ctx),
        JsonBodies.read(ctx, JsonNode.class))));
    routes.post(COMPANIES + "/{id}/apply-profiles", ctx -> ctx.json(service.apply(RequestContexts.require(ctx),
        RequestParams.id(ctx, "Company"), JsonBodies.read(ctx, JsonNode.class))));
  }
}
