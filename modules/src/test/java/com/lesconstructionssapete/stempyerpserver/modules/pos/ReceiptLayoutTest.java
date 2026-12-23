package com.lesconstructionssapete.stempyerpserver.modules.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** The receipt laid out for a thermal printer (docs/ARCHITECTURE.md §33.14). */
class ReceiptLayoutTest {

  private static final Map<String, String> FR = Map.ofEntries(Map.entry("copy", "COPIE"),
      Map.entry("gift", "REÇU-CADEAU"), Map.entry("receipt", "Reçu :"), Map.entry("register", "Caisse :"),
      Map.entry("cashier", "Caissier :"), Map.entry("salesStaff", "Vendeur :"), Map.entry("customer", "Client :"),
      Map.entry("subtotal", "Sous-total"), Map.entry("total", "TOTAL"), Map.entry("change", "Monnaie"),
      Map.entry("rounding", "Arrondi"), Map.entry("discount", "Remise"),
      Map.entry("cartDiscount", "Remise sur la vente"));
  private static final ReceiptLayout.Labels LABELS = (key, params) -> FR.getOrDefault(key, key);

  static Receipt sale(ReceiptKind kind, boolean copy) {
    boolean gift = kind == ReceiptKind.GIFT;
    return new Receipt("0007-000001", kind, copy, "fr", "CAD",
        new Receipt.Company("Scierie Lapointe inc.", List.of("12 rang du Moulin", "Lac-Etchemin QC G0R 1S0"),
            "418 555-0101", "123456789RT0001", "1234567890TQ0001"),
        new Receipt.Store("MILL", "Comptoir de la scierie", List.of()), "C1", "C1-1", LocalDate.of(2026, 12, 16),
        "2026-12-16 14:05", new Receipt.Person("E1", "Marie"), new Receipt.Person("E2", "Luc"), null,
        List.of(new Receipt.Line(1, "P-1", "Planche 2x6x12 epinette no 2 sechee au four", new BigDecimal("2"), "UN",
            gift ? null : new BigDecimal("10.00"), gift ? null : new BigDecimal("20.00"), null, null, null, false),
            new Receipt.Line(2, "P-2", "Coupe", BigDecimal.ONE, "UN", gift ? null : new BigDecimal("2.50"),
                gift ? null : new BigDecimal("2.50"), null, null, null, false)),
        null, null, gift ? null : new BigDecimal("22.50"),
        gift ? List.of() : List.of(new Receipt.Tax("GST", "TPS", "123456789RT0001", new BigDecimal("1.13")),
            new Receipt.Tax("QST", "TVQ", "1234567890TQ0001", new BigDecimal("2.24"))),
        gift ? null : new BigDecimal("25.87"),
        gift ? List.of() : List.of(new Receipt.Tender("VISA", "Visa", TenderKind.CARD, new BigDecimal("5.00"),
            "**** 4242"), new Receipt.Tender("CASH", "Comptant", TenderKind.CASH, new BigDecimal("25.00"), null)),
        gift ? null : new BigDecimal("29.85"), gift ? null : new BigDecimal("4.15"),
        gift ? null : new BigDecimal("-0.02"), "Bienvenue!", "Merci et a bientot",
        "Retours acceptes dans les 30 jours avec ce recu.", new Receipt.Barcode("CODE128", "0007-000001"), null);
  }

  @Test
  void aCopyOn58mmPaper() {
    ReceiptLayout.Layout layout = ReceiptLayout.of(sale(ReceiptKind.RECEIPT, true), LABELS, 32);
    assertEquals("""
                  C O P I E
             Scierie Lapointe inc.
             Comptoir de la scierie
                  418 555-0101
                   Bienvenue!
        --------------------------------
        Reçu : 0007-000001
                        2026-12-16 14:05
        Caisse : C1
        Caissier : Marie
        Vendeur : Luc
        --------------------------------
        Planche 2x6x12 epinette    20,00
        no 2 sechee au four
          2 UN x 10,00
        Coupe                       2,50
        --------------------------------
        Sous-total                 22,50
        TPS 123456789RT0001         1,13
        TVQ 1234567890TQ0001        2,24
        T O T A L             2 5 , 8 7
        Visa                        5,00
          **** 4242
        Comptant                   25,00
        Monnaie                     4,15
        Arrondi                    -0,02
        --------------------------------
          Retours acceptes dans les 30
              jours avec ce recu.
               Merci et a bientot
                 *0007-000001*
                  C O P I E""", layout.plain());
    assertEquals(32, layout.columns());
    // every line fits: a large one in half the columns
    layout.elements().forEach(e -> assertTrue(e.text().length() <= (e.large() ? 16 : 32), e.toString()));
    layout.elements().forEach(e -> assertEquals(e.text().stripTrailing(), e.text(), "no trailing spaces"));
    ReceiptLayout.Element total = layout.elements().stream().filter(e -> e.text().startsWith("TOTAL")).findFirst()
        .orElseThrow();
    assertEquals(new ReceiptLayout.Element("text", "TOTAL      25,87", true, true), total);
    assertTrue(layout.elements().stream().anyMatch(e -> e.bold() && e.text().strip().equals("Scierie Lapointe inc.")));
    assertEquals(List.of(new ReceiptLayout.Element("barcode", "0007-000001", false, false)), layout.elements()
        .stream().filter(e -> e.type().equals("barcode")).toList());
  }

  @Test
  void anOriginalOn80mmPaperKeepsTheNumberAndTheTimeOnOneLine() {
    String plain = ReceiptLayout.of(sale(ReceiptKind.RECEIPT, false), LABELS, 48).plain();
    assertTrue(plain.contains("\nReçu : 0007-000001              2026-12-16 14:05\n"), plain);
    assertTrue(plain.contains("\nPlanche 2x6x12 epinette no 2 sechee au     20,00\nfour\n"), plain);
    assertFalse(plain.contains("C O P I E"), plain);
  }

  @Test
  void aGiftReceiptHasNoPrices() {
    String plain = ReceiptLayout.of(sale(ReceiptKind.GIFT, false), LABELS, 32).plain();
    assertTrue(plain.startsWith("    R E Ç U - C A D E A U\n"), plain);
    assertTrue(plain.contains("\n  2 UN\nCoupe\n"), plain);
    assertFalse(plain.contains(","), "no amount: " + plain);
    assertFalse(plain.contains("TOTAL"), plain);
  }

  @Test
  void oneOfAnotherUnitThanTheStockUnitShowsItsUnit() {
    Receipt r = sale(ReceiptKind.RECEIPT, false);
    // one bundle says so; one piece (the stock unit) goes without saying
    List<Receipt.Line> lines = List.of(
        new Receipt.Line(1, "S-1", "2x4x8", BigDecimal.ONE, "BDL", new BigDecimal("942.93"),
            new BigDecimal("942.93"), null, null, null, false, false, null, true),
        new Receipt.Line(2, "S-1", "2x4x8", BigDecimal.ONE, "UN", new BigDecimal("4.53"), new BigDecimal("4.53"),
            null, null, null, false));
    Receipt bundled = new Receipt(r.receiptNo(), r.kind(), false, r.language(), r.currencyCode(), r.company(),
        r.store(), r.registerCode(), r.sessionNo(), r.businessDate(), r.completedAt(), r.cashier(), null, null,
        lines, null, null, new BigDecimal("947.46"), r.taxes(), r.total(), r.tenders(), r.paid(), r.change(),
        r.cashRounding(), null, null, null, r.barcode(), null);
    String plain = ReceiptLayout.of(bundled, LABELS, 32).plain();
    assertTrue(plain.contains("""
        2x4x8                     942,93
          1 BDL x 942,93
        2x4x8                       4,53
        """), plain);
  }

  @Test
  void aSaleOnAccountPrintsItsDueDateBalanceAndALineToSign() {
    Receipt r = sale(ReceiptKind.RECEIPT, false);
    Receipt onAccount = new Receipt(r.receiptNo(), r.kind(), false, r.language(), r.currencyCode(), r.company(),
        r.store(), r.registerCode(), r.sessionNo(), r.businessDate(), r.completedAt(), r.cashier(), null,
        new Receipt.Party("CA000001", "Construction Roy"), r.lines(), null, null, r.subtotal(), r.taxes(), r.total(),
        List.of(new Receipt.Tender("ACCOUNT", "Au compte", TenderKind.ON_ACCOUNT, new BigDecimal("25.87"),
            "Bon de commande 4410")), r.total(), BigDecimal.ZERO.setScale(2), BigDecimal.ZERO.setScale(2), null,
        null, null, r.barcode(), null, new Receipt.Account(new BigDecimal("25.87"), LocalDate.of(2027, 1, 15),
            new BigDecimal("1025.87")));
    String plain = ReceiptLayout.of(onAccount, LABELS, 32).plain();
    assertTrue(plain.contains("""
        Au compte                  25,87
          Bon de commande 4410
        --------------------------------
        accountDue            2027-01-15
        accountBalance           1025,87


        signature ______________________
        --------------------------------
        """), plain);
    assertFalse(plain.contains("Monnaie"), "no cash: no change line");
  }

  @Test
  void givenBackToTheAccountPrintsTheBalanceOnly() {
    Receipt r = sale(ReceiptKind.RECEIPT, false);
    Receipt back = new Receipt(r.receiptNo(), r.kind(), false, r.language(), r.currencyCode(), r.company(),
        r.store(), r.registerCode(), r.sessionNo(), r.businessDate(), r.completedAt(), r.cashier(), null,
        new Receipt.Party("CA000001", "Construction Roy"), r.lines(), null, null, r.subtotal(), r.taxes(), r.total(),
        List.of(new Receipt.Tender("ACCOUNT", "Au compte", TenderKind.ON_ACCOUNT, new BigDecimal("-25.87"), null)),
        r.total(), BigDecimal.ZERO.setScale(2), BigDecimal.ZERO.setScale(2), null, null, null, r.barcode(), null,
        new Receipt.Account(new BigDecimal("-25.87"), null, new BigDecimal("974.13")));
    String plain = ReceiptLayout.of(back, LABELS, 32).plain();
    assertTrue(plain.contains("accountBalance            974,13"), plain);
    assertFalse(plain.contains("accountDue") || plain.contains("signature"), plain);
  }

  @Test
  void aPaymentOnAccountPrintsThePaymentAndTheBalance() {
    Receipt r = sale(ReceiptKind.RECEIPT, false);
    Receipt payment = new Receipt(r.receiptNo(), r.kind(), false, r.language(), r.currencyCode(), r.company(),
        r.store(), r.registerCode(), r.sessionNo(), r.businessDate(), r.completedAt(), r.cashier(), null,
        new Receipt.Party("CA000001", "Construction Roy"), List.of(), null, null, BigDecimal.ZERO.setScale(2),
        List.of(), new BigDecimal("60.00"),
        List.of(new Receipt.Tender("CASH", "Comptant", TenderKind.CASH, new BigDecimal("100.00"), null)),
        new BigDecimal("60.00"), new BigDecimal("40.00"), BigDecimal.ZERO.setScale(2), null, null, null,
        r.barcode(), null, new Receipt.Account(null, null, new BigDecimal("31.98"), new BigDecimal("60.00")));
    String plain = ReceiptLayout.of(payment, LABELS, 32).plain();
    assertTrue(plain.contains("accountPayment             60,00"), plain);
    assertTrue(plain.contains("accountBalance             31,98"), plain);
    assertTrue(plain.contains("Monnaie                    40,00"), plain);
    assertFalse(plain.contains("Sous-total") || plain.contains("signature") || plain.contains("accountDue"),
        plain);
  }

  @Test
  void discountsPrintUnderTheirLineAndBeforeTheSubtotal() {
    Receipt r = sale(ReceiptKind.RECEIPT, false);
    // the plank 10 % off (2.00), the cut 0.50 off as an amount, then 5 % off the sale (1.00)
    List<Receipt.Line> lines = List.of(
        new Receipt.Line(1, "P-1", "Planche", new BigDecimal("2"), "UN", new BigDecimal("10.00"),
            new BigDecimal("20.00"), new BigDecimal("10"), new BigDecimal("2.00"), null, false),
        new Receipt.Line(2, "P-2", "Coupe", BigDecimal.ONE, "UN", new BigDecimal("2.50"), new BigDecimal("2.50"),
            null, new BigDecimal("0.50"), null, false));
    Receipt discounted = new Receipt(r.receiptNo(), r.kind(), false, r.language(), r.currencyCode(), r.company(),
        r.store(), r.registerCode(), r.sessionNo(), r.businessDate(), r.completedAt(), r.cashier(), null, null,
        lines, new BigDecimal("5"), new BigDecimal("1.00"), new BigDecimal("19.00"), r.taxes(), r.total(),
        r.tenders(), r.paid(), r.change(), r.cashRounding(), null, null, null, r.barcode(), null);
    String plain = ReceiptLayout.of(discounted, LABELS, 32).plain();
    assertTrue(plain.contains("""
        Planche                    20,00
          2 UN x 10,00
          Remise 10 %              -2,00
        Coupe                       2,50
          Remise                   -0,50
        """), plain);
    assertTrue(plain.contains("""
        Remise sur la vente 5 %    -1,00
        Sous-total                 19,00
        """), plain);
  }

  @Test
  void englishAmountsTakeADecimalPoint() {
    Receipt fr = sale(ReceiptKind.RECEIPT, false);
    Receipt en = new Receipt(fr.receiptNo(), fr.kind(), false, "en", fr.currencyCode(), fr.company(), fr.store(),
        fr.registerCode(), fr.sessionNo(), fr.businessDate(), fr.completedAt(), fr.cashier(), null, null,
        fr.lines(), null, null, fr.subtotal(), fr.taxes(), fr.total(), fr.tenders(), fr.paid(), fr.change(), fr.cashRounding(),
        null, null, null, fr.barcode(), null);
    String plain = ReceiptLayout.of(en, LABELS, 32).plain();
    assertTrue(plain.contains("Sous-total                 22.50"), plain);
    assertFalse(plain.contains("Vendeur"), "no sales staff of its own: " + plain);
  }

  @Test
  void wrapping() {
    assertEquals(List.of("one two", "three"), ReceiptLayout.wrap("one two three", 8));
    assertEquals(List.of("abcdefgh", "ij k"), ReceiptLayout.wrap("abcdefghij k", 8));
    assertEquals(List.of("first", "", "second"), ReceiptLayout.wrap("first\n\nsecond", 10));
  }

  @Test
  void columnsBetween32And64() {
    Receipt r = sale(ReceiptKind.RECEIPT, false);
    assertThrows(IllegalArgumentException.class, () -> ReceiptLayout.of(r, LABELS, 31));
    assertThrows(IllegalArgumentException.class, () -> ReceiptLayout.of(r, LABELS, 65));
    assertEquals(64, ReceiptLayout.of(r, LABELS, 64).elements().stream().filter(e -> e.text().startsWith("---"))
        .findFirst().orElseThrow().text().length());
  }
}
