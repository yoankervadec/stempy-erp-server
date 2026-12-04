package com.lesconstructionssapete.stempyerpserver.modules.company;

import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

import io.javalin.http.Context;

/**
 * HTTP for the company's logo (docs/API_GUIDE.md, "Company"):
 *
 * <pre>
 * GET    /company/companies/{id}/logo   the image (its own Content-Type)        company.settings.read
 * PUT    /company/companies/{id}/logo   body: the PNG or JPEG file, with its     company.settings.update
 *                                       Content-Type; 200 {contentType, width, height, bytes}
 * DELETE /company/companies/{id}/logo   204                                      company.settings.update
 * </pre>
 *
 * 404 LOGO_NOT_FOUND when there is none (GET, DELETE); another company's id is 404.
 */
public class CompanyLogoController {

  static final String PATH = "/company/companies/{id}/logo";

  private final CompanyLogoService logos;

  public CompanyLogoController(CompanyLogoService logos) {
    this.logos = logos;
  }

  public void register(Routes routes) {
    routes.get(PATH, this::get);
    routes.put(PATH, this::put);
    routes.delete(PATH, this::delete);
  }

  private void get(Context ctx) {
    CompanyLogoService.Logo logo = logos.logo(RequestContexts.require(ctx), id(ctx));
    ctx.header("Cache-Control", "private, no-cache");
    ctx.contentType(logo.contentType()).result(logo.image());
  }

  private void put(Context ctx) {
    ctx.json(logos.save(RequestContexts.require(ctx), id(ctx), ctx.contentType(), ctx.bodyAsBytes()));
  }

  private void delete(Context ctx) {
    logos.remove(RequestContexts.require(ctx), id(ctx));
    ctx.status(204);
  }

  /** Not a number: 404, as the generic routes answer. */
  private static long id(Context ctx) {
    try {
      return Long.parseLong(ctx.pathParam("id"));
    } catch (NumberFormatException e) {
      throw new ResourceNotFoundException("NOT_FOUND", "company " + ctx.pathParam("id") + " not found");
    }
  }
}
