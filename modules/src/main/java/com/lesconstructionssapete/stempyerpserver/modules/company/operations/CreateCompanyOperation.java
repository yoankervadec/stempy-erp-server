package com.lesconstructionssapete.stempyerpserver.modules.company.operations;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.modules.Operation;
import com.lesconstructionssapete.stempyerpserver.modules.company.Company;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyForm;
import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyRepository;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditEntry;
import com.lesconstructionssapete.stempyerpserver.platform.audit.AuditLog;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.write.EntityChanged.FieldChange;

/**
 * Inserts a company checked by CompanyForm and CompanySetupService, and
 * records its creation in its own history, as its later changes are.
 * Returns its id.
 */
public class CreateCompanyOperation implements Operation<CreateCompanyOperation.Input, Long> {

  public record Input(CompanyForm.NewCompany company, long userId, String requestId, Instant at) {
  }

  private final CompanyRepository companies;
  private final AuditLog audit;

  public CreateCompanyOperation(CompanyRepository companies, AuditLog audit) {
    this.companies = companies;
    this.audit = audit;
  }

  @Override
  public Long execute(UnitOfWork uow, Input in) {
    CompanyForm.NewCompany c = in.company();
    long id = companies.insertCompany(uow, c.code(), c.description(), c.baseCurrencyCode(), c.defaultLanguage(),
        c.timeZone(), c.countryCode(), in.userId(), in.at());
    Map<String, FieldChange> changes = new LinkedHashMap<>();
    changes.put(Company.CODE.name(), new FieldChange(null, c.code()));
    changes.put(Company.DESCRIPTION.name(), new FieldChange(null, c.description()));
    changes.put(Company.BASE_CURRENCY_CODE.name(), new FieldChange(null, c.baseCurrencyCode()));
    changes.put(Company.DEFAULT_LANGUAGE.name(), new FieldChange(null, c.defaultLanguage()));
    changes.put(Company.TIME_ZONE.name(), new FieldChange(null, c.timeZone()));
    changes.put(Company.COUNTRY_CODE.name(), new FieldChange(null, c.countryCode()));
    audit.record(uow, new AuditEntry(Company.DEF.name(), id, id, AuditEntry.CREATED, in.userId(), in.requestId(),
        in.at(), changes));
    return id;
  }
}
