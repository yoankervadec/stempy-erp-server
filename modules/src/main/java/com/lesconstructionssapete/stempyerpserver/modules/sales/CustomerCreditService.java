package com.lesconstructionssapete.stempyerpserver.modules.sales;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Optional;

import com.lesconstructionssapete.stempyerpserver.modules.company.CompanyApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.customers.CustomersApi.CustomerInfo;
import com.lesconstructionssapete.stempyerpserver.modules.sales.CustomerLedgerRepository.Balance;
import com.lesconstructionssapete.stempyerpserver.modules.sales.SalesApi.CreditStanding;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.FindDefaultPaymentDaysOperation;
import com.lesconstructionssapete.stempyerpserver.modules.sales.operations.LoadCustomerBalanceOperation;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.error.ResourceNotFoundException;
import com.lesconstructionssapete.stempyerpserver.platform.security.PermissionChecker;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * A customer's credit (docs/ARCHITECTURE.md §33.15 step 7): what is open on
 * their ledger against their credit limit. The check a sale on account
 * passes (back-office posting, SalesApi.creditCheck for the till), and the
 * customer's balance as a report.
 */
public class CustomerCreditService {

  /** Reading the customer ledger is enough to see a customer's balance. */
  public static final String READ = SalesModule.LEDGER + ".read";
  /** Post a back-office invoice past the customer's credit limit, or to a customer without an account. */
  public static final String OVER_LIMIT_PERMISSION = "sales.invoice.overCreditLimit";

  /**
   * salesCustomerBalance: one customer's credit, in the base currency.
   *
   * @param creditLimit   null: no account
   * @param available     the limit less the balance; null without a limit
   * @param overdue       owed past its due date as of today
   * @param oldestDueDate of what is owed; null when nothing is
   * @param paymentDays   the customer's own, else the company's default
   */
  public record CustomerBalance(long customerId, String currency, BigDecimal balance, BigDecimal creditLimit,
      BigDecimal available, BigDecimal overdue, LocalDate oldestDueDate, long openEntries, long paymentDays) {
  }

  private final UnitOfWorkFactory uowFactory;
  private final PermissionChecker permissions;
  private final CustomersApi customers;
  private final CompanyApi company;
  private final LoadCustomerBalanceOperation loadBalance;
  private final FindDefaultPaymentDaysOperation findDefaultPaymentDays;

  public CustomerCreditService(UnitOfWorkFactory uowFactory, PermissionChecker permissions, CustomersApi customers,
      CompanyApi company, LoadCustomerBalanceOperation loadBalance,
      FindDefaultPaymentDaysOperation findDefaultPaymentDays) {
    this.uowFactory = uowFactory;
    this.permissions = permissions;
    this.customers = customers;
    this.company = company;
    this.loadBalance = loadBalance;
    this.findDefaultPaymentDays = findDefaultPaymentDays;
  }

  /**
   * SalesApi.creditCheck: the customer locked, then their balance against
   * their limit with {@code amount} added. Empty for no live customer. The
   * balance is a locking read: a check that waited for the customer's lock
   * sees what the one before it wrote, not its transaction's older snapshot.
   */
  Optional<CreditStanding> check(UnitOfWork uow, long companyId, long customerId, BigDecimal amount) {
    return customers.lock(uow, companyId, customerId).map(c -> {
      Balance b = loadBalance.execute(uow, new LoadCustomerBalanceOperation.Input(companyId, customerId,
          null, true));
      return CreditCheck.check(c.creditLimit(), b.balance(), amount);
    });
  }

  /** The customer's payment days, else the company's default (§33.15 step 7a). */
  long paymentDays(UnitOfWork uow, long companyId, long customerId) {
    Long days = customers.customer(uow, companyId, customerId).map(CustomerInfo::paymentDays).orElse(null);
    return days != null ? days
        : findDefaultPaymentDays.execute(uow, companyId).orElse((long) SalesSetup.DEFAULT_DAYS);
  }

  /** GET /sales/reports/customer-balance?customerId (sales.customerLedger.read). 404 for no live customer. */
  public CustomerBalance balance(RequestContext rc, long customerId) {
    permissions.require(rc, READ);
    long companyId = rc.companyId();
    return uowFactory.executeReadOnly(uow -> {
      CustomerInfo c = customers.customer(uow, companyId, customerId)
          .orElseThrow(() -> new ResourceNotFoundException("NOT_FOUND", "customer not found"));
      Balance b = loadBalance.execute(uow, new LoadCustomerBalanceOperation.Input(companyId, customerId,
          rc.today(), false));
      long days = paymentDays(uow, companyId, customerId);
      return new CustomerBalance(customerId, company.baseCurrency(uow, companyId).getCurrencyCode(), b.balance(),
          c.creditLimit(), c.creditLimit() == null ? null : c.creditLimit().subtract(b.balance()), b.overdue(),
          b.oldestDueDate(), b.openEntries(), days);
    });
  }
}
