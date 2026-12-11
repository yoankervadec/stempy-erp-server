package com.lesconstructionssapete.stempyerpserver.platform.setup;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;

/**
 * A resource on the generic routes, written as its POST would write it
 * (docs/FOUNDATION.md F11): EntityEndpoints.create, or DocumentEndpoints.create
 * with its lines when the entity heads a registered document. References by
 * code are resolved first (SetupReferences), the lines' too.
 *
 * The rules come from route registration (the ResourceCatalog), so routes
 * must be registered: by the web server, or ModuleHost.registerResources for
 * a CLI command.
 */
public final class EntitySetupStep implements SetupStep {

  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();
  private static final TypeReference<Map<String, Object>> BODY = new TypeReference<>() {
  };

  private final String resource;
  private final EntityDefinition<?> entity;
  private final EntityEndpoints entities;
  private final DocumentEndpoints documents;

  public EntitySetupStep(String resource, EntityDefinition<?> entity, EntityEndpoints entities,
      DocumentEndpoints documents) {
    this.resource = Objects.requireNonNull(resource, "resource");
    this.entity = Objects.requireNonNull(entity, "entity");
    this.entities = Objects.requireNonNull(entities, "entities");
    this.documents = Objects.requireNonNull(documents, "documents");
  }

  @Override
  public String resource() {
    return resource;
  }

  @Override
  public void create(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
    ObjectNode body = row.deepCopy();
    SetupReferences.resolve(uow, entity, body, ctx.companyId());
    Optional<Document> document = documents.find(entity);
    if (document.isEmpty()) {
      entities.create(uow, ctx.rc(), entity, JSON.convertValue(body, BODY));
      return;
    }
    for (Document.Collection c : document.get().collections()) {
      for (JsonNode line : body.path(c.name())) {
        if (line.isObject()) {
          SetupReferences.resolve(uow, c.child(), (ObjectNode) line, ctx.companyId());
        }
      }
    }
    documents.create(uow, ctx.rc(), document.get(), JSON.convertValue(body, BODY));
  }
}
