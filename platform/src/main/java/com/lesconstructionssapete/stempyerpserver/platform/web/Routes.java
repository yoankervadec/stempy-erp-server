package com.lesconstructionssapete.stempyerpserver.platform.web;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import io.javalin.config.JavalinConfig;
import io.javalin.http.Handler;

/**
 * What a module sees when it registers its endpoints: a few verbs and nothing
 * else.
 *
 * A request in the SYSTEM company (SystemActor.COMPANY_ID) reaches only the
 * routes registered through {@link #alsoInSystemCompany()}; AuthFilter refuses
 * the others with 403 SYSTEM_COMPANY when the company is resolved
 * (docs/ARCHITECTURE.md §16.7). ModuleHost hands that view to the modules that serve
 * the SYSTEM company (ERPModule.servesSystemCompany) and to /meta and /home.
 *
 * Every route registered is recorded ({@link #registered()}), so a test can
 * call each one and check that it asks for a permission (docs/ARCHITECTURE.md §16.4).
 */
public final class Routes {

  /** One registered route: its HTTP method and Javalin path, and whether it also serves the SYSTEM company. */
  public record Route(String method, String path, boolean systemCompany) {
  }

  private final JavalinConfig config;
  private final boolean systemCompany;
  private final List<Route> registered; // shared by every view of the same server

  Routes(JavalinConfig config) {
    this(config, false, new ArrayList<>());
  }

  private Routes(JavalinConfig config, boolean systemCompany, List<Route> registered) {
    this.config = config;
    this.systemCompany = systemCompany;
    this.registered = registered;
  }

  /**
   * Routes that serve nothing: for a CLI command that needs what modules
   * declare while registering their routes (the ResourceCatalog's rules and
   * documents, which the generic writes apply) without an HTTP server
   * (ModuleHost.registerResources).
   */
  public static Routes unserved() {
    return new Routes(null, false, new ArrayList<>());
  }

  /** The same routes, whose handlers also serve requests in the SYSTEM company. */
  public Routes alsoInSystemCompany() {
    return systemCompany || config == null ? this : new Routes(config, true, registered);
  }

  public Routes get(String path, Handler handler) {
    if (config != null) {
      config.routes.get(path, wrap(handler));
      record("GET", path);
    }
    return this;
  }

  // Javalin 7+
  public Routes query(String path, Handler handler) {
    if (config != null) {
      config.routes.query(path, wrap(handler));
      record("QUERY", path);
    }
    return this;
  }

  public Routes post(String path, Handler handler) {
    if (config != null) {
      config.routes.post(path, wrap(handler));
      record("POST", path);
    }
    return this;
  }

  public Routes put(String path, Handler handler) {
    if (config != null) {
      config.routes.put(path, wrap(handler));
      record("PUT", path);
    }
    return this;
  }

  public Routes patch(String path, Handler handler) {
    if (config != null) {
      config.routes.patch(path, wrap(handler));
      record("PATCH", path);
    }
    return this;
  }

  public Routes delete(String path, Handler handler) {
    if (config != null) {
      config.routes.delete(path, wrap(handler));
      record("DELETE", path);
    }
    return this;
  }

  /** Every route registered so far, through this view or any other of the same server, in order. */
  public List<Route> registered() {
    return Collections.unmodifiableList(registered);
  }

  private void record(String method, String path) {
    registered.add(new Route(method, path, systemCompany));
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
