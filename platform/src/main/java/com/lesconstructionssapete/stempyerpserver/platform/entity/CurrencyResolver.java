package com.lesconstructionssapete.stempyerpserver.platform.entity;

import java.util.Currency;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Turns what a money field's CurrencySource points at into an ISO 4217
 * currency, in the caller's transaction (docs/ARCHITECTURE.md §5.4). The
 * platform knows neither the currencies table nor the companies table: a
 * module registers the implementation in the ServiceRegistry (the company
 * module does). Needed as soon as an entity declares a rounded() money field;
 * ModuleHost refuses to start without one.
 */
public interface CurrencyResolver {

  /** The currency of a live currencies row of the company; empty when there is none. */
  Optional<Currency> currency(UnitOfWork uow, long companyId, long currencyId);

  /** The company's base currency. */
  Currency companyBase(UnitOfWork uow, long companyId);
}
