package com.lesconstructionssapete.stempyerpserver.platform.write;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.DataAccessException;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.query.Bind;

/**
 * What a row may point at (docs/FOUNDATION.md F5): a live row of the same
 * company, and an enabled one unless the row already pointed at it. The
 * generic writes check every many-to-one reference with it (WriteExecutor);
 * hand-written writes call it for the references they write, so the rule and
 * its codes are the same everywhere:
 *
 * - no such live row in the company: INVALID_REFERENCE;
 * - a disabled row, newly chosen: DISABLED. One the row already held stays
 * valid, as it does on a posted document.
 *
 * A module may still refuse more (a disabled account at posting, a reason code
 * on every save) under its own code: that is its rule, on top of this one.
 */
public final class References {

  /** What a reference points at. */
  public enum State {
    /** A live, enabled row of the company (or one with no enabled flag). */
    LIVE,
    /** A live row of the company whose enabled flag is false. */
    DISABLED,
    /** No live row with that id in the company. */
    MISSING
  }

  public static final String INVALID_REFERENCE = "INVALID_REFERENCE";
  public static final String DISABLED = "DISABLED";

  private References() {
  }

  /** The state of {@code target} row {@code id} for {@code companyId}. */
  public static State state(UnitOfWork uow, EntityDefinition<?> target, Object id, long companyId) {
    Objects.requireNonNull(id, "id");
    String enabled = target.enabledField().map(f -> f.column()).orElse(null);
    StringBuilder sql = new StringBuilder("SELECT ").append(enabled == null ? "TRUE" : enabled)
        .append(" FROM ").append(target.table()).append(" WHERE ").append(target.id().column()).append(" = ?");
    List<Bind> binds = new ArrayList<>(List.of(new Bind(FieldType.LONG, id)));
    if (target.companyColumn() != null) {
      sql.append(" AND ").append(target.companyColumn()).append(" = ?");
      binds.add(new Bind(FieldType.LONG, companyId));
    }
    sql.append(target.onlyWhereNullSql(null));
    if (target.softDeleteColumn() != null) {
      sql.append(" AND ").append(target.softDeleteColumn()).append(" IS NULL");
    }
    try (PreparedStatement ps = uow.connection().prepareStatement(sql.toString())) {
      int index = 1;
      for (Bind b : binds) {
        b.apply(ps, index++);
      }
      try (ResultSet rs = ps.executeQuery()) {
        if (!rs.next()) {
          return State.MISSING;
        }
        return rs.getBoolean(1) ? State.LIVE : State.DISABLED;
      }
    } catch (SQLException e) {
      throw new DataAccessException(e);
    }
  }

  /**
   * The error for writing {@code newId} to {@code field}, a reference to
   * {@code target}, where the row held {@code oldId} before (null for a new
   * row); empty when the reference is fine or {@code newId} is null.
   */
  public static Optional<FieldError> check(UnitOfWork uow, EntityDefinition<?> target, String field, Object newId,
      Object oldId, long companyId) {
    if (newId == null) {
      return Optional.empty();
    }
    return switch (state(uow, target, newId, companyId)) {
      case LIVE -> Optional.empty();
      case MISSING -> Optional.of(missing(field));
      case DISABLED -> sameId(newId, oldId) ? Optional.empty() : Optional.of(disabled(field));
    };
  }

  public static FieldError missing(String field) {
    return new FieldError(field, INVALID_REFERENCE, "does not exist");
  }

  public static FieldError disabled(String field) {
    return new FieldError(field, DISABLED, "is disabled");
  }

  private static boolean sameId(Object a, Object b) {
    if (a instanceof Number x && b instanceof Number y) {
      return x.longValue() == y.longValue();
    }
    return Objects.equals(a, b);
  }
}
