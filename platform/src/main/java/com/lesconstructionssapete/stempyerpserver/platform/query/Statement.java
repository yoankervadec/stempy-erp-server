package com.lesconstructionssapete.stempyerpserver.platform.query;

import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.platform.db.DataAccessException;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc.RowMapper;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Condition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;

/**
 * SQL built by Select or Update, with its binds in the order of the "?".
 * Renders typed conditions, and runs on the request's UnitOfWork.
 */
record Statement(String sql, List<Bind> binds) {

  Statement {
    binds = List.copyOf(binds);
  }

  <T> List<T> query(UnitOfWork uow, RowMapper<T> mapper) {
    try (PreparedStatement ps = prepare(uow); ResultSet rs = ps.executeQuery()) {
      List<T> rows = new ArrayList<>();
      while (rs.next()) {
        rows.add(mapper.map(rs));
      }
      return rows;
    } catch (SQLException e) {
      throw new DataAccessException(e);
    }
  }

  int update(UnitOfWork uow) {
    try (PreparedStatement ps = prepare(uow)) {
      return ps.executeUpdate();
    } catch (SQLException e) {
      throw new DataAccessException(e);
    }
  }

  private PreparedStatement prepare(UnitOfWork uow) throws SQLException {
    PreparedStatement ps = uow.connection().prepareStatement(sql);
    try {
      int index = 1;
      for (Bind bind : binds) {
        bind.apply(ps, index++);
      }
      return ps;
    } catch (SQLException | RuntimeException e) {
      ps.close();
      throw e;
    }
  }

  /** The SQL of a condition on unqualified columns; its values go to {@code binds}. */
  static <E> String render(Condition<E> condition, List<Bind> binds) {
    return switch (condition) {
      case Condition.Compare<E, ?> c -> compare(c, binds);
      case Condition.In<E, ?> c -> in(c, binds);
      case Condition.IsNull<E> c -> c.field().column() + (c.isNull() ? " IS NULL" : " IS NOT NULL");
      case Condition.And<E> c -> join(c.children(), " AND ", "1 = 1", binds);
      case Condition.Or<E> c -> join(c.children(), " OR ", "1 = 0", binds);
      case Condition.Not<E> c -> "NOT (" + render(c.child(), binds) + ")";
    };
  }

  private static <E, V> String compare(Condition.Compare<E, V> c, List<Bind> binds) {
    binds.add(new Bind(c.field().type(), c.value()));
    String col = c.field().column();
    // MySQL has no IS DISTINCT FROM: NOT (a <=> b) also holds when a is NULL.
    return c.op() == Condition.Comparison.NE ? "NOT (" + col + " <=> ?)" : col + " " + c.op().sql() + " ?";
  }

  private static <E, V> String in(Condition.In<E, V> c, List<Bind> binds) {
    if (c.values().isEmpty()) {
      return "1 = 0";
    }
    FieldType<V> type = c.field().type();
    StringBuilder s = new StringBuilder(c.field().column()).append(" IN (");
    for (int i = 0; i < c.values().size(); i++) {
      s.append(i == 0 ? "?" : ", ?");
      binds.add(new Bind(type, c.values().get(i)));
    }
    return s.append(')').toString();
  }

  private static <E> String join(List<Condition<E>> children, String op, String empty, List<Bind> binds) {
    if (children.isEmpty()) {
      return empty;
    }
    List<String> parts = new ArrayList<>();
    for (Condition<E> child : children) {
      parts.add(render(child, binds));
    }
    return "(" + String.join(op, parts) + ")";
  }
}
