package com.lesconstructionssapete.stempyerpserver.modules.tax.operations;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxApi.TaxKind;
import com.lesconstructionssapete.stempyerpserver.modules.tax.TaxSetupRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Inserts one row of a company's tax data, checked by TaxSetupService
 * (references are ids of the same company). Returns its id. Rows hold who
 * made them and when; this writes no audit entry. Rows changed through the
 * admin routes (docs/ARCHITECTURE.md §19.6) get one, as every generic write.
 */
public class CreateTaxRowOperation implements Operation<CreateTaxRowOperation.Input, Long> {

  /** One row, and who writes it. */
  public record Input(long companyId, Row row, long createdBy, Instant now) {
  }

  /** What can be written. */
  public sealed interface Row {
  }

  public record Jurisdiction(String code, String name, Long parentId, boolean enabled) implements Row {
  }

  public record Category(String code, String description, boolean enabled) implements Row {
  }

  public record Rate(String code, String description, long jurisdictionId, TaxKind kind, BigDecimal rate,
      boolean compound, BigDecimal recoverablePercent, int calculationOrder, LocalDate validFrom,
      LocalDate validTo, boolean enabled) implements Row {
  }

  /** A group and its lines: each rate's id and sort order. */
  public record Group(String code, String description, boolean enabled, List<GroupLine> lines) implements Row {
  }

  public record GroupLine(long rateId, int sortOrder) {
  }

  /** {@code groupId} null: no tax (zero-rated or exempt). */
  public record Rule(long jurisdictionId, long categoryId, Long groupId, LocalDate validFrom, LocalDate validTo,
      boolean enabled) implements Row {
  }

  private final TaxSetupRepository taxes;

  public CreateTaxRowOperation(TaxSetupRepository taxes) {
    this.taxes = taxes;
  }

  @Override
  public Long execute(UnitOfWork uow, Input in) {
    long company = in.companyId();
    long by = in.createdBy();
    Instant now = in.now();
    return switch (in.row()) {
      case Jurisdiction j -> taxes.insertJurisdiction(uow, company, j.code(), j.name(), j.parentId(), j.enabled(),
          by, now);
      case Category c -> taxes.insertCategory(uow, company, c.code(), c.description(), c.enabled(), by, now);
      case Rate r -> taxes.insertRate(uow, company, r.code(), r.description(), r.jurisdictionId(), r.kind(),
          r.rate(), r.compound(), r.recoverablePercent(), r.calculationOrder(), r.validFrom(), r.validTo(),
          r.enabled(), by, now);
      case Group g -> {
        long id = taxes.insertGroup(uow, company, g.code(), g.description(), g.enabled(), by, now);
        for (GroupLine l : g.lines()) {
          taxes.insertGroupLine(uow, company, id, l.rateId(), l.sortOrder(), by, now);
        }
        yield id;
      }
      case Rule r -> taxes.insertRule(uow, company, r.jurisdictionId(), r.categoryId(), r.groupId(), r.validFrom(),
          r.validTo(), r.enabled(), by, now);
    };
  }
}
