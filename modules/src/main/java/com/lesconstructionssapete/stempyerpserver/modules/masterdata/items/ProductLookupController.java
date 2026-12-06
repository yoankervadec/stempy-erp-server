package com.lesconstructionssapete.stempyerpserver.modules.masterdata.items;

import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestParams;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;

/** GET /masterdata/products/lookup?code=... : a scanned or typed code's product (ProductLookupService). */
public class ProductLookupController {

  static final String PATH = "/masterdata/products/lookup";

  private final ProductLookupService service;

  ProductLookupController(ProductLookupService service) {
    this.service = service;
  }

  void register(Routes routes) {
    routes.get(PATH, ctx -> ctx.json(service.lookup(RequestContexts.require(ctx),
        RequestParams.optionalString(ctx, "code"))));
  }
}
