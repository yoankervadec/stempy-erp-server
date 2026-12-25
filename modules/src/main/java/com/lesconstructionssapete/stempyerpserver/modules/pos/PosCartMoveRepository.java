package com.lesconstructionssapete.stempyerpserver.modules.pos;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.lesconstructionssapete.stempyerpserver.platform.db.Jdbc;
import com.lesconstructionssapete.stempyerpserver.platform.db.UnitOfWork;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.write.WriteContext;

/**
 * A finished cart leaves the live tables (docs/ARCHITECTURE.md §33.4, §35.9):
 * its header goes from pos_carts to pos_transactions and its PAYMENT lines
 * from pos_cart_lines to pos_payments, each under its id; then the live rows
 * are deleted. Its product lines go nowhere: what they sold or brought back
 * was posted (the invoice, the credit notes, the customer order), and the
 * cart's history has them. The header keeps what is asked of them: how many,
 * what came back, what was adjusted, whether one took an approval. Every
 * field a cart shares with a transaction is copied, so a field added to both
 * needs nothing here.
 */
final class PosCartMoveRepository {

  private static final List<String> HEADER = shared(PosCart.DEF, PosTransaction.DEF);

  private PosCartMoveRepository() {
  }

  /**
   * Moves a cart the caller locked, in one of the statuses {@code from}, to
   * {@code status}; {@code values}: what finishing it sets, by transaction
   * field, on fields a cart lacks. Returns 0, nothing written, when the cart
   * isn't in one of those statuses.
   */
  static int finish(UnitOfWork uow, WriteContext ctx, long id, List<TransactionStatus> from,
      TransactionStatus status, Map<Field<PosTransaction, ?>, Object> values) {
    List<String> into = new ArrayList<>(HEADER);
    List<String> select = new ArrayList<>();
    List<Object> params = new ArrayList<>();
    for (String column : HEADER) {
      switch (column) {
        case "status" -> {
          select.add("?");
          params.add(status.name());
        }
        case "version" -> select.add("version + 1");
        case "updated_at" -> {
          select.add("?");
          params.add(ctx.now());
        }
        case "updated_by" -> {
          select.add("?");
          params.add(ctx.userId());
        }
        default -> select.add(column);
      }
    }
    values.forEach((field, value) -> {
      if (HEADER.contains(field.column())) {
        throw new IllegalArgumentException(field.name() + " is the cart's own: finishing it doesn't set it");
      }
      into.add(field.column());
      select.add("?");
      params.add(value);
    });
    into.addAll(List.of("line_count", "returned_total", "adjusted_total", "lines_approved"));
    select.addAll(List.of(ofLines("COUNT(*)"), ofLines("SUM(CASE WHEN l.line_kind = 'RETURN' THEN " + WITH_TAXES
        + " END)"), ofLines("SUM(CASE WHEN l.line_kind = 'PRICE_ADJUSTMENT' THEN " + WITH_TAXES + " END)"),
        ofLines("COALESCE(MAX(l.approved_by_employee_id IS NOT NULL), 0)")));
    params.add(ctx.companyId());
    params.add(id);
    from.forEach(s -> params.add(s.name()));
    int moved = Jdbc.update(uow, "INSERT INTO pos_transactions (" + String.join(", ", into) + ") SELECT "
        + String.join(", ", select) + " FROM pos_carts c WHERE company_id = ? AND id = ? AND status IN ("
        + String.join(", ", Collections.nCopies(from.size(), "?")) + ") AND deleted_at IS NULL", params.toArray());
    if (moved != 1) {
      return moved;
    }
    Jdbc.update(uow, """
        INSERT INTO pos_payments (id, company_id, version, transaction_id, payment_no, tender_type_id, amount,
          reference, bank, card_last4, status, terminal_message, employee_id, approved_by_employee_id, voided_at,
          voided_by_employee_id, created_at, created_by, updated_at, updated_by)
        SELECT id, company_id, version, transaction_id, payment_no, tender_type_id, payment_amount,
          payment_reference, payment_bank, card_last4, payment_status, terminal_message, taken_by_employee_id,
          approved_by_employee_id, voided_at, voided_by_employee_id, created_at, created_by, updated_at, updated_by
        FROM pos_cart_lines
        WHERE company_id = ? AND transaction_id = ? AND line_kind = 'PAYMENT' AND deleted_at IS NULL""",
        ctx.companyId(), id);
    Jdbc.update(uow, "DELETE FROM pos_cart_lines WHERE company_id = ? AND transaction_id = ?", ctx.companyId(), id);
    Jdbc.update(uow, "DELETE FROM pos_carts WHERE company_id = ? AND id = ?", ctx.companyId(), id);
    return moved;
  }

  private static final String WITH_TAXES = "l.line_amount + l.tax_amount";

  /** A figure of the cart's product lines. */
  private static String ofLines(String figure) {
    return "(SELECT " + figure + " FROM pos_cart_lines l WHERE l.company_id = c.company_id AND l.transaction_id = c.id"
        + " AND l.line_kind <> 'PAYMENT' AND l.deleted_at IS NULL)";
  }

  /** The columns both have, in the live one's order: all of a cart's but open_key and deleted_at (live_key too). */
  private static List<String> shared(EntityDefinition<?> live, EntityDefinition<?> finished) {
    List<String> columns = finished.fields().stream().map(Field::column).toList();
    return live.fields().stream().map(Field::column).filter(columns::contains).map(String::valueOf).toList();
  }
}
