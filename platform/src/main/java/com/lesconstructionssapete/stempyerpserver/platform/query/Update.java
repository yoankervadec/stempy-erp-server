package com.lesconstructionssapete.stempyerpserver.platform.query;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Condition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * A typed UPDATE of one entity's live rows, as a write by the server: the
 * version moves on and updated_at / updated_by are set from the
 * WriteContext, when the entity has them. Like Select, it is limited to the
 * context's company and, on a soft-deleted table, to live rows.
 *
 * <pre>
 * Update.of(ProductBarcode.DEF)
 *     .set(ProductBarcode.IS_PRIMARY, true)
 *     .where(ProductBarcode.DEF.id().eq(id))
 *     .run(uow, ctx);
 *
 * Update.softDelete(ProductBarcode.DEF).where(ProductBarcode.DEF.id().eq(id)).run(uow, ctx);
 * </pre>
 *
 * It publishes no EntityChanged and writes no audit entry: the caller
 * records what it changed, as with hand-written SQL. A condition is
 * required, so a forgotten one can't change every row of the company.
 *
 * Not thread-safe; build one per use.
 */
public final class Update<E> {

  private record Assignment<E, V>(Field<E, V> field, V value) {
  }

  private final EntityDefinition<E> def;
  private final boolean softDelete;
  private final Map<Field<E, ?>, Assignment<E, ?>> assignments = new LinkedHashMap<>();
  private final List<Condition<E>> where = new ArrayList<>();

  private Update(EntityDefinition<E> def, boolean softDelete) {
    this.def = Objects.requireNonNull(def, "def");
    this.softDelete = softDelete;
  }

  public static <E> Update<E> of(EntityDefinition<E> def) {
    return new Update<>(def, false);
  }

  /**
   * Soft-deletes the matching live rows: deleted_at is set and live_key
   * cleared (docs/ARCHITECTURE.md §35.5), plus what any update writes.
   */
  public static <E> Update<E> softDelete(EntityDefinition<E> def) {
    if (def.softDeleteColumn() == null) {
      throw new IllegalStateException(def.name() + " has no soft delete");
    }
    return new Update<>(def, true);
  }

  /**
   * Sets a field; null writes NULL. Not the id, the version or the audit and
   * soft-delete columns, which the server keeps.
   */
  public <V> Update<E> set(Field<E, V> field, V value) {
    if (def.isHousekeeping(field) || field.column().equals(def.companyColumn())) {
      throw new IllegalArgumentException(def.name() + "." + field.name() + " is kept by the server");
    }
    assignments.put(field, new Assignment<>(field, value));
    return this;
  }

  /** Adds a condition; several are ANDed. */
  public Update<E> where(Condition<E> condition) {
    where.add(Objects.requireNonNull(condition, "condition"));
    return this;
  }

  /** The number of rows changed. */
  public int run(UnitOfWork uow, WriteContext ctx) {
    return statement(ctx).update(uow);
  }

  Statement statement(WriteContext ctx) {
    if (where.isEmpty()) {
      throw new IllegalStateException("UPDATE " + def.table() + " needs a condition");
    }
    if (assignments.isEmpty() && !softDelete) {
      throw new IllegalStateException("UPDATE " + def.table() + " sets nothing");
    }
    List<String> sets = new ArrayList<>();
    List<Bind> binds = new ArrayList<>();
    for (Assignment<E, ?> a : assignments.values()) {
      sets.add(a.field().column() + " = ?");
      binds.add(new Bind(a.field().type(), a.value()));
    }
    Instant now = ctx.now();
    if (softDelete) {
      sets.add(def.softDeleteColumn() + " = ?");
      binds.add(new Bind(FieldType.INSTANT, now));
      sets.add(def.liveKeyColumn() + " = NULL");
    }
    if (def.updatedAtColumn() != null) {
      sets.add(def.updatedAtColumn() + " = ?");
      binds.add(new Bind(FieldType.INSTANT, now));
      sets.add(def.updatedByColumn() + " = ?");
      binds.add(new Bind(FieldType.LONG, ctx.userId()));
    }
    if (def.versionField() != null) {
      String v = def.versionField().column();
      sets.add(v + " = " + v + " + 1");
    }

    StringBuilder sql = new StringBuilder("UPDATE ").append(def.table())
        .append(" SET ").append(String.join(", ", sets))
        .append(" WHERE ").append(def.companyColumn()).append(" = ?");
    binds.add(new Bind(FieldType.LONG, def.companyFor(ctx.companyId())));
    if (def.softDeleteColumn() != null) {
      sql.append(" AND ").append(def.softDeleteColumn()).append(" IS NULL");
    }
    for (Condition<E> c : where) {
      sql.append(" AND ").append(Statement.render(c, binds));
    }
    return new Statement(sql.toString(), binds);
  }
}
