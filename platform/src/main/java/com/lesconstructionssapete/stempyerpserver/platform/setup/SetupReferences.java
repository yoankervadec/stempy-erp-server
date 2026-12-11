package com.lesconstructionssapete.stempyerpserver.platform.setup;

import java.util.Iterator;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.write.References;

/**
 * A profile names the rows it refers to by their code, never by an id it
 * can't know (docs/FOUNDATION.md F11): {"parentId": "1000"} is the live
 * account 1000 of the company. The code is the target's title field (its
 * first unique text field: code, account number...).
 */
public final class SetupReferences {

  private SetupReferences() {
  }

  /**
   * {@code row} with each reference to another entity given as a code
   * replaced by that row's id: a field of {@code entity} holding the id of a
   * many-to-one relation's target, or declared with references(). Other
   * values are left for the write to check.
   */
  public static void resolve(UnitOfWork uow, EntityDefinition<?> entity, ObjectNode row, long companyId) {
    for (Iterator<Map.Entry<String, JsonNode>> it = row.fields(); it.hasNext();) {
      var e = it.next();
      if (!e.getValue().isTextual()) {
        continue;
      }
      Optional<? extends Field<?, ?>> field = entity.field(e.getKey());
      if (field.isEmpty() || field.get().type() != FieldType.LONG) {
        continue;
      }
      Optional<EntityDefinition<?>> target = target(entity, field.get());
      if (target.isPresent()) {
        e.setValue(row.numberNode(id(uow, target.get(), companyId, e.getKey(), e.getValue().textValue())));
      }
    }
  }

  /**
   * The id of the live {@code target} row of the company whose code is
   * {@code code}; 422 INVALID_REFERENCE on {@code field} when there is none.
   */
  public static long id(UnitOfWork uow, EntityDefinition<?> target, long companyId, String field, String code) {
    return find(uow, target, companyId, code)
        .orElseThrow(() -> ValidationFailedException.field(field, References.INVALID_REFERENCE,
            "no " + target.name() + " " + code, Validation.params("code", code)));
  }

  /** The id of the live {@code target} row of the company whose code is {@code code}, if any. */
  public static Optional<Long> find(UnitOfWork uow, EntityDefinition<?> target, long companyId, String code) {
    Field<?, ?> title = target.titleField();
    if (title.type() != FieldType.STRING) {
      throw new IllegalStateException(target.name() + " has no code a profile could name it by");
    }
    String sql = "SELECT " + target.id().column() + " FROM " + target.table() + " WHERE "
        + target.companyColumn() + " = ? AND " + title.column() + " = ?" + live(target);
    return Jdbc.queryFirst(uow, sql, rs -> rs.getLong(1), target.companyFor(companyId), code);
  }

  /** Whether the company has any live {@code entity} row (a per-company setup row). */
  public static boolean anyLive(UnitOfWork uow, EntityDefinition<?> entity, long companyId) {
    String sql = "SELECT 1 FROM " + entity.table() + " WHERE " + entity.companyColumn() + " = ?" + live(entity)
        + " LIMIT 1";
    return Jdbc.queryFirst(uow, sql, rs -> rs.getInt(1), entity.companyFor(companyId)).isPresent();
  }

  private static String live(EntityDefinition<?> entity) {
    return entity.softDeleteColumn() == null ? "" : " AND " + entity.softDeleteColumn() + " IS NULL";
  }

  private static Optional<EntityDefinition<?>> target(EntityDefinition<?> entity, Field<?, ?> field) {
    if (field.referencedEntity().isPresent()) {
      return field.referencedEntity();
    }
    for (Relation<?, ?> r : entity.relations()) {
      if (r.kind() == Relation.Kind.MANY_TO_ONE && r.foreignKey().equals(field.column())) {
        return Optional.of(r.target());
      }
    }
    return Optional.empty();
  }
}
