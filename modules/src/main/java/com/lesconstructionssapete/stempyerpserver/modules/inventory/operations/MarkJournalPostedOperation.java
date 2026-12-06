package com.lesconstructionssapete.stempyerpserver.modules.inventory.operations;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryJournal;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryJournalRepository;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryJournalRepository.Posted;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Writes a journal's posting: the header (number, total value, journal
 * entry), each line's amount and ledger entry, and the audit entry POSTED on
 * the journal. The caller holds the journal's lock.
 */
public class MarkJournalPostedOperation implements Operation<MarkJournalPostedOperation.Input, Void> {

  public static final String POSTED = "POSTED";

  /** A line as posted: the value it moved (signed) and its ledger entry. */
  public record PostedLine(BigDecimal amount, long entryId) {
  }

  /** @param lines line id -> how it posted, every line */
  public record Input(Posted posted, Map<Long, PostedLine> lines, String requestId) {
  }

  private final InventoryJournalRepository journals;
  private final AuditLog audit;

  public MarkJournalPostedOperation(InventoryJournalRepository journals, AuditLog audit) {
    this.journals = journals;
    this.audit = audit;
  }

  @Override
  public Void execute(UnitOfWork uow, Input in) {
    Posted p = in.posted();
    if (journals.markPosted(uow, p) != 1) {
      throw new IllegalStateException("Journal " + p.id() + " changed while it was being posted under its lock");
    }
    in.lines().forEach((id, line) -> journals.markLinePosted(uow, id, line.amount(), line.entryId()));

    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(InventoryJournal.JOURNAL_NO.name(), new FieldChange(null, p.journalNo()));
    changes.put(InventoryJournal.STATUS.name(), new FieldChange("DRAFT", "POSTED"));
    changes.put(InventoryJournal.TOTAL_VALUE.name(), new FieldChange(null, p.totalValue().toPlainString()));
    changes.put(InventoryJournal.JOURNAL_ENTRY_ID.name(), new FieldChange(null, p.journalEntryId()));
    audit.record(uow, new AuditEntry(InventoryJournal.DEF.name(), p.id(), p.companyId(), POSTED, p.postedBy(),
        in.requestId(), p.postedAt(), changes));
    return null;
  }
}
