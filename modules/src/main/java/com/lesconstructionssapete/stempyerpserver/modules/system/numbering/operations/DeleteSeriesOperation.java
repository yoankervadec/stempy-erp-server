package com.lesconstructionssapete.stempyerpserver.modules.system.numbering.operations;

import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.NumberSeriesAdminRepository;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.SeriesFields;
import com.lesconstructionssapete.stempyerpserver.modules.system.numbering.StoredSeries;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.ConflictException;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;

/**
 * Soft-deletes a series nobody has taken a number from and that isn't the
 * default (docs/ARCHITECTURE.md §21.7). The row is locked first, so the
 * "used" check holds until the commit: a counter's first insert waits on it.
 *
 * <ul>
 * <li>used: {@code NUMBER_SERIES_IN_USE} (409), disable it instead; its
 * numbers are on documents;</li>
 * <li>the default: {@code NUMBER_SERIES_IS_DEFAULT} (409), make another
 * series the default first (with none, the type's built-in default would
 * come back on the next number).</li>
 * </ul>
 *
 * Its code stays taken. Audited as DELETED (entity "numberSeries").
 */
public class DeleteSeriesOperation implements Operation<DeleteSeriesOperation.Input, Void> {

  public static final String IS_DEFAULT = "NUMBER_SERIES_IS_DEFAULT";

  public record Input(long id, int version, long userId, String requestId, Instant now) {
  }

  private final NumberSeriesAdminRepository repository;
  private final AuditLog audit;

  public DeleteSeriesOperation(NumberSeriesAdminRepository repository, AuditLog audit) {
    this.repository = repository;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    StoredSeries current = repository.findForUpdate(uow, in.id())
        .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "Number series " + in.id() + " not found"));
    if (current.version() != in.version()) {
      throw new ConflictException("VERSION_CONFLICT", "The series was changed by someone else; reload and retry");
    }
    if (current.used()) {
      throw new ConflictException(UpdateSeriesOperation.IN_USE, "The series has issued numbers and can't be "
          + "deleted; disable it instead");
    }
    if (current.fields().isDefault()) {
      throw new ConflictException(IS_DEFAULT, "The default series can't be deleted; make another series the "
          + "default first");
    }
    if (repository.softDelete(uow, current.id(), in.version(), in.userId(), in.now()) == 0) {
      throw new IllegalStateException("number series " + current.id() + " changed while locked");
    }
    audit.record(uow, new AuditEntry(SeriesFields.AUDIT_ENTITY, current.id(), current.companyId(),
        AuditEntry.DELETED, in.userId(), in.requestId(), in.now(), null));
    return null;
  }
}
