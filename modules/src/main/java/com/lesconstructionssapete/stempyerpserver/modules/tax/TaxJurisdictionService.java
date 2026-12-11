package com.lesconstructionssapete.stempyerpserver.modules.tax;

import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import com.lesconstructionssapete.stempyerpserver.modules.tax.operations.FindJurisdictionParentOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.error.Validation;
import com.lesconstructionssapete.stempyerpserver.platform.web.RecordRules;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * The tax jurisdictions' RecordRules (docs/ARCHITECTURE.md §19.6): a
 * jurisdiction can't be its own parent, nor sit under one of its own children
 * (PARENT_CYCLE on parentId). Only an update can make a cycle: a new
 * jurisdiction has no children yet.
 */
public class TaxJurisdictionService implements RecordRules {

  private final FindJurisdictionParentOperation findParent;

  public TaxJurisdictionService(FindJurisdictionParentOperation findParent) {
    this.findParent = findParent;
  }

  @Override
  public void validateWrite(UnitOfWork uow, RequestContext rc, Map<String, Object> record, Validation v) {
    if (!(record.get(TaxJurisdiction.DEF.id().name()) instanceof Long id)
        || !(record.get(TaxJurisdiction.PARENT_ID.name()) instanceof Long parent)) {
      return;
    }
    // up from the new parent: reaching this jurisdiction means it would be its own ancestor
    Set<Long> seen = new HashSet<>();
    Optional<Long> at = Optional.of(parent);
    while (at.isPresent() && seen.add(at.get())) {
      if (at.get().equals(id)) {
        v.add(TaxJurisdiction.PARENT_ID.name(), "PARENT_CYCLE",
            "is this jurisdiction or one under it");
        return;
      }
      at = findParent.execute(uow, new FindJurisdictionParentOperation.Input(rc.companyId(), at.get()));
    }
  }
}
