package com.lesconstructionssapete.stempyerpserver.platform.write;

import java.util.List;

import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.query.Bind;

/**
 * The columns the server keeps, as every write fills them: the generic writes
 * (WriteBuilder) and the repositories' Insert / Update (platform.query). Each
 * method adds what the entity declares, and nothing for what it doesn't.
 */
public final class ServerColumns {

  /** live_key of a live row; NULL once deleted (docs/ARCHITECTURE.md §35.5). */
  public static final long LIVE = 1L;

  private ServerColumns() {
  }

  /**
   * An INSERT's: the version (0), the company, live_key (1), created_* and
   * updated_* (both the context's user and time). Adds column names to
   * {@code columns} and their values to {@code binds}.
   */
  public static void onInsert(EntityDefinition<?> def, WriteContext ctx, List<String> columns, List<Bind> binds) {
    if (def.versionField() != null) {
      columns.add(def.versionField().column());
      binds.add(new Bind(FieldType.LONG, 0L));
    }
    columns.add(def.companyColumn());
    binds.add(new Bind(FieldType.LONG, def.companyFor(ctx.companyId())));
    if (def.liveKeyColumn() != null) {
      columns.add(def.liveKeyColumn());
      binds.add(new Bind(FieldType.LONG, LIVE));
    }
    audit(def.createdAtColumn(), def.createdByColumn(), ctx, columns, binds);
    audit(def.updatedAtColumn(), def.updatedByColumn(), ctx, columns, binds);
  }

  /**
   * An UPDATE's: updated_* and the version + 1. Adds "column = ..." to
   * {@code sets}, and the values of its "?" to {@code binds}.
   */
  public static void onUpdate(EntityDefinition<?> def, WriteContext ctx, List<String> sets, List<Bind> binds) {
    if (def.updatedAtColumn() != null) {
      sets.add(def.updatedAtColumn() + " = ?");
      binds.add(new Bind(FieldType.INSTANT, ctx.now()));
      sets.add(def.updatedByColumn() + " = ?");
      binds.add(new Bind(FieldType.LONG, ctx.userId()));
    }
    if (def.versionField() != null) {
      String v = def.versionField().column();
      sets.add(v + " = " + v + " + 1");
    }
  }

  /**
   * A soft delete's, before onUpdate's: deleted_at and live_key cleared.
   * Refuses an entity without soft delete.
   */
  public static void onSoftDelete(EntityDefinition<?> def, WriteContext ctx, List<String> sets, List<Bind> binds) {
    if (def.softDeleteColumn() == null) {
      throw new IllegalStateException(def.name() + " has no soft-delete column");
    }
    sets.add(def.softDeleteColumn() + " = ?");
    binds.add(new Bind(FieldType.INSTANT, ctx.now()));
    sets.add(def.liveKeyColumn() + " = NULL");
  }

  private static void audit(String atColumn, String byColumn, WriteContext ctx, List<String> columns,
      List<Bind> binds) {
    if (atColumn != null) {
      columns.add(atColumn);
      binds.add(new Bind(FieldType.INSTANT, ctx.now()));
      columns.add(byColumn);
      binds.add(new Bind(FieldType.LONG, ctx.userId()));
    }
  }
}
