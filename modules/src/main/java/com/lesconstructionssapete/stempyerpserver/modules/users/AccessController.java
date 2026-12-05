package com.lesconstructionssapete.stempyerpserver.modules.users;

import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.lesconstructionssapete.stempyerpserver.platform.error.ErpException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;
import com.lesconstructionssapete.stempyerpserver.platform.web.ActionParam;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonBodies;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordLayout;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContexts;
import com.lesconstructionssapete.stempyerpserver.platform.web.ResourceAction;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;
import com.lesconstructionssapete.stempyerpserver.platform.web.Screen;
import com.lesconstructionssapete.stempyerpserver.platform.web.ScreenField;

import io.javalin.http.Context;

/**
 * HTTP for access administration (docs/API_GUIDE.md, "Users, roles and
 * access"):
 *
 * <pre>
 * GET    /access/permissions                every declared permission       users.role.read or users.access.read
 *
 * QUERY  /access/users                      search (generic)                users.user.read
 * GET    /access/users/{id}                 one (generic)                   users.user.read
 * GET    /access/users/{id}/history         audit entries (generic)         + audit.history.read
 * POST   /access/users                      create         201 + Location   users.user.manage
 * PATCH  /access/users/{id}                 { version, name?, isEnabled? }  users.user.manage
 * POST   /access/users/{id}/password        { password }            204     users.user.manage
 *
 * QUERY  /access/roles                      search (generic)                users.role.read
 * GET    /access/roles/{id}                 one (generic)                   users.role.read
 * GET    /access/roles/{id}/history         audit entries (generic)         + audit.history.read
 * GET    /access/roles/{id}/permissions     what the role gives             users.role.read
 * POST   /access/roles                      create         201 + Location   users.role.manage
 * PATCH  /access/roles/{id}                 { version, ..., permissions? }  users.role.manage
 *
 * GET    /access/members                    the request's company's members users.access.read
 * GET    /access/members/{userId}           one, with their permissions     users.access.read
 * PUT    /access/members/{userId}           { isEnabled?, roles?, overrides? } users.access.manage
 * </pre>
 *
 * User and role writes answer with the row as GET shows it. Neither is ever
 * deleted: disable it ({@code isEnabled: false}).
 */
public class AccessController {

  public static final String USERS = "/access/users";
  public static final String ROLES = "/access/roles";
  public static final String MEMBERS = "/access/members";

  /** Shown on a user's record (§23.9); the route checks everything again. */
  static final ResourceAction SET_PASSWORD = ResourceAction.onRecord("setPassword").post("/password")
      .permission(UserAccountService.MANAGE)
      .param(ActionParam.string("password").required().secret().maxLength(AuthService.MAX_PASSWORD_LENGTH))
      .confirm()
      .when(row -> !SystemActor.USER_NO.equalsIgnoreCase(String.valueOf(row.get("userNo"))));

  /**
   * The members screen (§23.12): not an entity, so the client builds it from
   * these texts and the GET / PUT /access/members routes.
   */
  /**
   * The company's members (§23.12). A member's fields: MemberView, and the
   * parts PUT {userId} replaces (isEnabled, roles by code, overrides as
   * permission -> GRANT / DENY); a PUT also adds a user who isn't a member yet.
   */
  static final Screen MEMBERS_SCREEN = Screen.of("member", MEMBERS).permission(MembershipService.READ)
      .capability("manage", MembershipService.MANAGE)
      .values("effect", "GRANT", "DENY")
      .fields("member",
          ScreenField.string("userNo").readOnly(),
          ScreenField.string("name").readOnly(),
          ScreenField.bool("userEnabled").readOnly(),
          ScreenField.bool("isEnabled"),
          ScreenField.string("roles").multiple().lookup(() -> Role.DEF, "code"),
          ScreenField.map("overrides", "effect"), // keys: GET /access/permissions
          ScreenField.string("permissions").multiple().readOnly())
      .writableWith("member", "manage")
      .texts("permission", "effect"); // the overrides table's columns

  private final UserAccountService users;
  private final RoleService roles;
  private final MembershipService members;
  private final EntityEndpoints entities;

  public AccessController(UserAccountService users, RoleService roles, MembershipService members,
      EntityEndpoints entities) {
    this.users = users;
    this.roles = roles;
    this.members = members;
    this.entities = entities;
  }

  public void register(Routes routes) {
    routes.get("/access/permissions", ctx -> ctx.json(Map.of("data",
        roles.declaredPermissions(RequestContexts.require(ctx)))));

    // ---- user accounts ----
    entities.register(routes, USERS, User.DEF, "users.user", EntityEndpoints.Action.READ);
    // Same path and body shape as the generic writes, so the generic UI form serves them (§23.3).
    entities.declareWrite(User.DEF, EntityEndpoints.Action.CREATE, UserAccountService.MANAGE);
    entities.declareWrite(User.DEF, EntityEndpoints.Action.UPDATE, UserAccountService.MANAGE);
    entities.action(User.DEF, SET_PASSWORD);
    entities.layout(User.DEF, RecordLayout.of(User.DEF)
        .section("general", 2, User.USER_NO, User.NAME, User.IS_ENABLED)
        .tab(RecordLayout.HISTORY));
    routes.post(USERS, ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = users.create(rc, JsonBodies.read(ctx, JsonNode.class));
      ctx.status(201).header("Location", USERS + "/" + id).json(row(rc, User.DEF, "User", id));
    });
    routes.patch(USERS + "/{id}", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = id(ctx, "User");
      try {
        users.update(rc, id, JsonBodies.read(ctx, JsonNode.class));
      } catch (ErpException e) {
        throw entities.withCurrent(e, rc, User.DEF, id); // a 409 shows the user as it is now
      }
      ctx.json(row(rc, User.DEF, "User", id));
    });
    routes.post(USERS + "/{id}/password", ctx -> {
      users.setPassword(RequestContexts.require(ctx), id(ctx, "User"), JsonBodies.read(ctx, JsonNode.class));
      ctx.status(204);
    });

    // ---- roles ----
    entities.register(routes, ROLES, Role.DEF, "users.role", EntityEndpoints.Action.READ);
    entities.declareWrite(Role.DEF, EntityEndpoints.Action.CREATE, RoleService.MANAGE);
    entities.declareWrite(Role.DEF, EntityEndpoints.Action.UPDATE, RoleService.MANAGE);
    entities.layout(Role.DEF, RecordLayout.of(Role.DEF)
        .section("general", 2, Role.CODE, Role.NAME, Role.DESCRIPTION, Role.ALL_PERMISSIONS, Role.IS_ENABLED)
        // the client's: GET / PATCH {permissions} on the role (GET /access/roles/{id}/permissions)
        .customTab("permissions", "permission", "description")
        .tab(RecordLayout.HISTORY));
    routes.get(ROLES + "/{id}/permissions", ctx -> ctx.json(roles.rolePermissions(RequestContexts.require(ctx),
        id(ctx, "Role"))));
    routes.post(ROLES, ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = roles.create(rc, JsonBodies.read(ctx, JsonNode.class));
      ctx.status(201).header("Location", ROLES + "/" + id).json(row(rc, Role.DEF, "Role", id));
    });
    routes.patch(ROLES + "/{id}", ctx -> {
      RequestContext rc = RequestContexts.require(ctx);
      long id = id(ctx, "Role");
      try {
        roles.update(rc, id, JsonBodies.read(ctx, JsonNode.class));
      } catch (ErpException e) {
        throw entities.withCurrent(e, rc, Role.DEF, id);
      }
      ctx.json(row(rc, Role.DEF, "Role", id));
    });

    // ---- the request's company's members ----
    entities.screen(MEMBERS_SCREEN);
    routes.get(MEMBERS, ctx -> ctx.json(Map.of("data", members.list(RequestContexts.require(ctx)))));
    routes.get(MEMBERS + "/{id}", ctx -> ctx.json(members.get(RequestContexts.require(ctx), id(ctx, "User"))));
    routes.put(MEMBERS + "/{id}", ctx -> ctx.json(members.put(RequestContexts.require(ctx), id(ctx, "User"),
        JsonBodies.read(ctx, JsonNode.class))));
  }

  private Object row(RequestContext rc, EntityDefinition<?> entity, String what, long id) {
    return entities.read(rc, entity, id)
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", what + " " + id + " not found"));
  }

  /** A non-numeric id can't exist: 404, like a missing one. */
  private static long id(Context ctx, String what) {
    String raw = ctx.pathParam("id");
    try {
      return Long.parseLong(raw);
    } catch (NumberFormatException e) {
      throw new ResourceNotFoundException("NOT_FOUND", what + " " + raw + " not found");
    }
  }
}
