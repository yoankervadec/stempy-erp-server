package com.lesconstructionssapete.stempyerpserver.modules.company;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.Timestamps;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.security.SystemActor;

/** What the company module reads beyond the generic routes: companies, currencies, exchange_rates. No rules. */
public class CompanyRepository {

  /** companies.base_currency_code, if the company exists. */
  public Optional<String> findBaseCurrencyCode(UnitOfWork uow, long companyId) {
    return Jdbc.queryFirst(uow, "SELECT base_currency_code FROM companies WHERE id = ?",
        rs -> rs.getString(1), companyId);
  }

  /** What a company's setup needs to know about it (CompanySetupService). */
  public record SetupSettings(String code, String baseCurrencyCode, String defaultLanguage, String timeZone) {
  }

  /** Locks the company's row, so two setups of one company run one after the other. */
  public Optional<SetupSettings> findSetupSettings(UnitOfWork uow, long companyId) {
    return Jdbc.queryFirst(uow, "SELECT code, base_currency_code, default_language, time_zone FROM companies "
        + "WHERE id = ? FOR UPDATE", rs -> new SetupSettings(rs.getString(1), rs.getString(2), rs.getString(3),
            rs.getString(4)), companyId);
  }

  /** Whether a company has this code; companies are never deleted. */
  public boolean codeTaken(UnitOfWork uow, String code) {
    return Jdbc.queryFirst(uow, "SELECT 1 FROM companies WHERE company_id = ? AND code = ?", rs -> true,
        SystemActor.COMPANY_ID, code).isPresent();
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
    return Jdbc.queryFirst(uow, """
        SELECT COALESCE(NULLIF(TRIM(legal_name), ''), NULLIF(TRIM(description), ''), code) AS name,
               address_line1, address_line2, city, province_code, postal_code, country_code,
               phone, email, gst_number, qst_number
        FROM companies WHERE id = ?""", rs -> {
      List<String> address = new ArrayList<>();
      for (String line : new String[] { rs.getString("address_line1"), rs.getString("address_line2") }) {
        if (line != null && !line.isBlank()) {
          address.add(line.strip());
        }
      }
      String place = String.join(" ", nonBlank(rs.getString("city"), rs.getString("province_code"),
          rs.getString("postal_code")));
      if (!place.isEmpty()) {
        address.add(place);
      }
      String country = rs.getString("country_code");
      if (!address.isEmpty() && country != null && !"CA".equals(country)) {
        address.add(country);
      }
      return new PrintSettings(rs.getString("name"), List.copyOf(address), rs.getString("phone"),
          rs.getString("email"), rs.getString("gst_number"), rs.getString("qst_number"));
    }, companyId);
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
    return Jdbc.queryFirst(uow, "SELECT code FROM currencies WHERE company_id = ? AND id = ? AND deleted_at IS NULL",
        rs -> rs.getString(1), companyId, currencyId);
  }

  /** Whether a live rate of the currency starts on the date, other than {@code excludeId} (null: none). */
  public boolean rateStartsOn(UnitOfWork uow, long companyId, long currencyId, LocalDate date, Long excludeId) {
    return Jdbc.queryFirst(uow, """
        SELECT 1 FROM exchange_rates
        WHERE company_id = ? AND currency_id = ? AND starting_date = ? AND deleted_at IS NULL
          AND id <> ?""", rs -> true, companyId, currencyId, date, excludeId == null ? 0L : excludeId)
        .isPresent();
  }

  /** The live, enabled rate of the currency that applies on the date: the latest starting on or before it. */
  public Optional<BigDecimal> findRate(UnitOfWork uow, long companyId, String currencyCode, LocalDate date) {
    return Jdbc.queryFirst(uow, """
        SELECT r.rate FROM exchange_rates r JOIN currencies c ON c.id = r.currency_id AND c.company_id = r.company_id
        WHERE r.company_id = ? AND c.code = ? AND r.starting_date <= ? AND r.deleted_at IS NULL AND r.is_enabled
        ORDER BY r.starting_date DESC LIMIT 1""", rs -> rs.getBigDecimal(1), companyId, currencyCode, date);
  }
}
