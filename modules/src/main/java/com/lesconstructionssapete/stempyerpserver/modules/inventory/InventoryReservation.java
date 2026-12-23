package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.Product;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * What a document's line holds of one supply (docs/ARCHITECTURE.md §30.5):
 * for now stock on hand at a location. A line may hold several. Read-only:
 * written by the allocation job, and by postings of the line.
 */
public final class InventoryReservation extends StandardEntity {

  public static final EntityDefinition<InventoryReservation> DEF = Entities.defineWithoutDelete(
      "inventoryReservation", "inventory_reservations", InventoryReservation::new);

  public static final Field<InventoryReservation, String> DEMAND_TYPE = DEF.string("demandType", "demand_type",
      r -> r.demandType, (r, v) -> r.demandType = v).readOnly().maxLength(100);
  public static final Field<InventoryReservation, Long> DEMAND_ID = DEF.integer("demandId", "demand_id",
      r -> r.demandId, (r, v) -> r.demandId = v).readOnly();
  public static final Field<InventoryReservation, Long> DEMAND_LINE_ID = DEF.integer("demandLineId",
      "demand_line_id", r -> r.demandLineId, (r, v) -> r.demandLineId = v).readOnly();
  public static final Field<InventoryReservation, Long> PRODUCT_ID = DEF.integer("productId", "product_id",
      r -> r.productId, (r, v) -> r.productId = v).readOnly();
  public static final Field<InventoryReservation, Long> LOCATION_ID = DEF.integer("locationId", "location_id",
      r -> r.locationId, (r, v) -> r.locationId = v).readOnly();
  public static final Field<InventoryReservation, SupplyType> SUPPLY_TYPE = DEF.enumeration("supplyType",
      "supply_type", SupplyType.class, r -> r.supplyType, (r, v) -> r.supplyType = v).readOnly();
  /** ON_HAND: the location's id. */
  public static final Field<InventoryReservation, Long> SUPPLY_ID = DEF.integer("supplyId", "supply_id",
      r -> r.supplyId, (r, v) -> r.supplyId = v).readOnly();
  /** What it holds, base unit. */
  public static final Field<InventoryReservation, BigDecimal> QUANTITY = DEF.quantity("quantity", "quantity",
      r -> r.quantity, (r, v) -> r.quantity = v).readOnly();

  public static final Relation<InventoryReservation, Product> PRODUCT_REL = DEF.manyToOne("product",
      () -> Product.DEF, "product_id");
  public static final Relation<InventoryReservation, Location> LOCATION_REL = DEF.manyToOne("location",
      () -> Location.DEF, "location_id");

  /** UI hints (§23.4): newest first. */
  static {
    DEF.listColumns(PRODUCT_ID, LOCATION_ID, DEMAND_TYPE, DEMAND_ID, DEMAND_LINE_ID, SUPPLY_TYPE, QUANTITY)
        .defaultSort(SortKey.desc(DEF.id()));
  }

  private String demandType;
  private Long demandId;
  private Long demandLineId;
  private Long productId;
  private Long locationId;
  private SupplyType supplyType;
  private Long supplyId;
  private BigDecimal quantity;
}
