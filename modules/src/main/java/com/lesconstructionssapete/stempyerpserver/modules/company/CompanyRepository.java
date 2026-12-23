package com.lesconstructionssapete.stempyerpserver.modules.company;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.currencies.Currency;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/**
 * What the company module reads beyond the generic routes: companies, currencies, exchange_rates. No rules.
 * Single-table reads go through Select; joins, the logo (no entity) and inserts stay hand-written SQL.
 */
public class CompanyRepository {

  /** companies.base_currency_code, if the company exists. */
  public Optional<String> findBaseCurrencyCode(UnitOfWork uow, long companyId) {
    // Company.DEF is scoped by its id: the request's company is that row.
    return Select.from(Company.DEF).first(uow, companyId, Company.BASE_CURRENCY_CODE);
  }

  /** What a company's setup needs to know about it (CompanySetupService). */
  public record SetupSettings(String code, String baseCurrencyCode, String defaultLanguage, String timeZone) {
  }

  /** Locks the company's row, so two setups of one company run one after the other. */
  public Optional<SetupSettings> findSetupSettings(UnitOfWork uow, long companyId) {
    return Select.from(Company.DEF).forUpdate().first(uow, companyId)
        .map(c -> new SetupSettings(c.code(), c.baseCurrencyCode(), c.defaultLanguage(), c.timeZone()));
  }

  /** Whether a company has this code; companies are never deleted. */
  public boolean codeTaken(UnitOfWork uow, String code) {
    return Jdbc.queryFirst(uow, "SELECT 1 FROM companies WHERE company_id = ? AND code = ?", rs -> true,
        SystemActor.COMPANY_ID, code).isPresent();
  }

  /** The working company with this code, if any (not the SYSTEM company). */
  public Optional<Long> companyIdByCode(UnitOfWork uow, String code) {
    return Jdbc.queryFirst(uow, "SELECT id FROM companies WHERE company_id = ? AND code = ? AND id <> ?",
        rs -> rs.getLong(1), SystemActor.COMPANY_ID, code, SystemActor.COMPANY_ID);
  }

  /** A new company, enabled, owned by the SYSTEM company like every company (§35.3). Returns its id. */
  public long insertCompany(UnitOfWork uow, String code, String description, String baseCurrencyCode,
      String defaultLanguage, String timeZone, String countryCode, long createdBy, Instant now) {
    return Jdbc.insert(uow, """
        INSERT INTO companies (company_id, version, code, description, base_currency_code, default_language,
          time_zone, country_code, is_enabled, created_at, created_by, updated_at, updated_by)
        VALUES (?, 0, ?, ?, ?, ?, ?, ?, TRUE, ?, ?, ?, ?)""", SystemActor.COMPANY_ID, code, description,
        baseCurrencyCode, defaultLanguage, timeZone, countryCode, now, createdBy, now, createdBy);
  }

  /** What printed pages say about the company; the name is its legal name, else its description, else its code. */
  public record PrintSettings(String name, List<String> addressLines, String phone, String email, String gstNumber,
      String qstNumber) {
  }

  public Optional<PrintSettings> findPrintSettings(UnitOfWork uow, long companyId) {
    return Select.from(Company.DEF).first(uow, companyId).map(CompanyRepository::printSettings);
  }

  private static PrintSettings printSettings(Company c) {
    String name = nonBlank(c.legalName(), c.description()).stream().findFirst().orElse(c.code());
    List<String> address = nonBlank(c.addressLine1(), c.addressLine2());
    String place = String.join(" ", nonBlank(c.city(), c.provinceCode(), c.postalCode()));
    if (!place.isEmpty()) {
      address.add(place);
    }
    String country = c.countryCode();
    if (!address.isEmpty() && country != null && !"CA".equals(country)) {
      address.add(country);
    }
    return new PrintSettings(name, List.copyOf(address), c.phone(), c.email(), c.gstNumber(), c.qstNumber());
  }

  private static List<String> nonBlank(String... values) {
    List<String> out = new ArrayList<>();
    for (String v : values) {
      if (v != null && !v.isBlank()) {
        out.add(v.strip());
      }
    }
    return out;
  }

  /** A company's logo (company_logos). */
  public record StoredLogo(String contentType, byte[] image, int width, int height, Instant updatedAt) {
  }

  public Optional<StoredLogo> findLogo(UnitOfWork uow, long companyId) {
    return Jdbc.queryFirst(uow,
        "SELECT content_type, image, width, height, updated_at FROM company_logos WHERE company_id = ?",
        rs -> new StoredLogo(rs.getString(1), rs.getBytes(2), rs.getInt(3), rs.getInt(4),
            Timestamps.read(rs, "updated_at")), companyId);
  }

  /** Sets the company's logo, replacing the one it had. */
  public void saveLogo(UnitOfWork uow, long companyId, String contentType, byte[] image, int width, int height,
      Instant at, long userId) {
    Jdbc.update(uow, """
        INSERT INTO company_logos (company_id, content_type, image, width, height, created_at, created_by, updated_at,
          updated_by)
        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
        ON DUPLICATE KEY UPDATE content_type = VALUES(content_type), image = VALUES(image), width = VALUES(width),
          height = VALUES(height), updated_at = VALUES(updated_at), updated_by = VALUES(updated_by)""",
        companyId, contentType, image, width, height, at, userId, at, userId);
  }

  /** Whether there was a logo to remove. */
  public boolean deleteLogo(UnitOfWork uow, long companyId) {
    return Jdbc.update(uow, "DELETE FROM company_logos WHERE company_id = ?", companyId) > 0;
  }

  /** The live currencies row of the company's base currency. */
  public Optional<Long> findBaseCurrencyId(UnitOfWork uow, long companyId) {
    return Jdbc.queryFirst(uow, """
        SELECT cu.id FROM companies c JOIN currencies cu ON cu.company_id = c.id AND cu.code = c.base_currency_code
        WHERE c.id = ? AND cu.deleted_at IS NULL""", rs -> rs.getLong(1), companyId);
  }

  /** The code of a live currency of the company. */
  public Optional<String> findCurrencyCode(UnitOfWork uow, long companyId, long currencyId) {
    return Select.from(Currency.DEF)
        .where(Currency.DEF.id().eq(currencyId))
        .first(uow, companyId, Currency.CODE);
  }

  /** Whether a live rate of the currency starts on the date, other than {@code excludeId} (null: none). */
  public boolean rateStartsOn(UnitOfWork uow, long companyId, long currencyId, LocalDate date, Long excludeId) {
    Select<ExchangeRate> rates = Select.from(ExchangeRate.DEF)
        .where(ExchangeRate.CURRENCY_ID.eq(currencyId))
        .where(ExchangeRate.STARTING_DATE.eq(date));
    if (excludeId != null) {
      rates.where(ExchangeRate.DEF.id().ne(excludeId));
    }
    return rates.exists(uow, companyId);
  }

  /** The live, enabled rate of the currency that applies on the date: the latest starting on or before it. */
  public Optional<BigDecimal> findRate(UnitOfWork uow, long companyId, String currencyCode, LocalDate date) {
    return Jdbc.queryFirst(uow, """
        SELECT r.rate FROM exchange_rates r JOIN currencies c ON c.id = r.currency_id AND c.company_id = r.company_id
        WHERE r.company_id = ? AND c.code = ? AND r.starting_date <= ? AND r.deleted_at IS NULL AND r.is_enabled
        ORDER BY r.starting_date DESC LIMIT 1""", rs -> rs.getBigDecimal(1), companyId, currencyCode, date);
  }
}
