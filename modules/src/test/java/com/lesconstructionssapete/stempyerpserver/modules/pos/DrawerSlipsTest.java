package com.lesconstructionssapete.stempyerpserver.modules.pos;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.TreeSet;

import org.junit.jupiter.api.Test;

import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.Count;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.EmployeeRef;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.MovementView;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.Pickups;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.Ref;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.Report;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.Sales;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.TenderLine;
import com.lesconstructionssapete.stempyerpserver.modules.pos.DrawerViews.Totals;

/** The drawer's slips and reports on paper (docs/ARCHITECTURE.md §33.15 step 9h). */
class DrawerSlipsTest {

  private static final Ref REGISTER = new Ref(1, "C1", "Till"), STORE = new Ref(2, "MILL", "Counter");
  private static final EmployeeRef MARIE = new EmployeeRef(1, "E1", "Marie"), LUC = new EmployeeRef(2, "E2", "Luc");
  private static final Instant AT = Instant.parse("2026-12-16T19:05:00Z");

  /** Each label is its key; the keys asked for are kept. */
  private final TreeSet<String> asked = new TreeSet<>();
  private final DrawerSlips.Paper paper = new DrawerSlips.Paper("Acme", ZoneId.of("America/Toronto"), (key, params) -> {
    asked.add(key);
    return key;
  }, false, 32);

  private static BigDecimal d(String s) {
    return new BigDecimal(s);
  }

  private static MovementView movement(CashMovementKind kind, String reasonCode, EmployeeRef approver) {
    return new MovementView(9, 3, "C1-1/4", kind, d("20.00"), 5L, reasonCode, "Coffee", MARIE, approver, AT, 7L);
  }

  private static Report report(boolean closed) {
    Count one = new Count(1, d("5.00"));
    return new Report(closed ? "Z" : "X", 3, "C1-1", closed ? SessionStatus.CLOSED : SessionStatus.OPEN, REGISTER,
        STORE, LocalDate.of(2026, 12, 16), AT, MARIE, closed ? AT.plusSeconds(3600) : null, closed ? LUC : null,
        d("100.00"), d("100.00"), List.of(), new Totals(1, d("50.00"), 1, d("5.00"), 1, d("20.00"), 2),
        new Sales(12, d("345.67"), d("8.00"), d("-0.02"), one, one, one, one, one, one, one,
            new Pickups(1, d("30.00"), d("10.00")), one),
        List.of(new TenderLine(1, "CASH", "Cash", TenderKind.CASH, d("40.00"), closed ? d("38.00") : null,
            closed ? d("-2.00") : null)),
        d("40.00"), closed ? d("38.00") : null, closed ? d("-2.00") : null, closed ? d("30.00") : null,
        closed ? d("8.00") : null, null, null);
  }

  @Test
  void aPaidOutNamesItsReasonAndItsPeople() {
    assertEquals("""
                p a i d O u t
                      Acme
                    Counter
        --------------------------------
        movement C1-1/4
                        2026-12-16 14:05
        register C1
        cashier Marie
        approvedBy Luc
        reason Petty cash
        note Coffee
        --------------------------------
        a m o u n t           2 0 . 0 0


        signature ______________________""", DrawerSlips.movement(movement(CashMovementKind.PAID_OUT, "PETTY", LUC),
        REGISTER, STORE, "Petty cash", paper).plain());
    String drop = DrawerSlips.movement(movement(CashMovementKind.DROP, null, null), REGISTER, STORE, null, paper)
        .plain();
    assertTrue(drop.contains("d r o p") && !drop.contains("reason") && !drop.contains("approvedBy"), drop);
  }

  @Test
  void anXReportSaysWhatIsExpectedAndAZReportWhatWasCounted() {
    String x = DrawerSlips.report(report(false), AT, paper).plain();
    assertTrue(x.contains("\nsales (12)                345.67\n"), x);
    assertTrue(x.contains("\nCash - expected            40.00\n"), x);
    assertTrue(!x.contains("counted") && !x.contains("cashToSafe") && !x.contains("signature"), x);
    String z = DrawerSlips.report(report(true), AT, paper).plain();
    assertTrue(z.contains("\nCash\n  expected                 40.00\n  counted                  38.00\n"
        + "  overShort                -2.00\n"), z);
    assertTrue(z.contains("\ncashToSafe                  8.00\n"), z);
    assertTrue(z.contains("signature ____"), z);
    for (ReceiptLayout.Element e : DrawerSlips.report(report(true), AT, paper).elements()) {
      assertTrue(e.text().length() <= (e.large() ? 16 : 32), e.text());
    }
  }

  @Test
  void everyLabelHasItsTexts() throws Exception {
    for (CashMovementKind kind : List.of(CashMovementKind.DROP, CashMovementKind.PAID_IN, CashMovementKind.PAID_OUT)) {
      DrawerSlips.movement(movement(kind, "R", LUC), REGISTER, STORE, "Reason", paper);
    }
    DrawerSlips.report(report(false), AT, paper);
    DrawerSlips.report(report(true), AT, paper);
    TreeSet<String> texts = new TreeSet<>();
    for (String line : Files.readAllLines(Path.of("src/main/resources/i18n/pos.yaml"), StandardCharsets.UTF_8)) {
      if (line.startsWith("slip.")) {
        texts.add(line.substring("slip.".length(), line.indexOf(':')));
      }
    }
    assertEquals(texts, asked, "a text for each label printed, and no other");
  }
}
