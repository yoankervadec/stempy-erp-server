package com.lesconstructionssapete.stempyerpserver.platform.db;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

/**
 * Never edit an applied migration (docs/ARCHITECTURE.md §35.7). The baseline
 * froze at V9 on 2026-12-11, and was reset once more on 2026-12-12, on
 * purpose, for employees and the POS (V1 to V13 rewritten, with nothing of
 * value in any database): each migration's SHA-256 is written here, and an
 * edited file fails this test before Flyway refuses it on a database already
 * past it. A new migration adds its line (its checksum is in the failure
 * message); a line is never changed or removed. Line endings are ignored, as
 * Flyway ignores them.
 */
class MigrationChecksumsTest {

  private static final Map<String, String> APPLIED = new LinkedHashMap<>();

  static {
    APPLIED.put("V1__users_and_companies.sql", "782da4ea95a043c20bc6006ad277a49254582bfffbb9edb5eb7f1723f9abb1ce");
    APPLIED.put("V2__access.sql", "6d564cf3d2981b73919ae7216c8cabeb11394f48d9e333584644ea1d805dcbbe");
    APPLIED.put("V3__platform.sql", "1f58872b4493d58b9dfd2e4118dc7ff919eff14ffe66739fb1a783be2f7aaedd");
    APPLIED.put("V4__tax.sql", "5662db164800a127c23c10efba32759dc5d41889094737b4d158ee7dcff823af");
    APPLIED.put("V5__master_data.sql", "c08d0e5a100c7988723ada09a651d30e55019b1616a3305c60d1488c2c811441");
    APPLIED.put("V6__general_ledger.sql", "7128e7a7d6d8ab54f85cee7366b206b57e434f314fa6b9c2b99269f115a636ae");
    APPLIED.put("V7__inventory.sql", "f8778736b987f28fc2a4a2b8361bd96b4a9a70ba05d6344e8189a589c43c1ee0");
    APPLIED.put("V8__pricing.sql", "46dec104c3609d5851d61f0a0c7ee7fb195bc0225265593d742f8ff9af4c22b7");
    APPLIED.put("V9__staff.sql", "6ff586c7af2582fc8b8cd8d2205da578dbda4852a4db6830a1a5b847e807b062");
    APPLIED.put("V10__sales.sql", "2097aeb23810e7ac448535ba01861e1fd6a91845a9faa53a54d7abaf9f455fce");
    APPLIED.put("V11__tax_admin.sql", "b4861961791a3e8bd0136ec23539990bf8a479de85ac53f39a2566db3ce2b114");
    APPLIED.put("V12__workstations.sql", "3559dc5b0ae88ee9bc1a02bdf488e26143b836bd7f77533c223133830168a9c7");
    APPLIED.put("V13__pos.sql", "5a0fd9a9b0230f05a7ee87bbca1c459a16fbd85e75f844d41c27791c1f185120");
    APPLIED.put("V14__sales_stock.sql", "9b3fb69a2c898d87fd01d51110559a428281540554b70bd118f6f4ffda5fdc83");
    APPLIED.put("V15__pos_setup.sql", "cecbaeb55116c20e603a9eebf90d514aec3f14617da87b39596572793077fea7");
    APPLIED.put("V16__pos_sessions.sql", "dbf89e6aa5780aedaa7a708ea8fdc4ae1c81a4e12fbb584f5efe78969a615130");
    APPLIED.put("V17__pos_transactions.sql", "2bb0fd05e51190421c0e303809c7861e3668748016a1c8396bc0a40fd93335e9");
    APPLIED.put("V18__posted_sales_invoices.sql", "24c87640fbf17ce0a9873d1eee21456c48c6c945e5282244b7dc13a8e7702930");
    APPLIED.put("V19__pos_payments.sql", "de1df0451dbe90d42cbca8d9608d63f0d83c8eb8870889c6b24e260eea3895eb");
    APPLIED.put("V20__pos_receipts.sql", "876e156985ace55b2283e24d4e6ccc4f2aa515117cf5c76df28161805f3223f4");
    APPLIED.put("V21__pos_approvals.sql", "889fc963e3035bafa99d1843c8e2dd6e4503f8e90099da1d95de677d68d86669");
    APPLIED.put("V22__pos_returns.sql", "0c3f55699971d55b18302ab5c330e68f578285c03fd005aa3471db716c2ca625");
    APPLIED.put("V23__pos_exchanges.sql", "14bc784ee0f0dba4d9a8dce3dc7dfdee4712e0b389d7e64c38bc364755bc797a");
    APPLIED.put("V24__pos_prices.sql", "7f6d1bac6140b1e5763d5cd59678cda89846027d6cbd1e83fc9aa16ec40a0a9d");
    APPLIED.put("V25__product_units.sql", "9f1564f94a77d02a77c2acec3bf54561995a47cc8eb243c95412812407ec579b");
    APPLIED.put("V26__journal_and_price_units.sql", "cfdf90960a1032a97a04d2dc50741def6e343320189c13cc9d0d645ca8adad85");
    APPLIED.put("V27__receivables_balances.sql", "18269109c00507ad62975ef83d35940599f61cff72aedec8892ea04e4ac68b44");
    APPLIED.put("V28__customer_payments.sql", "68ac59ecfe3698d73ea307dd1499ed5d7ac07297b76a77397307a47ab64bc86e");
    APPLIED.put("V29__receipt_printer_queue.sql", "9ef316aae537418d7da0bca4931ce8d633169854a292bba566fa00164da17039");
    APPLIED.put("V30__pos_on_account.sql", "9dba0bd45a849da03fecedf8998bc8b6d160f49f1baa517918c5fc7d9420f26d");
    APPLIED.put("V31__pos_cheque_limit.sql", "060831b3016954e60580b58224de00a9b44682fc5a08071cf8a2a7a061cfdd4b");
    APPLIED.put("V32__pos_account_payment.sql", "328295ed0caadaf193e7d06a465375fcd34bdc7a7779ff4612bb3e11f4e7c992");
    APPLIED.put("V33__tax_exemptions.sql", "b93d3929740228b0aad829232bb5b235cd5dc61476039d62be3499b47d3b9fd1");
    APPLIED.put("V34__pos_tax_exemption.sql", "b8bee620bd9ca3609a2ce09020e695f82115e6848600f86fe449a6488c4fefc4");
    APPLIED.put("V35__inventory_reservations.sql", "3d318edb60d05fde8adf06d9bacaab59d3043d045d88f45f43611d63d819ec61");
    APPLIED.put("V36__sales_orders.sql", "49c823f1d0410be858fcf770467fa0689124f543c2620a6a8cb4ea704dd2cbd5");
    APPLIED.put("V37__sales_order_posting.sql", "f48d75abd38ef2dd61f1bf889ebdfaabb3d8330580c4af30a1ca41276c8f5918");
    APPLIED.put("V38__posted_sales_orders.sql", "8ecfc404fec08078156e0f04b291ddcbe4c0ac62b7bb7739f496d1a1d169c298");
    APPLIED.put("V39__pos_quotes.sql", "8907a9661ad9d2c40a31a43d5e4b15f63a0ba8c98d2b49fe5984fa50025bdd25");
    APPLIED.put("V40__pos_customer_orders.sql", "3f8e6e046909df066139fd26c4ad8a72219cf20fe0d1d603ec1ea345254287f0");
    APPLIED.put("V41__pos_deposits.sql", "14aec3fe5ea60449ea94535efeb30a68b47edf6d5e47752ef6d6385c4145b42d");
    APPLIED.put("V42__pos_pickups.sql", "17bd04f9339d2fe71fa82b3d76249c642deb9c047120b74cfc28d24aa179f9c0");
    APPLIED.put("V43__pos_order_changes.sql", "4bd685690a0a17d30995374e79c1ad33d6e02b6735f228e93cd0e86d286118ea");
    APPLIED.put("V44__pos_order_edits.sql", "4290eb30b366f19ad481ac1311cb4b503b52c373ad944ca071f1d1f4fc90e45b");
    APPLIED.put("V45__reason_code_accounts.sql", "425d826637f85af8ea21102a1cb8a3fcec010819734b6595127845072a5411bc");
    APPLIED.put("V46__pos_card_terminal.sql", "4481fe0129dec94edc08b0924b38c8a079eeb58ca8489b55ebd44d93a9d68fbe");
    APPLIED.put("V47__pos_carts.sql", "7268910fbe5cbbf9e4cda3dae782bbea3a52a1dfcb830402c2713597b6072d12");
  }

  @Test
  void everyMigrationIsListedAndUnchanged() throws Exception {
    Map<String, String> found = migrations();
    List<String> problems = new ArrayList<>();
    APPLIED.forEach((name, sum) -> {
      if (!found.containsKey(name)) {
        problems.add(name + ": missing; an applied migration is never removed or renamed");
      } else if (!found.get(name).equals(sum)) {
        problems.add(name + ": changed; an applied migration is never edited, add a new one instead");
      }
    });
    found.forEach((name, sum) -> {
      if (!APPLIED.containsKey(name)) {
        problems.add(name + ": new; add APPLIED.put(\"" + name + "\", \"" + sum + "\");");
      }
    });
    assertEquals(List.of(), problems);
  }

  @Test
  void theListIsInVersionOrder() {
    List<Integer> versions = APPLIED.keySet().stream()
        .map(name -> Integer.parseInt(name.substring(1, name.indexOf("__")))).toList();
    for (int i = 1; i < versions.size(); i++) {
      assertTrue(versions.get(i) > versions.get(i - 1), "out of order: " + APPLIED.keySet());
    }
  }

  /** File name -> SHA-256 of its text with line endings made "\n". */
  private static Map<String, String> migrations() throws IOException, URISyntaxException, NoSuchAlgorithmException {
    URL dir = MigrationChecksumsTest.class.getClassLoader().getResource("db/migration");
    assertTrue(dir != null && "file".equals(dir.getProtocol()), "db/migration not found as a folder: " + dir);
    Map<String, String> out = new TreeMap<>();
    try (Stream<Path> files = Files.list(Path.of(dir.toURI()))) {
      for (Path file : files.filter(f -> f.getFileName().toString().endsWith(".sql")).toList()) {
        String text = Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n");
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
        out.put(file.getFileName().toString(), HexFormat.of().formatHex(hash));
      }
    }
    return out;
  }
}
