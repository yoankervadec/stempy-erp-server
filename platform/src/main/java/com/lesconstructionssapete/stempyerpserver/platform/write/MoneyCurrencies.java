package com.lesconstructionssapete.stempyerpserver.platform.write;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import com.lesconstructionssapete.stempyerpserver.platform.db.DataAccessException;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.entity.CurrencyResolver;
import com.lesconstructionssapete.stempyerpserver.platform.entity.CurrencySource;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.FieldType;
import com.lesconstructionssapete.stempyerpserver.platform.error.FieldError;
import com.lesconstructionssapete.stempyerpserver.platform.query.Bind;

/**
 * The currency of a money field (docs/ARCHITECTURE.md §5.4), through the
 * CurrencyResolver a module registers. Looked up when first needed: the
 * resolver is published after the platform services are built.
 */
public final class MoneyCurrencies {

  private final Supplier<Optional<CurrencyResolver>> resolver;

  public MoneyCurrencies(Supplier<Optional<CurrencyResolver>> resolver) {
    this.resolver = Objects.requireNonNull(resolver, "resolver");
  }

  /** None registered: fine until a money field's currency is needed. */
  public static MoneyCurrencies none() {
    return new MoneyCurrencies(Optional::empty);
  }

  /** The registered resolver; IllegalStateException when no module registered one (a wiring bug). */
  public CurrencyResolver resolver() {
    return resolver.get().orElseThrow(() -> new IllegalStateException(
        "No CurrencyResolver is registered: a money field's currency can't be resolved"));
  }

  /**
   * The currency of {@code money} on a row whose currency key (see
   * EntityDefinition.currencyKey) has the value {@code key}: a currencies id,
   * or the parent row's id. Empty when the key is null or points at nothing.
   */
  public <E> Optional<Currency> of(UnitOfWork uow, EntityDefinition<E> def, Field<E, ?> money, Object key,
      long companyId) {
    CurrencySource source = money.currency();
    if (source == null) {
      throw new IllegalArgumentException(def.name() + "." + money.name() + " is not a money field");
    }
    if (source.isCompany()) {
      return Optional.of(resolver().companyBase(uow, companyId));
    }
    if (!(key instanceof Long id)) {
      return Optional.empty();
    }
    if (!source.isParent()) {
      return resolver().currency(uow, id);
    }
    return parentCurrencyId(uow, source, id, companyId).flatMap(c -> resolver().currency(uow, c));
  }

  /** Whether {@code amount} has more decimals than {@code currency} allows. */
  public static boolean tooPrecise(BigDecimal amount, Currency currency) {
    return amount.stripTrailingZeros().scale() > currency.getDefaultFractionDigits();
  }

  /** The 422 a rounded money field gets for a value with too many decimals. */
  public static FieldError tooManyDecimals(String field, Currency currency) {
    int digits = currency.getDefaultFractionDigits();
    return new FieldError(field, "TOO_MANY_DECIMALS",
        "must have at most " + digits + " decimals in " + currency.getCurrencyCode(),
        Map.of("scale", digits, "currency", currency.getCurrencyCode()));
  }

  /** The currency id on the parent row (same company, not soft-deleted). */
  private static Optional<Long> parentCurrencyId(UnitOfWork uow, CurrencySource source, long parentId,
      long companyId) {
    EntityDefinition<?> parent = source.parent().target();
    StringBuilder sql = new StringBuilder("SELECT ").append(source.field().column()).append(" FROM ")
        .append(parent.table()).append(" WHERE ").append(parent.id().column()).append(" = ?");
    List<Bind> binds = new ArrayList<>(List.of(new Bind(FieldType.LONG, parentId)));
    if (parent.companyColumn() != null) {
      sql.append(" AND ").append(parent.companyColumn()).append(" = ?");
      binds.add(new Bind(FieldType.LONG, companyId));
    }
    sql.append(parent.onlyWhereNullSql(null));
    if (parent.softDeleteColumn() != null) {
      sql.append(" AND ").append(parent.softDeleteColumn()).append(" IS NULL");
    }
    try (PreparedStatement ps = uow.connection().prepareStatement(sql.toString())) {
      int i = 1;
      for (Bind b : binds) {
        b.apply(ps, i++);
      }
      try (ResultSet rs = ps.executeQuery()) {
        return rs.next() ? Optional.ofNullable(FieldType.LONG.read(rs, source.field().column())) : Optional.empty();
      }
    } catch (SQLException e) {
      throw new DataAccessException(e);
    }
  }
}
