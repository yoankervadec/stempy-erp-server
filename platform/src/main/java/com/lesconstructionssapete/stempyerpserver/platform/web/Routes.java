package com.lesconstructionssapete.stempyerpserver.platform.web;

import io.javalin.config.JavalinConfig;
import io.javalin.http.Handler;

/**
 * What a module sees when it registers its endpoints: a few verbs and nothing
 * else.
 *
 * A request in the SYSTEM company (SystemActor.COMPANY_ID) reaches only the
 * routes registered through {@link #alsoInSystemCompany()}; AuthFilter refuses
 * the others with 403 SYSTEM_COMPANY when the company is resolved
 * (FOUNDATION.md F7c). ModuleHost hands that view to the modules that serve
 * the SYSTEM company (ERPModule.servesSystemCompany) and to /meta and /home.
 */
public final class Routes {

  private final JavalinConfig config;
  private final boolean systemCompany;

  Routes(JavalinConfig config) {
    this(config, false);
  }

  private Routes(JavalinConfig config, boolean systemCompany) {
    this.config = config;
    this.systemCompany = systemCompany;
  }

  /**
   * Routes that serve nothing: for a CLI command that needs what modules
   * declare while registering their routes (the ResourceCatalog's rules and
   * documents, which the generic writes apply) without an HTTP server
   * (ModuleHost.registerResources).
   */
  public static Routes unserved() {
    return new Routes(null, false);
  }

  /** The same routes, whose handlers also serve requests in the SYSTEM company. */
  public Routes alsoInSystemCompany() {
    return systemCompany || config == null ? this : new Routes(config, true);
  }

  public Routes get(String path, Handler handler) {
    if (config != null) {
      config.routes.get(path, wrap(handler));
    }
    return this;
  }

  // Javalin 7+
  public Routes query(String path, Handler handler) {
    if (config != null) {
      config.routes.query(path, wrap(handler));
    }
    return this;
  }

  public Routes post(String path, Handler handler) {
    if (config != null) {
      config.routes.post(path, wrap(handler));
    }
    return this;
  }

  public Routes put(String path, Handler handler) {
    if (config != null) {
      config.routes.put(path, wrap(handler));
    }
    return this;
  }

  public Routes patch(String path, Handler handler) {
    if (config != null) {
      config.routes.patch(path, wrap(handler));
    }
    return this;
  }

  public Routes delete(String path, Handler handler) {
    if (config != null) {
      config.routes.delete(path, wrap(handler));
    }
    return this;
  }

  private Handler wrap(Handler handler) {
    if (!systemCompany) {
      return handler;
    }
    return ctx -> {
      RequestContexts.allowSystemCompany(ctx);
      handler.handle(ctx);
    };
  }
}
