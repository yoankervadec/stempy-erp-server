package com.lesconstructionssapete.stempyerpserver.modules.company.operations;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.company.Company;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyRepository;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Sets or removes the company's logo (image null: remove), and records it in
 * the company's history as a change of "logo" ("image/png 240 x 80", never the
 * bytes). Nothing is recorded when there was nothing to remove. Answers
 * whether anything changed.
 */
public class SaveLogoOperation implements Operation<SaveLogoOperation.Input, Boolean> {

  /** @param image null to remove the logo */
  public record Input(long companyId, String contentType, byte[] image, int width, int height, long userId,
      String requestId, Instant at) {
  }

  private final CompanyRepository companies;
  private final AuditLog audit;

  public SaveLogoOperation(CompanyRepository companies, AuditLog audit) {
    this.companies = companies;
    this.audit = audit;
  }

  @Override
  public Boolean execute(UnitOfWork uow, Input in) {
    String before = companies.findLogo(uow, in.companyId())
        .map(l -> describe(l.contentType(), l.width(), l.height())).orElse(null);
    String after;
    if (in.image() == null) {
      if (!companies.deleteLogo(uow, in.companyId())) {
        return false;
      }
      after = null;
    } else {
      companies.saveLogo(uow, in.companyId(), in.contentType(), in.image(), in.width(), in.height(), in.at(),
          in.userId());
      after = describe(in.contentType(), in.width(), in.height());
    }
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put("logo", new FieldChange(before, after));
    audit.record(uow, new AuditEntry(Company.DEF.name(), in.companyId(), in.companyId(), AuditEntry.UPDATED,
        in.userId(), in.requestId(), in.at(), changes));
    return true;
  }

  private static String describe(String contentType, int width, int height) {
    return contentType + " " + width + " x " + height;
  }
}
