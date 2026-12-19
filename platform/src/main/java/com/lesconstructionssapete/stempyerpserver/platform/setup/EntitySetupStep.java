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
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.web.Document;
import com.lesconstructionssapete.stempyerpserver.platform.web.DocumentEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;

/**
 * A resource on the generic routes, written as its POST would write it
 * (docs/ARCHITECTURE.md §34): EntityEndpoints.create, or DocumentEndpoints.create
 * with its lines when the entity heads a registered document. References by
 * code are resolved first (SetupReferences), the lines' too; a required
 * field the row leaves out takes its new-record default (SetupDefaults).
 *
 * A row exists when the company has a live row with its code (the entity's
 * title field, which must be a unique text), or, for a per-company setup
 * row (onePerCompany), any live row.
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
  /** The field a row is known by; null for one row per company. */
  private final Field<?, ?> key;

  /** Rows known by their code: the entity's title field, a unique text. */
  public EntitySetupStep(String resource, EntityDefinition<?> entity, EntityEndpoints entities,
      DocumentEndpoints documents) {
    this(resource, entity, entities, documents, entity.titleField());
    if (key.type() != FieldType.STRING || !key.isUnique()) {
      throw new IllegalArgumentException(resource + ": " + entity.name()
          + " has no unique code to know its rows by; use onePerCompany for a setup row");
    }
  }

  private EntitySetupStep(String resource, EntityDefinition<?> entity, EntityEndpoints entities,
      DocumentEndpoints documents, Field<?, ?> key) {
    this.resource = Objects.requireNonNull(resource, "resource");
    this.entity = Objects.requireNonNull(entity, "entity");
    this.entities = Objects.requireNonNull(entities, "entities");
    this.documents = Objects.requireNonNull(documents, "documents");
    this.key = key;
  }

  /** A company's one setup row (sales-setup, inventory-setup): it exists once the company has any. */
  public static EntitySetupStep onePerCompany(String resource, EntityDefinition<?> entity, EntityEndpoints entities,
      DocumentEndpoints documents) {
    return new EntitySetupStep(resource, entity, entities, documents, null);
  }

  @Override
  public String resource() {
    return resource;
  }

  @Override
  public Optional<String> existing(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
    if (key == null) {
      return SetupReferences.anyLive(uow, entity, ctx.companyId()) ? Optional.of(entity.name()) : Optional.empty();
    }
    JsonNode code = row.get(key.name());
    if (code == null || !code.isTextual()) {
      return Optional.empty();
    }
    return SetupReferences.find(uow, entity, ctx.companyId(), code.textValue()).map(id -> code.textValue());
  }

  @Override
  public void create(UnitOfWork uow, SetupContext ctx, ObjectNode row) {
    ObjectNode body = row.deepCopy();
    SetupDefaults.fillRequired(uow, ctx, entities, entity, body);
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
