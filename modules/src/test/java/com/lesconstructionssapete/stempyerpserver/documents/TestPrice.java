package com.lesconstructionssapete.stempyerpserver.documents;

import java.math.BigDecimal;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.currencies.Currency;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * A test-only plain record with a rounded amount in its own currency, served
 * by the generic routes at /test/prices (table created by the test): the
 * money checks of WriteExecutor (docs/ARCHITECTURE.md §5.4).
 */
public final class TestPrice extends StandardEntity {

  public static final EntityDefinition<TestPrice> DEF = StandardEntity.define("testPrice", "test_prices",
      TestPrice::new);

  public static final Field<TestPrice, Long> CURRENCY_ID = DEF.integer("currencyId", "currency_id",
      p -> p.currencyId, (p, v) -> p.currencyId = v).required();
  public static final Relation<TestPrice, Currency> CURRENCY_REL = DEF.manyToOne("currency", () -> Currency.DEF,
      "currency_id");
  public static final Field<TestPrice, BigDecimal> AMOUNT = DEF.decimal("amount", "amount", p -> p.amount,
      (p, v) -> p.amount = v).required().scale(4);

  static {
    AMOUNT.money(CURRENCY_ID).rounded();
  }

  public Long currencyId;
  public BigDecimal amount;
}
