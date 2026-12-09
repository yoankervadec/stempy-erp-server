package com.lesconstructionssapete.stempyerpserver.platform.write;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.lesconstructionssapete.stempyerpserver.platform.db.DataAccessException;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ValidationFailedException;
import com.lesconstructionssapete.stempyerpserver.platform.query.Bind;

/**
 * Runs SQLWrites in the caller's transaction, after the checks that need the
 * database:
 *
 * - unique fields: no other live row of the company has the value (422
 * ALREADY_EXISTS);
 * - references: a value written to a many-to-one relation's foreign key points
 * at a live row of the SAME company (422 INVALID_REFERENCE), so a client can't
 * link to another company's data, and at an enabled one unless the row
 * already pointed at it (422 DISABLED; References, docs/FOUNDATION.md F5);
 * - rounded money: an amount has at most its currency's decimals (422
 * TOO_MANY_DECIMALS), the currency taken from the written values, the stored
 * row or its parent (docs/ARCHITECTURE.md §5.4).
 *
 * The database constraints stay the final guard (a concurrent insert of the
 * same code); ErrorTranslator turns their violations into 409 / 422.
 */
public final class WriteExecutor {

  private final MoneyCurrencies currencies;

  /** For entities without rounded money fields. */
  public WriteExecutor() {
    this(MoneyCurrencies.none());
  }

  public WriteExecutor(MoneyCurrencies currencies) {
    this.currencies = Objects.requireNonNull(currencies, "currencies");
  }

  /** Returns the generated id. */
  public <E> long insert(UnitOfWork uow, SQLWrite<E> insert, long companyId) {
    check(uow, insert, companyId, null);
    try (PreparedStatement ps = uow.connection().prepareStatement(insert.sql(), Statement.RETURN_GENERATED_KEYS)) {
      bindAll(ps, insert.binds());
      ps.executeUpdate();
      try (ResultSet keys = ps.getGeneratedKeys()) {
        if (!keys.next()) {
          throw new IllegalStateException("No generated id for " + insert.entity().name());
        }
        return keys.getLong(1);
      }
    } catch (SQLException e) {
      throw new DataAccessException(e);
    }
  }

  /**
   * 404 if the row doesn't exist (for this company), 409 if its version moved
   * on.
   *
   * @return the values the changed fields had before, read under a row lock
   *         (empty for a soft delete, which changes no client field)
   */
  public <E> Map<Field<E, ?>, Object> update(UnitOfWork uow, SQLWrite<E> update, long id, long companyId) {
    check(uow, update, companyId, id);
    try {
      Map<Field<E, ?>, Object> before = before(uow, update);
      int changed;
      try (PreparedStatement ps = uow.connection().prepareStatement(update.sql())) {
        bindAll(ps, update.binds());
        changed = ps.executeUpdate();
      }
      if (changed == 1) {
        return before;
      }
      String entity = update.entity().name();
      if (exists(uow, update.existsSql(), update.existsBinds())) {
        throw new ConflictException("VERSION_CONFLICT", entity + " was changed by someone else; reload and retry");
      }
      throw new ResourceNotFoundException("NOT_FOUND", entity + " not found");
    } catch (SQLException e) {
      throw new DataAccessException(e);
    }
  }

  /** Locks the row and reads the current values of the fields being changed; empty if no such row. */
  private static <E> Map<Field<E, ?>, Object> before(UnitOfWork uow, SQLWrite<E> update) throws SQLException {
    if (update.beforeSql() == null) {
      return Map.of();
    }
    try (PreparedStatement ps = uow.connection().prepareStatement(update.beforeSql())) {
      bindAll(ps, update.beforeBinds());
      try (ResultSet rs = ps.executeQuery()) {
        if (!rs.next()) {
          return Map.of(); // the UPDATE finds nothing either: 404
        }
        Map<Field<E, ?>, Object> values = new LinkedHashMap<>();
        for (Field<E, ?> f : update.values().keySet()) {
          values.put(f, f.type().read(rs, f.column()));
        }
        return values;
      }
    }
  }

  // ---- checks ----

  private <E> void check(UnitOfWork uow, SQLWrite<E> write, long companyId, Long excludeId) {
    EntityDefinition<E> def = write.entity();
    List<FieldError> errors = new ArrayList<>();
    try {
      for (Map.Entry<Field<E, ?>, Object> e : write.values().entrySet()) {
        Field<E, ?> f = e.getKey();
        Object value = e.getValue();
        if (value == null) {
          continue;
        }
        if (f.isUnique() && taken(uow, def, f, value, companyId, excludeId)) {
          errors.add(new FieldError(f.name(), "ALREADY_EXISTS", "is already used"));
        }
        for (Relation<E, ?> r : def.relations()) {
          if (r.kind() != Relation.Kind.MANY_TO_ONE || !r.foreignKey().equals(f.column())) {
            continue;
          }
          switch (References.state(uow, r.target(), value, companyId)) {
            case LIVE -> {
            }
            case MISSING -> errors.add(References.missing(f.name()));
            // A disabled row the row already pointed at stays valid; only a new choice is refused.
            case DISABLED -> {
              if (excludeId == null || !value.equals(stored(uow, def, f, excludeId, companyId))) {
                errors.add(References.disabled(f.name()));
              }
            }
          }
        }
      }
      checkRounded(uow, write, companyId, excludeId, errors);
    } catch (SQLException e) {
      throw new DataAccessException(e);
    }
    if (!errors.isEmpty()) {
      throw new ValidationFailedException("Validation failed", errors);
    }
  }

  /**
   * Each rounded money field whose amount or currency key is written: the
   * amount (written, else stored) has at most the currency's decimals. A
   * missing amount or an unknown currency is left to the other checks.
   */
  private <E> void checkRounded(UnitOfWork uow, SQLWrite<E> write, long companyId, Long id,
      List<FieldError> errors) throws SQLException {
    EntityDefinition<E> def = write.entity();
    Map<Field<E, ?>, Object> values = write.values();
    Map<Field<E, ?>, Object> stored = null;
    for (Field<E, ?> f : def.fields()) {
      if (!f.isRounded()) {
        continue;
      }
      Field<E, ?> key = def.currencyKey(f).orElse(null);
      boolean amountWritten = values.containsKey(f);
      boolean keyWritten = key != null && values.containsKey(key);
      if (!amountWritten && !keyWritten) {
        continue;
      }
      if (stored == null && id != null && (!amountWritten || (key != null && !keyWritten))) {
        stored = storedMoney(uow, def, id, companyId);
      }
      Object amount = amountWritten ? values.get(f) : stored == null ? null : stored.get(f);
      if (!(amount instanceof BigDecimal a)) {
        continue;
      }
      Object keyValue = key == null ? null : keyWritten ? values.get(key) : stored == null ? null : stored.get(key);
      currencies.of(uow, def, f, keyValue, companyId)
          .filter(c -> MoneyCurrencies.tooPrecise(a, c))
          .ifPresent(c -> errors.add(MoneyCurrencies.tooManyDecimals(f.name(), c)));
    }
  }

  /** The stored values of the row's rounded money fields and their currency keys; empty if no such row. */
  private static <E> Map<Field<E, ?>, Object> storedMoney(UnitOfWork uow, EntityDefinition<E> def, long id,
      long companyId) throws SQLException {
    List<Field<E, ?>> needed = new ArrayList<>();
    for (Field<E, ?> f : def.fields()) {
      if (f.isRounded()) {
        needed.add(f);
        def.currencyKey(f).filter(k -> !needed.contains(k)).ifPresent(needed::add);
      }
    }
    StringBuilder sql = new StringBuilder("SELECT ")
        .append(String.join(", ", needed.stream().map(Field::column).toList()))
        .append(" FROM ").append(def.table()).append(" WHERE ").append(def.id().column()).append(" = ?");
    List<Bind> binds = new ArrayList<>(List.of(new Bind(FieldType.LONG, id)));
    if (def.companyColumn() != null) {
      sql.append(" AND ").append(def.companyColumn()).append(" = ?");
      binds.add(new Bind(FieldType.LONG, companyId));
    }
    sql.append(def.onlyWhereNullSql(null));
    try (PreparedStatement ps = uow.connection().prepareStatement(sql.toString())) {
      bindAll(ps, binds);
      try (ResultSet rs = ps.executeQuery()) {
        Map<Field<E, ?>, Object> out = new LinkedHashMap<>();
        if (rs.next()) {
          for (Field<E, ?> f : needed) {
            out.put(f, f.type().read(rs, f.column()));
          }
        }
        return out;
      }
    }
  }

  /** Live rows only: the database's unique key ends with live_key, NULL on a deleted row. */
  private static <E> boolean taken(UnitOfWork uow, EntityDefinition<E> def, Field<E, ?> f, Object value,
      long companyId, Long excludeId) throws SQLException {
    StringBuilder sql = new StringBuilder("SELECT 1 FROM ").append(def.table())
        .append(" WHERE ").append(f.column()).append(" = ?");
    List<Bind> binds = new ArrayList<>(List.of(new Bind(f.type(), value)));
    if (def.companyColumn() != null) {
      sql.append(" AND ").append(def.companyColumn()).append(" = ?");
      binds.add(new Bind(FieldType.LONG, companyId));
    }
    sql.append(def.onlyWhereNullSql(null));
    if (def.liveKeyColumn() != null) {
      sql.append(" AND ").append(def.liveKeyColumn()).append(" IS NOT NULL");
    }
    if (excludeId != null) {
      sql.append(" AND ").append(def.id().column()).append(" <> ?");
      binds.add(new Bind(FieldType.LONG, excludeId));
    }
    return exists(uow, sql + " LIMIT 1", binds);
  }

  /** The stored value of one field of the row being updated; null if no such row. */
  private static <E> Object stored(UnitOfWork uow, EntityDefinition<E> def, Field<E, ?> f, long id, long companyId)
      throws SQLException {
    StringBuilder sql = new StringBuilder("SELECT ").append(f.column()).append(" FROM ").append(def.table())
        .append(" WHERE ").append(def.id().column()).append(" = ?");
    List<Bind> binds = new ArrayList<>(List.of(new Bind(FieldType.LONG, id)));
    if (def.companyColumn() != null) {
      sql.append(" AND ").append(def.companyColumn()).append(" = ?");
      binds.add(new Bind(FieldType.LONG, companyId));
    }
    sql.append(def.onlyWhereNullSql(null));
    try (PreparedStatement ps = uow.connection().prepareStatement(sql.toString())) {
      bindAll(ps, binds);
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next() ? f.type().read(rs, f.column()) : null;
      }
    }
  }

  private static boolean exists(UnitOfWork uow, String sql, List<Bind> binds) throws SQLException {
    try (PreparedStatement ps = uow.connection().prepareStatement(sql)) {
      bindAll(ps, binds);
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next();
      }
    }
  }

  private static void bindAll(PreparedStatement ps, List<Bind> binds) throws SQLException {
    int index = 1;
    for (Bind bind : binds) {
      bind.apply(ps, index++);
    }
  }
}
