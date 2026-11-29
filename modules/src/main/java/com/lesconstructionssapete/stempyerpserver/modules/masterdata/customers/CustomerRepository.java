package com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers;

import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerInfo;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;

/** What the customers module reads beyond the generic routes. Raw JDBC, no rules. */
public class CustomerRepository {

  /** A live customer of the company. */
  public Optional<CustomerInfo> find(UnitOfWork uow, long companyId, long id) {
    return Jdbc.queryFirst(uow, """
        SELECT id, customer_no, name, address_line1, address_line2, city, province_code, postal_code, country_code,
               currency_id, language, is_enabled
        FROM customers WHERE id = ? AND company_id = ? AND deleted_at IS NULL""",
        rs -> new CustomerInfo(rs.getLong("id"), rs.getString("customer_no"), rs.getString("name"),
            rs.getString("address_line1"), rs.getString("address_line2"), rs.getString("city"),
            rs.getString("province_code"), rs.getString("postal_code"), rs.getString("country_code"),
            rs.getLong("currency_id"), rs.getString("language"), rs.getBoolean("is_enabled")),
        id, companyId);
  }

  /** Whether a customer of the company has this number, deleted ones included (their numbers stay taken). */
  public boolean numberTaken(UnitOfWork uow, long companyId, String customerNo) {
    return Jdbc.queryFirst(uow, "SELECT 1 FROM customers WHERE company_id = ? AND customer_no = ?",
        rs -> true, companyId, customerNo).isPresent();
  }
}
