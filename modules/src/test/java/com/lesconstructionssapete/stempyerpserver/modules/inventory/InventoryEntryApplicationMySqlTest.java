package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.junit.jupiter.api.AfterAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.EntryType;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.Movement;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.PostedMovement;
import com.lesconstructionssapete.stempyerpserver.modules.inventory.InventoryApi.PostingRequest;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.MySqlTestStack;
import com.lesconstructionssapete.stempyerpserver.modules.testsupport.TestSeed;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.web.RequestContext;

/**
 * Entry application (docs/ARCHITECTURE.md §30.4, §33.15 step 9a1) through
 * InventoryApi.post, against the real schema: the oldest entries taken first,
 * stock below zero filled by the next receipt, returns as new open entries,
 * random postings with the open entries tied to on hand, the migration's
 * rebuild giving what the postings left, and postings at once.
 *
 * Locations of ACME: 1 WH-STOCK (warns), 2 MTL-FLOOR (ALLOW). Products P-1 to
 * P-40, a fallback cost of 2 each, one or a few per test.
 */
class InventoryEntryApplicationMySqlTest {

  private static final long ACME = 2;
  private static final long U1 = 2;
  private static final long WH = 1, FLOOR = 2;
  private static final LocalDate D1 = LocalDate.of(2026, 12, 1);
  private static final LocalDate D2 = LocalDate.of(2026, 12, 2);
  private static final LocalDate D3 = LocalDate.of(2026, 12, 3);

  private static MySqlTestStack stack;
  private static UnitOfWorkFactory uow;
  private static InventoryApi inventory;
  private static final RequestContext RC = new RequestContext("test", U1, ACME, Set.of());

  @BeforeAll
  @SuppressWarnings("unused")
  static void startStack() throws Exception {
    stack = MySqlTestStack.start(InventoryEntryApplicationMySqlTest.class, AuthSettings.defaults(),
        InventoryEntryApplicationMySqlTest::seed);
    uow = new UnitOfWorkFactory(stack.dataSource());
    inventory = stack.services().get(InventoryApi.class);
  }

  @AfterAll
  @SuppressWarnings("unused")
  static void stopStack() {
    if (stack != null) {
      stack.close();
    }
  }

  private static void seed(TestSeed seed) throws SQLException {
    seed.company(ACME, "ACME");
    seed.user(U1, "U1", "Admin", ACME);
    seed.member(U1, ACME);
    seed.st().execute(
        """
            INSERT INTO sites (id, company_id, code, name, kind, created_by, updated_by, version, country_code, is_enabled, created_at, updated_at) VALUES
              (1, 2, 'WH', 'Warehouse', 'WAREHOUSE', 2, 2, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (2, 2, 'MTL', 'Montreal', 'STORE', 2, 2, 0, 'CA', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.st().execute(
        """
            INSERT INTO locations (id, company_id, site_id, code, name, purpose, is_sellable, negative_policy,
                                   is_enabled, created_by, updated_by, version, created_at, updated_at) VALUES
              (1, 2, 1, 'WH-STOCK', 'Stock', 'STOCK', TRUE, NULL, TRUE, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP()),
              (2, 2, 2, 'MTL-FLOOR', 'Floor', 'DISPLAY', TRUE, 'ALLOW', TRUE, 2, 2, 0, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    seed.st().execute(
        """
            INSERT INTO product_categories (id, company_id, code, description, created_by, updated_by, version, is_enabled, created_at, updated_at) VALUES
              (1, 2, 'HW', 'Hardware', 2, 2, 0, TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())""");
    StringBuilder products = new StringBuilder("""
        INSERT INTO products (id, company_id, product_no, name, type, unit_cost, unit_of_measure_id, sales_unit_id, price_unit_id,
                              unit_amount, currency_id, product_category_id, created_by, updated_by, version, tax_category_code,
                              costing_method, is_enabled, created_at, updated_at) VALUES """);
    long unit = seed.idOf("units_of_measure", ACME, "UN");
    String acme = unit + ", " + unit + ", " + unit + ", 1, " + seed.idOf("currencies", ACME, "CAD");
    for (int i = 1; i <= 40; i++) {
      products.append(i == 1 ? "" : ", ").append("(").append(i).append(", 2, 'P-").append(i)
          .append("', 'Product ").append(i).append("', 'INVENTORY', 2, ").append(acme)
          .append(", 1, 2, 2, 0, 'STANDARD', 'AVERAGE', TRUE, UTC_TIMESTAMP(), UTC_TIMESTAMP())");
    }
    seed.st().execute(products.toString());
  }

  // ---- helpers ----

  private static BigDecimal d(String s) {
    return new BigDecimal(s);
  }

  private static PostedMovement post(LocalDate date, EntryType type, long product, long location, String quantity) {
    return post(date, Movement.of(type, product, location, d(quantity)));
  }

  private static PostedMovement post(LocalDate date, Movement m) {
    return uow.execute(u -> inventory.post(u, RC, PostingRequest.of(date, "test", null, "T").movement(m)))
        .movements().get(0);
  }

  /** "id remaining" of the product's open entries at the location, oldest first. */
  private static List<String> open(long product, long location) {
    return uow.executeReadOnly(u -> Jdbc.queryList(u, """
        SELECT id, remaining_quantity FROM inventory_entries
        WHERE product_id = ? AND location_id = ? AND is_open = TRUE ORDER BY posting_date, id""",
        rs -> rs.getLong(1) + " " + rs.getBigDecimal(2).stripTrailingZeros().toPlainString(), product, location));
  }

  /** "inbound outbound quantity" of the product's applications, in order. */
  private static List<String> applications(long product) {
    return uow.executeReadOnly(u -> Jdbc.queryList(u, """
        SELECT inbound_entry_id, outbound_entry_id, quantity FROM inventory_entry_applications
        WHERE product_id = ? ORDER BY id""",
        rs -> rs.getLong(1) + " " + rs.getLong(2) + " " + rs.getBigDecimal(3).stripTrailingZeros().toPlainString(),
        product));
  }

  /**
   * At every (product, location): the open entries sum to on hand and are of
   * one sign; is_open says whether something is open; every entry's quantity
   * is its remaining plus its applications.
   */
  private static void assertLedgerConsistent() {
    List<String> problems = uow.executeReadOnly(u -> {
      List<String> out = new ArrayList<>();
      out.addAll(Jdbc.queryList(u, """
          SELECT b.product_id, b.location_id FROM inventory_balances b
          LEFT JOIN inventory_entries e ON e.product_id = b.product_id AND e.location_id = b.location_id
            AND e.is_open = TRUE
          GROUP BY b.id, b.product_id, b.location_id, b.on_hand
          HAVING b.on_hand <> COALESCE(SUM(e.remaining_quantity), 0)
            OR (MIN(e.remaining_quantity) < 0 AND MAX(e.remaining_quantity) > 0)""",
          rs -> "open entries vs on hand at " + rs.getLong(1) + "@" + rs.getLong(2)));
      out.addAll(Jdbc.queryList(u, """
          SELECT id FROM inventory_entries
          WHERE is_open <> (remaining_quantity <> 0)
            OR (quantity > 0 AND (remaining_quantity < 0 OR remaining_quantity > quantity))
            OR (quantity < 0 AND (remaining_quantity > 0 OR remaining_quantity < quantity))""",
          rs -> "remaining out of range on entry " + rs.getLong(1)));
      out.addAll(Jdbc.queryList(u, """
          SELECT e.id, e.quantity, e.remaining_quantity, COALESCE(SUM(a.quantity), 0) FROM inventory_entries e
          LEFT JOIN inventory_entry_applications a ON a.inbound_entry_id = e.id OR a.outbound_entry_id = e.id
          GROUP BY e.id, e.quantity, e.remaining_quantity
          HAVING ABS(e.quantity) <> ABS(e.remaining_quantity) + COALESCE(SUM(a.quantity), 0)""",
          rs -> "applications don't add up on entry " + rs.getLong(1) + " (quantity "
              + rs.getBigDecimal(2).toPlainString() + ", remaining " + rs.getBigDecimal(3).toPlainString()
              + ", applied " + rs.getBigDecimal(4).toPlainString() + ")"));
      return out;
    });
    assertEquals(List.of(), problems);
  }

  // ---- cases ----

  @Test
  void anOutboundEntryTakesTheOldestFirstByPostingDate() {
    long late = post(D2, EntryType.POSITIVE_ADJ, 1, WH, "5").entryId();
    long early = post(D1, EntryType.POSITIVE_ADJ, 1, WH, "3").entryId(); // backdated: older though written later
    long sale = post(D3, EntryType.SALE, 1, WH, "-6").entryId();
    assertEquals(List.of(late + " 2"), open(1, WH));
    assertEquals(List.of(early + " " + sale + " 3", late + " " + sale + " 3"), applications(1));
    assertLedgerConsistent();
  }

  @Test
  void stockBelowZeroStaysOpenUntilTheNextReceiptFillsIt() {
    long in1 = post(D1, EntryType.POSITIVE_ADJ, 2, FLOOR, "3").entryId();
    long sale = post(D1, EntryType.SALE, 2, FLOOR, "-5").entryId();
    assertEquals(List.of(sale + " -2"), open(2, FLOOR));
    long in2 = post(D2, EntryType.POSITIVE_ADJ, 2, FLOOR, "10").entryId();
    assertEquals(List.of(in2 + " 8"), open(2, FLOOR));
    assertEquals(List.of(in1 + " " + sale + " 3", in2 + " " + sale + " 2"), applications(2));
    assertLedgerConsistent();
  }

  @Test
  void aReturnIsANewOpenEntry() {
    post(D1, EntryType.POSITIVE_ADJ, 3, WH, "5");
    long sale = post(D1, EntryType.SALE, 3, WH, "-5").entryId();
    assertEquals(List.of(), open(3, WH));
    long back = post(D2, Movement.of(EntryType.SALE_RETURN, 3, WH, d("2")).appliesTo(sale)).entryId();
    assertEquals(List.of(back + " 2"), open(3, WH));
    assertLedgerConsistent();
  }

  @Test
  void aCountEitherWayAppliesLikeAnyMovement() {
    long in = post(D1, EntryType.POSITIVE_ADJ, 4, WH, "5").entryId();
    post(D2, EntryType.COUNT, 4, WH, "-2");
    assertEquals(List.of(in + " 3"), open(4, WH));
    long up = post(D3, EntryType.COUNT, 4, WH, "1.5").entryId();
    assertEquals(List.of(in + " 3", up + " 1.5"), open(4, WH));
    assertLedgerConsistent();
  }

  /**
   * Random postings in date order on a few products and both locations: the
   * ledger stays consistent, and the migration's rebuild of what is open
   * gives exactly what the postings left.
   */
  @Test
  void randomPostingsStayConsistentAndTheMigrationRebuildsTheSameOpenEntries() throws Exception {
    Random random = new Random(20261223);
    long[] products = {10, 11, 12};
    long[] locations = {WH, FLOOR};
    for (int i = 0; i < 300; i++) {
      long product = products[random.nextInt(products.length)];
      long location = locations[random.nextInt(locations.length)];
      BigDecimal q = BigDecimal.valueOf(random.nextInt(4000) - 2000, 2);
      if (q.signum() == 0) {
        continue;
      }
      EntryType type = q.signum() > 0 ? EntryType.POSITIVE_ADJ : EntryType.SALE;
      // in date order, several postings a day
      post(D1.plusDays(i / 7), Movement.of(type, product, location, q));
    }
    assertLedgerConsistent();

    String rebuilt = "SELECT id, remaining_quantity, is_open FROM inventory_entries WHERE product_id IN (10, 11, 12)"
        + " ORDER BY id";
    List<String> posted = uow.executeReadOnly(u -> Jdbc.queryList(u, rebuilt,
        rs -> rs.getLong(1) + " " + rs.getBigDecimal(2).stripTrailingZeros().toPlainString() + " " + rs.getBoolean(3)));
    String migration;
    try (InputStream in = getClass().getClassLoader()
        .getResourceAsStream("db/migration/V35__inventory_entry_application.sql")) {
      assertNotNull(in, "the migration is on the classpath");
      migration = new String(in.readAllBytes(), StandardCharsets.UTF_8);
    }
    // the rebuild of the entries' remaining quantities, scoped to this test's products
    String update = migration.substring(migration.indexOf("UPDATE `inventory_entries` e"));
    String rebuild = update.substring(0, update.indexOf(';')) + " WHERE e.product_id IN (10, 11, 12)";
    uow.execute(u -> {
      Jdbc.update(u, "UPDATE inventory_entries SET remaining_quantity = 0, is_open = FALSE"
          + " WHERE product_id IN (10, 11, 12)");
      Jdbc.update(u, rebuild);
      return null;
    });
    List<String> again = uow.executeReadOnly(u -> Jdbc.queryList(u, rebuilt,
        rs -> rs.getLong(1) + " " + rs.getBigDecimal(2).stripTrailingZeros().toPlainString() + " " + rs.getBoolean(3)));
    assertEquals(posted, again);
  }

  /** Four writers posting on the same products in random orders: no deadlock, nothing lost. */
  @Test
  void postingsAtOnceKeepTheLedgerConsistent() throws Exception {
    long[] products = {20, 21, 22};
    // the balances exist first: first postings at new (product, location) pairs at once can deadlock creating
    // their balance rows (gap locks on the unique key, §30.12); with the rows there, nothing does
    for (long p : products) {
      post(D1, EntryType.POSITIVE_ADJ, p, WH, "50");
      post(D1, EntryType.POSITIVE_ADJ, p, FLOOR, "50");
    }
    ExecutorService pool = Executors.newFixedThreadPool(4);
    try {
      List<Callable<Void>> tasks = new ArrayList<>();
      for (int t = 0; t < 4; t++) {
        Random random = new Random(100 + t);
        tasks.add(() -> {
          for (int i = 0; i < 40; i++) {
            PostingRequest r = PostingRequest.of(D1.plusDays(random.nextInt(5)), "test", null, "T");
            for (long p : products) {
              BigDecimal q = BigDecimal.valueOf(random.nextInt(2000) - 1000, 2);
              if (q.signum() != 0) {
                r = r.movement(Movement.of(q.signum() > 0 ? EntryType.POSITIVE_ADJ : EntryType.SALE, p,
                    random.nextBoolean() ? WH : FLOOR, q));
              }
            }
            if (!r.movements().isEmpty()) {
              PostingRequest request = r;
              uow.execute(u -> inventory.post(u, RC, request));
            }
          }
          return null;
        });
      }
      for (Future<Void> f : pool.invokeAll(tasks)) {
        f.get();
      }
    } finally {
      pool.shutdownNow();
    }
    assertLedgerConsistent();
  }
}
