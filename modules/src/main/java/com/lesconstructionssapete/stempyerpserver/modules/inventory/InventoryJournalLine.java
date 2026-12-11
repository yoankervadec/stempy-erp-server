package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.ItemsApi;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.Product;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * An inventory journal's line (docs/ARCHITECTURE.md §30.8): a product at a
 * location, a signed quantity in its base unit, and for incoming stock its
 * unit cost. The line number is computed; the amount and the ledger entry are
 * written at posting.
 */
public final class InventoryJournalLine extends StandardEntity {

  public static final EntityDefinition<InventoryJournalLine> DEF = Entities.define("inventoryJournalLine",
      "inventory_journal_lines", InventoryJournalLine::new);

  public static final Field<InventoryJournalLine, Long> JOURNAL_ID = DEF.integer("journalId", "journal_id",
      l -> l.journalId, (l, v) -> l.journalId = v).required().immutable();
  public static final Field<InventoryJournalLine, Long> LINE_NO = DEF.integer("lineNo", "line_no", l -> l.lineNo,
      (l, v) -> l.lineNo = v).readOnly();
  public static final Field<InventoryJournalLine, JournalLineType> LINE_TYPE = DEF.enumeration("lineType",
      "line_type", JournalLineType.class, l -> l.lineType, (l, v) -> l.lineType = v).required();
  public static final Field<InventoryJournalLine, Long> PRODUCT_ID = DEF.integer("productId", "product_id",
      l -> l.productId, (l, v) -> l.productId = v).required();
  public static final Field<InventoryJournalLine, Long> LOCATION_ID = DEF.integer("locationId", "location_id",
      l -> l.locationId, (l, v) -> l.locationId = v).required();
  public static final Field<InventoryJournalLine, BigDecimal> QUANTITY = DEF.quantity("quantity", "quantity",
      l -> l.quantity, (l, v) -> l.quantity = v).required().scale(4);
  public static final Field<InventoryJournalLine, BigDecimal> UNIT_COST = DEF.unitCost("unitCost", "unit_cost",
      l -> l.unitCost, (l, v) -> l.unitCost = v).min("0").scale(6).readPermission(ItemsApi.COST_READ);
  public static final Field<InventoryJournalLine, String> REASON_CODE = DEF.string("reasonCode", "reason_code",
      l -> l.reasonCode, (l, v) -> l.reasonCode = v).maxLength(50);
  public static final Field<InventoryJournalLine, BigDecimal> AMOUNT = DEF.amount("amount", "amount",
      l -> l.amount, (l, v) -> l.amount = v).readOnly();
  public static final Field<InventoryJournalLine, Long> ENTRY_ID = DEF.integer("entryId", "entry_id",
      l -> l.entryId, (l, v) -> l.entryId = v).readOnly();

  public static final Relation<InventoryJournalLine, InventoryJournal> JOURNAL_REL = DEF.manyToOne("journal",
      () -> InventoryJournal.DEF, "journal_id");
  public static final Relation<InventoryJournalLine, Product> PRODUCT_REL = DEF.manyToOne("product",
      () -> Product.DEF, "product_id");
  public static final Relation<InventoryJournalLine, Location> LOCATION_REL = DEF.manyToOne("location",
      () -> Location.DEF, "location_id");

  /** Base currency: a unit cost as given, the amount rounded; lines in their position. */
  static {
    UNIT_COST.money();
    AMOUNT.money().rounded();
    LINE_TYPE.defaultValue(JournalLineType.ADJUSTMENT);
    DEF.listColumns(LINE_NO, LINE_TYPE, PRODUCT_ID, LOCATION_ID, QUANTITY, UNIT_COST, AMOUNT)
        .defaultSort(SortKey.asc(LINE_NO));
  }

  private Long journalId;
  private Long lineNo;
  private JournalLineType lineType;
  private Long productId;
  private Long locationId;
  private BigDecimal quantity;
  private BigDecimal unitCost;
  private String reasonCode;
  private BigDecimal amount;
  private Long entryId;
}
