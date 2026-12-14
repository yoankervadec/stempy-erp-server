package com.lesconstructionssapete.stempyerpserver.modules.pos.operations;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.pos.PosSessionRepository;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/**
 * Records the journal entry a session's opening or a cash movement posted,
 * once it is posted: the entry names its source by id, so the row is written
 * first.
 */
public class LinkJournalEntryOperation implements Operation<LinkJournalEntryOperation.Input, Void> {

  public enum Target {
    SESSION_OPENING, CASH_MOVEMENT
  }

  public record Input(long companyId, Target target, long id, long journalEntryId) {
  }

  private final PosSessionRepository sessions;

  public LinkJournalEntryOperation(PosSessionRepository sessions) {
    this.sessions = sessions;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    switch (in.target()) {
      case SESSION_OPENING -> sessions.setOpeningEntry(uow, in.companyId(), in.id(), in.journalEntryId());
      case CASH_MOVEMENT -> sessions.setMovementEntry(uow, in.companyId(), in.id(), in.journalEntryId());
    }
    return null;
  }
}
