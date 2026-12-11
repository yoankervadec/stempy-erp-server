package com.lesconstructionssapete.stempyerpserver.platform.numbering.internal;

import java.time.Clock;
import java.util.Objects;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.DataAccessException;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentNumbers;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentType;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.DocumentTypes;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.Mode;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.NumberPattern;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.NumberRequest;
import com.lesconstructionssapete.stempyerpserver.platform.numbering.internal.SeriesRepository.SeriesRow;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/**
 * DocumentNumbers on number_series and number_series_counters (docs/ARCHITECTURE.md §21.5).
 *
 * The connection pool runs REPEATABLE READ, which shapes every step:
 * <ol>
 * <li>The series is read without locks in the caller's transaction. A company
 * with no default series for the type (enabled or not) gets the type's default
 * in a short transaction of its own, read back there with a current read (the
 * caller's snapshot may predate it). A disabled default is never replaced.</li>
 * <li>A missing counter is created with INSERT IGNORE in a short transaction
 * of its own (last_number = start_value - 1). Creating it in the caller's
 * transaction would hold its insert locks until the caller commits, and an
 * UPDATE that finds no row there would leave a gap lock blocking the insert.</li>
 * <li>The counter is incremented with a plain UPDATE, then read back: in the
 * caller's transaction for GAPLESS, in one of its own for GAPS_ALLOWED.</li>
 * </ol>
 *
 * Every "transaction of its own" runs on UnitOfWorkFactory.autonomous(), a
 * separate pool, so callers holding a connection never wait on their own pool.
 */
public final class JdbcDocumentNumbers implements DocumentNumbers {

  public static final String SERIES_NOT_FOUND = "NUMBER_SERIES_NOT_FOUND";
  /** Tries at creating a default series when concurrent first numbers deadlock. */
  private static final int DEFAULT_SERIES_ATTEMPTS = 3;

  private final DocumentTypes types;
  private final UnitOfWorkFactory uowFactory;
  private final SeriesRepository series;
  private final CounterRepository counters;
  private final Clock clock;

  public JdbcDocumentNumbers(DocumentTypes types, UnitOfWorkFactory uowFactory, SeriesRepository series,
      CounterRepository counters, Clock clock) {
    this.types = Objects.requireNonNull(types, "types");
    this.uowFactory = Objects.requireNonNull(uowFactory, "uowFactory");
    this.series = Objects.requireNonNull(series, "series");
    this.counters = Objects.requireNonNull(counters, "counters");
    this.clock = Objects.requireNonNull(clock, "clock");
  }

  @Override
  public String next(UnitOfWork uow, NumberRequest request) {
    Objects.requireNonNull(uow, "uow");
    Objects.requireNonNull(request, "request");
    DocumentType type = types.require(request.documentType());
    SeriesRow row = resolveSeries(uow, type, request);
    NumberPattern.Applied applied = pattern(type, row).apply(request.params());
    long value = row.mode() == Mode.GAPLESS
        ? takeGapless(uow, row, applied.scope())
        : takeWithGaps(row, applied.scope());
    return applied.format(value);
  }

  private SeriesRow resolveSeries(UnitOfWork uow, DocumentType type, NumberRequest request) {
    long companyId = request.companyId();
    if (request.seriesCode() != null) {
      return series.findEnabled(uow, companyId, type.key(), request.seriesCode())
          .orElseThrow(() -> new ConflictException(SERIES_NOT_FOUND, "No enabled number series "
              + request.seriesCode() + " for " + type.key()));
    }
    return series.findDefault(uow, companyId, type.key(), false)
        .or(() -> type.defaultSeries() == null ? Optional.empty() : createDefault(companyId, type))
        .orElseThrow(() -> new ConflictException(SERIES_NOT_FOUND, "No enabled default number series for "
            + type.key()));
  }

  /**
   * Creates the type's default series in its own transaction, and reads it.
   * Concurrent first numbers of a company race here: their INSERT IGNOREs can
   * deadlock (InnoDB's duplicate-key locks on several unique keys), and the
   * loser then finds the winner's row on a retry.
   */
  private Optional<SeriesRow> createDefault(long companyId, DocumentType type) {
    for (int attempt = 1;; attempt++) {
      try {
        return uowFactory.autonomous().execute(u -> {
          if (!series.existsDefault(u, companyId, type.key())) {
            series.insertDefaultIgnoringDuplicates(u, companyId, type, SystemActor.USER_ID, clock.instant());
          }
          return series.findDefault(u, companyId, type.key(), true);
        });
      } catch (DataAccessException e) {
        if (!e.isRetryable() || attempt == DEFAULT_SERIES_ATTEMPTS) {
          throw e;
        }
      }
    }
  }

  /** The stored pattern, checked against what the type declares today. */
  private static NumberPattern pattern(DocumentType type, SeriesRow row) {
    if (type.isGaplessRequired() && row.mode() != Mode.GAPLESS) {
      throw new IllegalStateException("Number series " + row.id() + " (" + row.code() + ") of " + type.key()
          + " is " + row.mode() + " but the type requires GAPLESS");
    }
    try {
      return NumberPattern.parse(row.pattern(), type.parameters());
    } catch (IllegalArgumentException e) {
      throw new IllegalStateException("Number series " + row.id() + " (" + row.code() + ") of " + type.key()
          + " has a pattern its type no longer accepts: " + e.getMessage(), e);
    }
  }

  private long takeGapless(UnitOfWork uow, SeriesRow row, String scope) {
    if (!counters.exists(uow, row.id(), scope)) {
      createCounter(row, scope);
    }
    if (counters.increment(uow, row.id(), scope, clock.instant()) != 1) {
      throw new IllegalStateException("counter " + row.id() + "/" + scope + " not found after creating it");
    }
    return counters.lastNumber(uow, row.id(), scope);
  }

  private long takeWithGaps(SeriesRow row, String scope) {
    Long value = incrementAlone(row, scope);
    if (value == null) {
      createCounter(row, scope);
      value = incrementAlone(row, scope);
    }
    if (value == null) {
      throw new IllegalStateException("counter " + row.id() + "/" + scope + " not found after creating it");
    }
    return value;
  }

  /** Increments in a transaction of its own; null when the counter doesn't exist yet. */
  private Long incrementAlone(SeriesRow row, String scope) {
    return uowFactory.autonomous().execute(u -> counters.increment(u, row.id(), scope, clock.instant()) == 1
        ? counters.lastNumber(u, row.id(), scope)
        : null);
  }

  private void createCounter(SeriesRow row, String scope) {
    uowFactory.autonomous().run(u -> counters.insertIgnoringDuplicate(u, row.companyId(), row.id(), scope, row.startValue() - 1,
        clock.instant()));
  }
}
