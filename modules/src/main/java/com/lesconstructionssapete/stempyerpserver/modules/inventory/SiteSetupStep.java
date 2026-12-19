package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupContext;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupDefaults;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupReferences;
import com.lesconstructionssapete.stempyerpserver.platform.setup.SetupStep;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;

/**
 * A profile's sites.json (docs/ARCHITECTURE.md §34.8): a site as POST
 * /inventory/sites takes it, with its {@code locations} (each as POST
 * /inventory/locations takes it, without siteId) and its
 * {@code defaultLocationId} given as the code of one of them. A site's
 * default location must be one of its own, so the site is created, then its
 * locations, then the site is changed to point at its default: three
 * ordinary writes, each with its rules and audit entry.
 *
 * A site is known by its code; a site the company has is skipped whole, its
 * locations included. A required field the site or a location leaves out
 * takes its new-record default (SetupDefaults): kind STORE, country CA,
 * purpose STOCK.
 */
final class SiteSetupStep implements SetupStep {

  static final String RESOURCE = "sites";
  static final String LOCATIONS = "locations";

  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();
  private static final TypeReference<Map<String, Object>> BODY = new TypeReference<>() {
  };

  private final EntityEndpoints entities;

  SiteSetupStep(EntityEndpoints entities) {
    this.entities = entities;
  }

  @Override
  public String resource() {
    return RESOURCE;
  }

  @Override
  public Optional<String> existing(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
    JsonNode code = row.get(Site.CODE.name());
    return code == null || !code.isTextual() ? Optional.empty()
        : SetupReferences.find(uow, Site.DEF, ctx.companyId(), code.textValue()).map(id -> code.textValue());
  }

  @Override
  public void create(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
    ObjectNode site = row.deepCopy();
    JsonNode locations = site.remove(LOCATIONS);
    JsonNode defaultLocation = site.remove(Site.DEFAULT_LOCATION_ID.name());
    if (locations != null && !locations.isArray()) {
      throw ValidationFailedException.field(LOCATIONS, "INVALID_VALUE", "must be a list of locations");
    }
    if (defaultLocation != null && !defaultLocation.isNull() && !defaultLocation.isTextual()) {
      throw ValidationFailedException.field(Site.DEFAULT_LOCATION_ID.name(), "INVALID_VALUE",
          "must be the code of one of the site's locations");
    }
    SetupDefaults.fillRequired(uow, ctx, entities, Site.DEF, site);
    long siteId = entities.create(uow, ctx.rc(), Site.DEF, JSON.convertValue(site, BODY));

    Long defaultId = null;
    int i = 0;
    for (JsonNode node : locations == null ? List.<JsonNode>of() : locations) {
      String at = LOCATIONS + "[" + i++ + "]";
      if (!node.isObject()) {
        throw ValidationFailedException.field(at, "INVALID_VALUE", "must be a location");
      }
      ObjectNode location = node.deepCopy();
      location.put(Location.SITE_ID.name(), siteId);
      long id;
      try {
        SetupDefaults.fillRequired(uow, ctx, entities, Location.DEF, location);
        id = entities.create(uow, ctx.rc(), Location.DEF, JSON.convertValue(location, BODY));
      } catch (ValidationFailedException e) {
        throw located(at, e);
      }
      if (defaultLocation != null && defaultLocation.isTextual()
          && defaultLocation.textValue().equals(node.path(Location.CODE.name()).asText(null))) {
        defaultId = id;
      }
    }
    if (defaultLocation != null && defaultLocation.isTextual()) {
      if (defaultId == null) {
        throw ValidationFailedException.field(Site.DEFAULT_LOCATION_ID.name(), "INVALID_REFERENCE",
            "must be the code of one of the site's locations");
      }
      entities.update(uow, ctx.rc(), Site.DEF, siteId, Map.of(Site.DEFAULT_LOCATION_ID.name(), defaultId));
    }
  }

  private static ValidationFailedException located(String at, ValidationFailedException e) {
    List<FieldError> errors = e.fieldErrors().stream()
        .map(fe -> new FieldError(fe.field() == null || fe.field().isEmpty() ? at : at + "." + fe.field(),
            fe.code(), fe.message(), fe.params()))
        .toList();
    return errors.isEmpty() ? ValidationFailedException.field(at, e.code(), e.getMessage())
        : new ValidationFailedException(e.getMessage(), errors);
  }
}
