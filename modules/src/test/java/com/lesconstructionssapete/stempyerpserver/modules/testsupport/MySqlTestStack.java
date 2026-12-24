package com.lesconstructionssapete.stempyerpserver.modules.testsupport;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.flywaydb.core.Flyway;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.lesconstructionssapete.stempyerpserver.modules.AllModules;
import com.lesconstructionssapete.stempyerpserver.modules.users.AuthSettings;
import com.lesconstructionssapete.stempyerpserver.modules.users.UsersApi;
import com.lesconstructionssapete.stempyerpserver.platform.config.Settings;
import com.lesconstructionssapete.stempyerpserver.platform.db.DataSources;
import com.lesconstructionssapete.stempyerpserver.platform.db.DatabaseConfig;
import com.lesconstructionssapete.stempyerpserver.platform.db.DatabaseMigrator;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWorkFactory;
import com.lesconstructionssapete.stempyerpserver.platform.events.outbox.Outbox;
import com.lesconstructionssapete.stempyerpserver.platform.module.ERPModule;
import com.lesconstructionssapete.stempyerpserver.platform.module.ModuleHost;
import com.lesconstructionssapete.stempyerpserver.platform.module.ServiceRegistry;
import com.lesconstructionssapete.stempyerpserver.platform.pdf.PdfSettings;
import com.lesconstructionssapete.stempyerpserver.platform.scheduler.Scheduler;
import com.lesconstructionssapete.stempyerpserver.platform.security.AuthFilter;
import com.lesconstructionssapete.stempyerpserver.platform.security.PasswordHasher;
import com.lesconstructionssapete.stempyerpserver.platform.web.JsonMapperFactory;
import com.lesconstructionssapete.stempyerpserver.platform.web.Routes;
import com.lesconstructionssapete.stempyerpserver.platform.web.WebServer;
import com.lesconstructionssapete.stempyerpserver.platform.web.WebServerConfig;
import com.zaxxer.hikari.HikariDataSource;

import io.github.cdimascio.dotenv.Dotenv;

/**
 * The whole server against the local MySQL, started like Main (AllModules +
 * ModuleHost): fresh schema (Flyway clean + migrate), test-specific seed
 * data (TestSeed: companies filled from setup profiles, like production),
 * the real AuthFilter, a real HTTP port.
 *
 * Connection settings come from the repository's .env (DATABASE_HOST, _PORT,
 * _USER, _PASSWORD) and pool / URL settings from db.properties, like Main. The database
 * is TEST_DATABASE_NAME (default stempy_erp_test), never DATABASE_NAME: every
 * start WIPES it. As a guard, the name must end in "_test". The Docker MySQL
 * ({@code ./dev deps up}) creates it; on a MySQL of your own, one-time setup as
 * a MySQL admin:
 *
 * <pre>
 * CREATE DATABASE stempy_erp_test CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
 * GRANT ALL PRIVILEGES ON stempy_erp_test.* TO '&lt;DATABASE_USER&gt;'@'localhost';
 * </pre>
 *
 * When the database can't be reached, start() skips the calling test class
 * (and says why on the console) instead of failing the build, unless the
 * database is required: {@code ./mvnw verify -Dtests.requireDb=true} (or
 * STEMPY_REQUIRE_DB=true in the environment) fails instead. Run that before
 * merging to main, so a broken setup never passes as "all green".
 *
 * Test classes run one after another (Surefire's default), each starting from
 * the database as the migrations leave it, then its own seed, so they never
 * see each other's data. The schema is migrated once per run and reset between
 * classes (resetDatabase); -Dtests.freshSchema=true drops and migrates it for
 * every class, as before 2026-12-03.
 */
public final class MySqlTestStack implements AutoCloseable {

  /**
   * Fast hashing so seeding and logins don't cost 0.3s each. Production uses the
   * default.
   */
  public static final PasswordHasher FAST_HASHER = new PasswordHasher(1_000);

  private static final String DEFAULT_TEST_DATABASE = "stempy_erp_test";
  private static final ObjectMapper JSON = JsonMapperFactory.newObjectMapper();
  private static final HttpClient HTTP = HttpClient.newHttpClient();

  /**
   * Inserts the test's rows through TestSeed, once the modules are started
   * (a company is filled from setup profiles by the modules' own writes).
   * Runs with foreign key checks off (users reference themselves).
   */
  @FunctionalInterface
  public interface Seeder {
    void seed(TestSeed seed) throws SQLException;
  }

  private final HikariDataSource dataSource;
  private final HikariDataSource autonomousDataSource;
  private final WebServer server;
  private final ModuleHost host;

  private MySqlTestStack(HikariDataSource dataSource, HikariDataSource autonomousDataSource, WebServer server,
      ModuleHost host) {
    this.dataSource = dataSource;
    this.autonomousDataSource = autonomousDataSource;
    this.server = server;
    this.host = host;
  }

  public static MySqlTestStack start(Class<?> testClass, AuthSettings auth, Seeder seeder) throws SQLException {
    return start(testClass, auth, seeder, List.of());
  }

  /** As start(...), with test-only modules (e.g. an event recorder) after the real ones. */
  public static MySqlTestStack start(Class<?> testClass, AuthSettings auth, Seeder seeder, List<ERPModule> extra)
      throws SQLException {
    return start(testClass, auth, seeder, extra, Settings.empty());
  }

  /** As start(...), with other settings the modules read (e.g. pos.cardTerminal). */
  public static MySqlTestStack start(Class<?> testClass, AuthSettings auth, Seeder seeder, List<ERPModule> extra,
      Settings settings) throws SQLException {
    DatabaseConfig db = config(testClass);
    assumeReachable(testClass, db);
    resetDatabase(db);

    // The same startup as Main, apart from the hasher and the auth settings.
    List<ERPModule> modules = new ArrayList<>(AllModules.create(authSettings(auth).overriddenBy(settings), FAST_HASHER));
    modules.addAll(extra);
    var host = new ModuleHost(modules);
    host.configurePdf(PdfSettings.from(pdfSettings()));
    HikariDataSource dataSource = DataSources.create(db);
    HikariDataSource autonomousDataSource = DataSources.createAutonomous(db);
    try {
      host.start(new UnitOfWorkFactory(dataSource, autonomousDataSource));
      // routes first: the setup profiles write through the resources' rules (docs/ARCHITECTURE.md §34)
      WebServer server = host.startWebServer(new WebServerConfig("127.0.0.1", 0));
      try {
        seed(dataSource, seeder, host.services());
      } catch (RuntimeException | SQLException e) {
        server.stop();
        throw e;
      }
      return new MySqlTestStack(dataSource, autonomousDataSource, server, host);
    } catch (RuntimeException | SQLException e) {
      try (autonomousDataSource) {
        dataSource.close();
      }
      throw e;
    }
  }

  /** Every route the server serves. */
  public List<Routes.Route> routes() {
    return server.routes();
  }

  public UsersApi users() {
    return host.services().get(UsersApi.class);
  }

  /** Everything the modules published, as the server would see it. */
  public ServiceRegistry services() {
    return host.services();
  }

  /** For what the server does beyond HTTP, e.g. host().startScheduler(...); close() stops the scheduler and outbox. */
  public ModuleHost host() {
    return host;
  }

  public HikariDataSource dataSource() {
    return dataSource;
  }

  /** The factory the modules were started with (main pool plus its autonomous pool). */
  public UnitOfWorkFactory uowFactory() {
    return host.services().get(UnitOfWorkFactory.class);
  }

  /**
   * Logs in and returns the session token; fails the test if login doesn't
   * succeed.
   */
  public String login(String userNo, String password) throws IOException, InterruptedException {
    HttpResponse<String> r = send("POST", "/auth/login", loginBody(userNo, password), null);
    if (r.statusCode() != 200) {
      throw new AssertionError("login as " + userNo + " failed: " + r.statusCode() + " " + r.body());
    }
    return json(r).get("token").asText();
  }

  /**
   * The id of the company's row with this code (currencies, units, roles,
   * tax tables...; {@code column} for another code column: account_no).
   */
  public long idOf(String table, long companyId, String code) {
    return idOf(table, "code", companyId, code);
  }

  public long idOf(String table, String column, long companyId, String code) {
    try (Connection c = dataSource.getConnection()) {
      return TestSeed.idOf(c, table, column, companyId, code);
    } catch (SQLException e) {
      throw new IllegalStateException(e);
    }
  }

  public URI uri(String path) {
    return URI.create("http://127.0.0.1:" + server.port() + path);
  }

  public static String loginBody(String userNo, String password) {
    return "{\"userNo\":\"" + userNo + "\",\"password\":\"" + password + "\"}";
  }

  /** Sends a request; {@code body} and {@code token} may be null. */
  public HttpResponse<String> send(String method, String path, String body, String token)
      throws IOException, InterruptedException {
    return send(method, path, body, token, null);
  }

  /** As send(...), choosing the company with X-Company-Id when {@code companyId} isn't null. */
  public HttpResponse<String> send(String method, String path, String body, String token, Long companyId)
      throws IOException, InterruptedException {
    HttpRequest.Builder b = HttpRequest.newBuilder(uri(path))
        .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    if (body != null) {
      b.header("Content-Type", "application/json");
    }
    if (token != null) {
      b.header(AuthFilter.HEADER, "Bearer " + token);
    }
    if (companyId != null) {
      b.header(AuthFilter.COMPANY_HEADER, companyId.toString());
    }
    return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  /** As send(...), with more headers (X-Device-Key...). */
  public HttpResponse<String> send(String method, String path, String body, String token, Long companyId,
      Map<String, String> headers) throws IOException, InterruptedException {
    HttpRequest.Builder b = HttpRequest.newBuilder(uri(path))
        .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body));
    if (body != null) {
      b.header("Content-Type", "application/json");
    }
    if (token != null) {
      b.header(AuthFilter.HEADER, "Bearer " + token);
    }
    if (companyId != null) {
      b.header(AuthFilter.COMPANY_HEADER, companyId.toString());
    }
    headers.forEach(b::header);
    return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
  }

  /** As send(...), keeping the answer's bytes (a file: an xlsx export). */
  public HttpResponse<byte[]> sendForBytes(String method, String path, String body, String token)
      throws IOException, InterruptedException {
    HttpRequest.Builder b = HttpRequest.newBuilder(uri(path))
        .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
        .header("Content-Type", "application/json");
    if (token != null) {
      b.header(AuthFilter.HEADER, "Bearer " + token);
    }
    return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
  }

  public static JsonNode json(HttpResponse<String> r) throws IOException {
    return JSON.readTree(r.body());
  }

  @Override
  public void close() {
    try (autonomousDataSource; dataSource) {
      try {
        server.stop();
      } finally {
        try {
          host.services().get(Scheduler.class).stop(); // no-op unless a test started it
        } finally {
          host.services().get(Outbox.class).stop(); // likewise
        }
      }
      checkLiveKeys(); // once nothing writes any more
    }
  }

  // ---- setup ----

  /**
   * The schema as the migrations and the seed files left it, captured once per
   * JVM: every table with its rows (the reference data inserted) and its next
   * AUTO_INCREMENT value.
   */
  private record Baseline(Map<String, TableRows> tables) {
  }

  private record TableRows(List<String> columns, List<Object[]> rows, Long autoIncrement) {
  }

  private static final String FLYWAY_HISTORY = "flyway_schema_history";

  private static Baseline baseline;

  /**
   * Gives the calling class the database exactly as the migrations leave it.
   * The first class in the JVM (or every class with -Dtests.freshSchema=true)
   * drops and migrates the schema, then captures it; later ones empty every
   * table, put the captured rows back, reset the AUTO_INCREMENT counters a test
   * moved and drop the tables a test created. The same starting state for
   * about 0.1 s instead of 8 s of DDL per class (2026-12-03).
   */
  private static synchronized void resetDatabase(DatabaseConfig db) throws SQLException {
    if (baseline == null || Boolean.getBoolean("tests.freshSchema")) {
      Flyway.configure()
          .dataSource(db.jdbcUrl(), db.user(), db.password())
          .cleanDisabled(false)
          .load()
          .clean();
      DatabaseMigrator.migrate(db);
      baseline = capture(db);
      return;
    }
    try (Connection c = DriverManager.getConnection(db.jdbcUrl(), db.user(), db.password());
        Statement st = c.createStatement()) {
      st.execute("SET FOREIGN_KEY_CHECKS = 0");
      Map<String, Long> current = autoIncrements(st);
      for (String table : current.keySet()) {
        if (!baseline.tables().containsKey(table) && !table.equals(FLYWAY_HISTORY)) {
          st.execute("DROP TABLE `" + table + "`");
        }
      }
      for (Map.Entry<String, TableRows> e : baseline.tables().entrySet()) {
        String table = e.getKey();
        TableRows t = e.getValue();
        st.execute("DELETE FROM `" + table + "`");
        if (!t.rows().isEmpty()) {
          String sql = "INSERT INTO `" + table + "` (`" + String.join("`, `", t.columns()) + "`) VALUES ("
              + String.join(", ", Collections.nCopies(t.columns().size(), "?")) + ")";
          try (PreparedStatement ps = c.prepareStatement(sql)) {
            for (Object[] row : t.rows()) {
              for (int i = 0; i < row.length; i++) {
                ps.setObject(i + 1, row[i]);
              }
              ps.addBatch();
            }
            ps.executeBatch();
          }
        }
        // Lowering it to below the largest id sets it to that id + 1, as after the migrations.
        if (t.autoIncrement() != null && !t.autoIncrement().equals(current.get(table))) {
          st.execute("ALTER TABLE `" + table + "` AUTO_INCREMENT = " + t.autoIncrement());
        }
      }
      st.execute("SET FOREIGN_KEY_CHECKS = 1");
    }
  }

  private static Baseline capture(DatabaseConfig db) throws SQLException {
    Map<String, TableRows> tables = new TreeMap<>();
    try (Connection c = DriverManager.getConnection(db.jdbcUrl(), db.user(), db.password());
        Statement st = c.createStatement()) {
      for (Map.Entry<String, Long> e : autoIncrements(st).entrySet()) {
        if (e.getKey().equals(FLYWAY_HISTORY)) {
          continue;
        }
        List<String> columns = new ArrayList<>();
        List<Object[]> rows = new ArrayList<>();
        try (ResultSet rs = st.executeQuery("SELECT * FROM `" + e.getKey() + "`")) {
          ResultSetMetaData md = rs.getMetaData();
          for (int i = 1; i <= md.getColumnCount(); i++) {
            columns.add(md.getColumnName(i));
          }
          while (rs.next()) {
            Object[] row = new Object[columns.size()];
            for (int i = 0; i < row.length; i++) {
              row[i] = rs.getObject(i + 1);
            }
            rows.add(row);
          }
        }
        tables.put(e.getKey(), new TableRows(List.copyOf(columns), List.copyOf(rows), e.getValue()));
      }
    }
    return new Baseline(tables);
  }

  /** Every table of the schema, with its next AUTO_INCREMENT value (null without one), read fresh. */
  private static Map<String, Long> autoIncrements(Statement st) throws SQLException {
    st.execute("SET SESSION information_schema_stats_expiry = 0"); // else MySQL answers from a cache
    Map<String, Long> out = new TreeMap<>();
    try (ResultSet rs = st.executeQuery("SELECT table_name, auto_increment FROM information_schema.tables "
        + "WHERE table_schema = DATABASE() AND table_type = 'BASE TABLE'")) {
      while (rs.next()) {
        out.put(rs.getString(1), rs.getObject(2) == null ? null : rs.getLong(2));
      }
    }
    return out;
  }

  private static void seed(HikariDataSource dataSource, Seeder seeder, ServiceRegistry services)
      throws SQLException {
    try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
      st.execute("SET FOREIGN_KEY_CHECKS = 0");
      try {
        seeder.seed(TestSeed.on(st, services));
        setLiveKeys(st);
        c.commit();
      } finally {
        st.execute("SET FOREIGN_KEY_CHECKS = 1"); // session-scoped: restore before returning it to the pool
      }
    }
  }

  /** live_key's rule (docs/ARCHITECTURE.md §35.5): 1 while deleted_at is NULL, NULL once it is set. */
  private static final String LIVE_KEY_WRONG = "NOT (live_key <=> CASE WHEN deleted_at IS NULL THEN 1 END)";

  /**
   * TestSeed's own inserts leave live_key out: it is set here on what they
   * inserted, as the code writes it (what the setup profiles wrote has it
   * already). Two live seed rows sharing a unique key fail here.
   */
  private static void setLiveKeys(Statement st) throws SQLException {
    for (String table : liveKeyTables(st)) {
      st.executeUpdate("UPDATE `" + table + "` SET live_key = CASE WHEN deleted_at IS NULL THEN 1 END WHERE "
          + LIVE_KEY_WRONG);
    }
  }

  /**
   * Every row's live_key follows deleted_at, whatever wrote it: checked when
   * a class closes its stack, so a write path (generic or hand-written) that
   * forgets live_key fails the class that used it.
   */
  private void checkLiveKeys() {
    List<String> wrong = new ArrayList<>();
    try (Connection c = dataSource.getConnection(); Statement st = c.createStatement()) {
      for (String table : liveKeyTables(st)) {
        try (ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM `" + table + "` WHERE " + LIVE_KEY_WRONG)) {
          if (rs.next() && rs.getLong(1) > 0) {
            wrong.add(table + " (" + rs.getLong(1) + ")");
          }
        }
      }
    } catch (SQLException e) {
      throw new IllegalStateException(e);
    }
    if (!wrong.isEmpty()) {
      throw new AssertionError("live_key doesn't follow deleted_at in " + String.join(", ", wrong));
    }
  }

  private static List<String> liveKeyTables(Statement st) throws SQLException {
    List<String> out = new ArrayList<>();
    try (ResultSet rs = st.executeQuery("SELECT table_name FROM information_schema.columns "
        + "WHERE table_schema = DATABASE() AND column_name = 'live_key' ORDER BY table_name")) {
      while (rs.next()) {
        out.add(rs.getString(1));
      }
    }
    return out;
  }

  private static DatabaseConfig config(Class<?> testClass) {
    // Surefire runs in modules/, the .env lives at the repository root.
    // Real environment variables take precedence over the file.
    Map<String, String> env = new HashMap<>();
    Dotenv.configure().directory("..").ignoreIfMissing().load().entries()
        .forEach(e -> env.put(e.getKey(), e.getValue()));
    Settings settings = Settings.fromClasspath("db.properties").overriddenBy(Settings.of(env));

    String name = settings.get("TEST_DATABASE_NAME", DEFAULT_TEST_DATABASE);
    if (!name.endsWith("_test") || name.equals(settings.get("DATABASE_NAME", null))) {
      throw new IllegalStateException("Refusing to wipe database '" + name
          + "': the test database name must end in _test and differ from DATABASE_NAME");
    }
    for (String key : List.of("DATABASE_HOST", "DATABASE_PORT", "DATABASE_USER", "DATABASE_PASSWORD")) {
      if (settings.find(key).isEmpty()) {
        skip(testClass, "DATABASE_HOST/PORT/USER/PASSWORD not set (.env or environment)");
      }
    }
    return DatabaseConfig.from(settings.overriddenBy(Settings.of(Map.of("DATABASE_NAME", name))));
  }

  /** PDF_URL from the environment or .env (default: the dev container), like Main. */
  private static Settings pdfSettings() {
    Map<String, String> env = new HashMap<>();
    Dotenv.configure().directory("..").ignoreIfMissing().load().entries()
        .forEach(e -> env.put(e.getKey(), e.getValue()));
    return Settings.of(env);
  }

  /** The test's AuthSettings, as the auth.* keys AllModules reads. */
  private static Settings authSettings(AuthSettings a) {
    return Settings.of(Map.of(
        "auth.session.idleTimeout", a.idleTimeout().toString(),
        "auth.session.maxLifetime", a.maxLifetime().toString(),
        "auth.login.maxFailures", Integer.toString(a.maxFailedLogins()),
        "auth.login.lockout", a.lockout().toString(),
        "auth.permissions.cacheTtl", a.permissionCacheTtl().toString(),
        "auth.posSession.idleTimeout", a.posIdleTimeout().toString()));
  }

  private static void assumeReachable(Class<?> testClass, DatabaseConfig db) {
    try (Connection _ = DriverManager.getConnection(db.jdbcUrl(), db.user(), db.password())) {
      // reachable
    } catch (SQLException e) {
      // Only the message: it never contains the password.
      skip(testClass, "test database not reachable (" + db + "): " + e.getMessage()
          + ". See MySqlTestStack's Javadoc for the one-time setup.");
    }
  }

  /**
   * Surefire does not report why a @BeforeAll assumption skipped a class (it
   * shows "Tests run: 0"), so say it on the console too.
   */
  private static void skip(Class<?> testClass, String reason) {
    if (databaseRequired()) {
      throw new IllegalStateException("[" + testClass.getSimpleName() + "] the test database is required "
          + "(tests.requireDb / STEMPY_REQUIRE_DB) but " + reason);
    }
    System.err.println("[" + testClass.getSimpleName() + "] SKIPPED: " + reason);
    assumeTrue(false, reason);
  }

  private static boolean databaseRequired() {
    return Boolean.parseBoolean(System.getProperty("tests.requireDb"))
        || Boolean.parseBoolean(System.getenv("STEMPY_REQUIRE_DB"));
  }
}
