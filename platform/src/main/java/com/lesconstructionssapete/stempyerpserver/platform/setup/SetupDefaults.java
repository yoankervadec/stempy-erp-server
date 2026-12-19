package com.lesconstructionssapete.stempyerpserver.platform.setup;

import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.web.EntityEndpoints;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;

/**
 * A required field a profile row leaves out takes what GET {path}/new would
 * prefill it with (docs/ARCHITECTURE.md §34.8): a site's kind and country, a
 * customer's currency (the company's base currency, whatever it is). Only
 * required fields: an optional one left out keeps the meaning the create
 * gives it (a location's isSellable follows its purpose), as in the API.
 */
public final class SetupDefaults {

  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();

  private SetupDefaults() {
  }

  /** Fills {@code row} in place. */
  public static void fillRequired(UnitOfWork uow, SetupContext ctx, EntityEndpoints entities,
      EntityDefinition<?> entity, ObjectNode row) {
    for (Map.Entry<String, Object> e : entities.newRecordDefaults(uow, ctx.rc(), entity).entrySet()) {
      boolean required = entity.field(e.getKey()).map(f -> f.isRequired()).orElse(false);
      if (required && !row.has(e.getKey())) {
        row.set(e.getKey(), JSON.valueToTree(e.getValue()));
      }
    }
  }
}
