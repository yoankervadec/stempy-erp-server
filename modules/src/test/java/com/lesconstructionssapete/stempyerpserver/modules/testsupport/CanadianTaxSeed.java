package com.lesconstructionssapete.stempyerpserver.modules.testsupport;

import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;

/**
 * The Canadian tax data of one company, as tests use it: what the
 * seed of V4__tax.sql was, until setup profiles (docs/FOUNDATION.md F11)
 * provide it. Tax data is each company's own (F7), so TestSeed.company()
 * applies this to every company it creates. Verify before production use.
 *
 * Jurisdictions CA and its provinces and territories; categories STANDARD,
 * ZERO_RATED and EXEMPT; the GST, QST, HST and PST rates (Nova Scotia's
 * change on 2025-04-01 included); a group per province; a STANDARD rule per
 * province and no tax for ZERO_RATED and EXEMPT everywhere.
 */
public final class CanadianTaxSeed {

  private record Jurisdiction(String code, String name) {
  }

  private record Rate(String code, String description, String jurisdiction, String kind, String rate,
      int recoverable, int calculationOrder, String validFrom, String validTo) {
  }

  private record Group(String code, String description) {
  }

  private record GroupLine(String group, String rate, int sortOrder) {
  }

  private record Rule(String jurisdiction, String group, String validFrom) {
  }

  private static final List<Jurisdiction> PROVINCES = List.of(
      new Jurisdiction("CA-AB", "Alberta"),
      new Jurisdiction("CA-BC", "British Columbia"),
      new Jurisdiction("CA-MB", "Manitoba"),
      new Jurisdiction("CA-NB", "New Brunswick"),
      new Jurisdiction("CA-NL", "Newfoundland and Labrador"),
      new Jurisdiction("CA-NS", "Nova Scotia"),
      new Jurisdiction("CA-NT", "Northwest Territories"),
      new Jurisdiction("CA-NU", "Nunavut"),
      new Jurisdiction("CA-ON", "Ontario"),
      new Jurisdiction("CA-PE", "Prince Edward Island"),
      new Jurisdiction("CA-QC", "Quebec"),
      new Jurisdiction("CA-SK", "Saskatchewan"),
      new Jurisdiction("CA-YT", "Yukon"));

  /** Code and description. */
  private static final List<String[]> CATEGORIES = List.of(
      new String[] {"STANDARD", "Taxable at the full rates of the place of supply"},
      new String[] {"ZERO_RATED", "Taxable at 0 % (e.g. basic groceries, exports): input tax credits allowed"},
      new String[] {"EXEMPT", "Not taxable (e.g. most residential rents): no input tax credits"});

  /** calculation_order only matters for compound rates (none today). */
  private static final List<Rate> RATES = List.of(
      new Rate("GST_5", "Goods and Services Tax 5 %", "CA", "GST", "5", 100, 0, "2008-01-01", null),
      new Rate("QST_9_975", "Quebec Sales Tax 9.975 %", "CA-QC", "QST", "9.975", 100, 1, "2013-01-01", null),
      new Rate("ON_HST_13", "Ontario Harmonized Sales Tax 13 %", "CA-ON", "HST", "13", 100, 0, "2010-07-01", null),
      new Rate("NB_HST_15", "New Brunswick Harmonized Sales Tax 15 %", "CA-NB", "HST", "15", 100, 0, "2016-07-01",
          null),
      new Rate("NL_HST_15", "Newfoundland and Labrador Harmonized Sales Tax 15 %", "CA-NL", "HST", "15", 100, 0,
          "2016-07-01", null),
      new Rate("NS_HST_15", "Nova Scotia Harmonized Sales Tax 15 %", "CA-NS", "HST", "15", 100, 0, "2010-07-01",
          "2025-03-31"),
      new Rate("NS_HST_14", "Nova Scotia Harmonized Sales Tax 14 %", "CA-NS", "HST", "14", 100, 0, "2025-04-01",
          null),
      new Rate("PE_HST_15", "Prince Edward Island Harmonized Sales Tax 15 %", "CA-PE", "HST", "15", 100, 0,
          "2016-10-01", null),
      new Rate("BC_PST_7", "British Columbia Provincial Sales Tax 7 %", "CA-BC", "PST", "7", 0, 1, "2013-04-01", null),
      new Rate("MB_RST_7", "Manitoba Retail Sales Tax 7 %", "CA-MB", "PST", "7", 0, 1, "2019-07-01", null),
      new Rate("SK_PST_6", "Saskatchewan Provincial Sales Tax 6 %", "CA-SK", "PST", "6", 0, 1, "2017-03-23", null));

  private static final List<Group> GROUPS = List.of(
      new Group("CA_GST", "GST only (AB, NT, NU, YT)"),
      new Group("QC_GST_QST", "Quebec: GST + QST"),
      new Group("ON_HST", "Ontario: HST"),
      new Group("NB_HST", "New Brunswick: HST"),
      new Group("NL_HST", "Newfoundland and Labrador: HST"),
      new Group("NS_HST", "Nova Scotia: HST"),
      new Group("PE_HST", "Prince Edward Island: HST"),
      new Group("BC_GST_PST", "British Columbia: GST + PST"),
      new Group("MB_GST_RST", "Manitoba: GST + RST"),
      new Group("SK_GST_PST", "Saskatchewan: GST + PST"));

  /** A group holds every version of its rates; the document date picks one. */
  private static final List<GroupLine> GROUP_LINES = List.of(
      new GroupLine("CA_GST", "GST_5", 0),
      new GroupLine("QC_GST_QST", "GST_5", 0),
      new GroupLine("QC_GST_QST", "QST_9_975", 1),
      new GroupLine("ON_HST", "ON_HST_13", 0),
      new GroupLine("NB_HST", "NB_HST_15", 0),
      new GroupLine("NL_HST", "NL_HST_15", 0),
      new GroupLine("NS_HST", "NS_HST_15", 0),
      new GroupLine("NS_HST", "NS_HST_14", 0),
      new GroupLine("PE_HST", "PE_HST_15", 0),
      new GroupLine("BC_GST_PST", "GST_5", 0),
      new GroupLine("BC_GST_PST", "BC_PST_7", 1),
      new GroupLine("MB_GST_RST", "GST_5", 0),
      new GroupLine("MB_GST_RST", "MB_RST_7", 1),
      new GroupLine("SK_GST_PST", "GST_5", 0),
      new GroupLine("SK_GST_PST", "SK_PST_6", 1));

  /** STANDARD supplies: the group of the place of supply, from the date its current rates start. */
  private static final List<Rule> STANDARD_RULES = List.of(
      new Rule("CA-AB", "CA_GST", "2008-01-01"),
      new Rule("CA-NT", "CA_GST", "2008-01-01"),
      new Rule("CA-NU", "CA_GST", "2008-01-01"),
      new Rule("CA-YT", "CA_GST", "2008-01-01"),
      new Rule("CA-QC", "QC_GST_QST", "2013-01-01"),
      new Rule("CA-ON", "ON_HST", "2010-07-01"),
      new Rule("CA-NB", "NB_HST", "2016-07-01"),
      new Rule("CA-NL", "NL_HST", "2016-07-01"),
      new Rule("CA-NS", "NS_HST", "2010-07-01"),
      new Rule("CA-PE", "PE_HST", "2016-10-01"),
      new Rule("CA-BC", "BC_GST_PST", "2013-04-01"),
      new Rule("CA-MB", "MB_GST_RST", "2019-07-01"),
      new Rule("CA-SK", "SK_GST_PST", "2017-03-23"));

  private CanadianTaxSeed() {
  }

  /** Inserts the whole set for {@code companyId}. */
  static void apply(TestSeed seed, long companyId) throws SQLException {
    seed.insert("tax_jurisdictions", "company_id", companyId, "code", "CA", "name", "Canada");
    long ca = seed.idOf("tax_jurisdictions", companyId, "CA");
    for (Jurisdiction j : PROVINCES) {
      seed.insert("tax_jurisdictions", "company_id", companyId, "code", j.code(), "name", j.name(), "parent_id", ca);
    }
    for (String[] c : CATEGORIES) {
      seed.insert("tax_categories", "company_id", companyId, "code", c[0], "description", c[1]);
    }
    for (Rate r : RATES) {
      seed.insert("tax_rates", "company_id", companyId, "code", r.code(), "description", r.description(),
          "jurisdiction_id", seed.idOf("tax_jurisdictions", companyId, r.jurisdiction()), "tax_kind", r.kind(),
          "rate", r.rate(), "is_compound", false, "recoverable_percent", r.recoverable(),
          "calculation_order", r.calculationOrder(), "valid_from_date", LocalDate.parse(r.validFrom()),
          "valid_to_date", r.validTo() == null ? null : LocalDate.parse(r.validTo()));
    }
    for (Group g : GROUPS) {
      seed.insert("tax_groups", "company_id", companyId, "code", g.code(), "description", g.description());
    }
    for (GroupLine l : GROUP_LINES) {
      seed.insert("tax_group_lines", "company_id", companyId, "tax_group_id", seed.idOf("tax_groups", companyId,
          l.group()), "tax_rate_id", seed.idOf("tax_rates", companyId, l.rate()), "sort_order", l.sortOrder());
    }
    long standard = seed.idOf("tax_categories", companyId, "STANDARD");
    for (Rule r : STANDARD_RULES) {
      seed.insert("tax_rules", "company_id", companyId, "jurisdiction_id",
          seed.idOf("tax_jurisdictions", companyId, r.jurisdiction()), "tax_category_id", standard,
          "tax_group_id", seed.idOf("tax_groups", companyId, r.group()), "valid_from_date",
          LocalDate.parse(r.validFrom()));
    }
    // ZERO_RATED and EXEMPT: no tax, everywhere
    for (String category : List.of("ZERO_RATED", "EXEMPT")) {
      long categoryId = seed.idOf("tax_categories", companyId, category);
      for (Jurisdiction j : PROVINCES) {
        seed.insert("tax_rules", "company_id", companyId, "jurisdiction_id",
            seed.idOf("tax_jurisdictions", companyId, j.code()), "tax_category_id", categoryId, "tax_group_id",
            null, "valid_from_date", LocalDate.of(2008, 1, 1));
      }
    }
  }
}
