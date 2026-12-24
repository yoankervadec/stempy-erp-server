package com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerInfo;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerMatch;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.query.QueryTranslator;
import com.lesconstructionssapete.stempyerpserver.platform.query.Select;

/** What the customers module reads beyond the generic routes. Raw JDBC, no rules. */
public class CustomerRepository {

  /** A live customer of the company. */
  public Optional<CustomerInfo> find(UnitOfWork uow, long companyId, long id) {
    return Select.from(Customer.DEF).where(Customer.DEF.id().eq(id)).first(uow, companyId)
        .map(CustomerRepository::info);
  }

  /** Live customers of the company among {@code ids}, by id, read 500 at a time. */
  public Map<Long, CustomerInfo> findAll(UnitOfWork uow, long companyId, Collection<Long> ids) {
    Map<Long, CustomerInfo> out = new LinkedHashMap<>();
    java.util.List<Long> all = java.util.List.copyOf(new java.util.TreeSet<>(ids));
    for (int i = 0; i < all.size(); i += 500) {
      for (Customer c : Select.from(Customer.DEF)
          .where(Customer.DEF.id().in(all.subList(i, Math.min(all.size(), i + 500)))).list(uow, companyId)) {
        out.put(c.id(), info(c));
      }
    }
    return out;
  }

  /** Enabled live customers found by number, name or phone (CustomersApi.search). */
  public List<CustomerMatch> search(UnitOfWork uow, long companyId, String text, int limit) {
    String wanted = text.strip();
    String like = " LIKE ? ESCAPE '" + QueryTranslator.LIKE_ESCAPE + "'";
    List<Object> params = new ArrayList<>(List.of(companyId, QueryTranslator.escapeLike(wanted) + "%"));
    StringBuilder where = new StringBuilder("customer_no").append(like).append(" OR (");
    String[] words = wanted.split("\\s+");
    for (int i = 0; i < words.length; i++) {
      where.append(i == 0 ? "" : " AND ").append("name").append(like);
      params.add("%" + QueryTranslator.escapeLike(words[i]) + "%");
    }
    where.append(')');
    String digits = phoneDigits(wanted);
    if (digits != null) {
      where.append(" OR REGEXP_REPLACE(phone, '[^0-9]', '') LIKE ?");
      params.add("%" + digits + "%");
    }
    params.add(wanted);
    params.add(limit);
    return Jdbc.queryList(uow, "SELECT id, customer_no, name, phone, city FROM customers"
        + " WHERE company_id = ? AND deleted_at IS NULL AND is_enabled AND (" + where + ")"
        + " ORDER BY (customer_no = ?) DESC, name, id LIMIT ?",
        rs -> new CustomerMatch(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)),
        params.toArray());
  }

  /** The digits of a text that is a phone number or part of one (3 or more), the country's 1 left out; else null. */
  private static String phoneDigits(String text) {
    if (!text.matches("[0-9 ()+./-]+")) {
      return null;
    }
    String digits = text.replaceAll("[^0-9]", "");
    if (digits.length() == 11 && digits.startsWith("1")) {
      digits = digits.substring(1); // kept with or without it
    }
    return digits.length() < 3 ? null : digits;
  }

  private static CustomerInfo info(Customer c) {
    return new CustomerInfo(c.id(), c.customerNo(), c.name(), c.addressLine1(), c.addressLine2(), c.city(),
        c.provinceCode(), c.postalCode(), c.countryCode(), c.currencyId(), c.language(), c.isEnabled(),
        c.creditLimit(), c.paymentDays(), c.taxExemptionCode() == null ? null
            : new CustomersApi.TaxExemptionOnFile(c.taxExemptionCode(), c.taxExemptionNumber(),
                c.taxExemptionExpires()));
  }

  /**
   * A live customer of the company, locked until the caller ends: credit
   * checks of one customer run one after the other (§33.15 step 7).
   */
  public Optional<CustomerInfo> lock(UnitOfWork uow, long companyId, long id) {
    return Select.from(Customer.DEF).where(Customer.DEF.id().eq(id)).forUpdate().first(uow, companyId)
        .map(CustomerRepository::info);
  }

  /** Whether a customer of the company has this number, deleted ones included (their numbers stay taken). */
  public boolean numberTaken(UnitOfWork uow, long companyId, String customerNo) {
    return Select.from(Customer.DEF).includeDeleted().where(Customer.CUSTOMER_NO.eq(customerNo))
        .exists(uow, companyId);
  }
}
