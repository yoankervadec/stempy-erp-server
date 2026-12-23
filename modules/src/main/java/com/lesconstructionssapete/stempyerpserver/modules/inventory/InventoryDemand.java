package com.lesconstructionssapete.stempyerpserver.modules.inventory;

import java.math.BigDecimal;
import java.time.Instant;

import com.lesconstructionssapete.stempyerpserver.modules.common.Entities;
import com.lesconstructionssapete.stempyerpserver.modules.masterdata.items.Product;
import com.lesconstructionssapete.stempyerpserver.platform.entity.EntityDefinition;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Field;
import com.lesconstructionssapete.stempyerpserver.platform.entity.Relation;
import com.lesconstructionssapete.stempyerpserver.platform.entity.SortKey;
import com.lesconstructionssapete.stempyerpserver.platform.entity.StandardEntity;

/**
 * What a document's line wants held (docs/ARCHITECTURE.md §30.5), and where
 * the allocation job stands with it. Read-only: written by the document
 * through InventoryApi.demand, its status by the job.
 */
public final class InventoryDemand extends StandardEntity {

  public static final EntityDefinition<InventoryDemand> DEF = Entities.defineWithoutDelete(
      "inventoryDemand", "inventory_demands", InventoryDemand::new);

  /** The reserving document's type, as its module names it (sales.order, ...). */
  public static final Field<InventoryDemand, String> DEMAND_TYPE = DEF.string("demandType", "demand_type",
      r -> r.demandType, (r, v) -> r.demandType = v).readOnly().maxLength(100);
  /** No foreign key: the document lives in another module. */
  public static final Field<InventoryDemand, Long> DEMAND_ID = DEF.integer("demandId", "demand_id",
      r -> r.demandId, (r, v) -> r.demandId = v).readOnly();
  public static final Field<InventoryDemand, String> DEMAND_NO = DEF.string("demandNo", "demand_no",
      r -> r.demandNo, (r, v) -> r.demandNo = v).readOnly().maxLength(50);
  public static final Field<InventoryDemand, Long> DEMAND_LINE_ID = DEF.integer("demandLineId", "demand_line_id",
      r -> r.demandLineId, (r, v) -> r.demandLineId = v).readOnly();
  public static final Field<InventoryDemand, Long> PRODUCT_ID = DEF.integer("productId", "product_id",
      r -> r.productId, (r, v) -> r.productId = v).readOnly();
  public static final Field<InventoryDemand, Long> LOCATION_ID = DEF.integer("locationId", "location_id",
      r -> r.locationId, (r, v) -> r.locationId = v).readOnly();
  /** What it wants held, base unit. */
  public static final Field<InventoryDemand, BigDecimal> QUANTITY = DEF.quantity("quantity", "quantity",
      r -> r.quantity, (r, v) -> r.quantity = v).readOnly();
  /** The oldest order is served first. */
  public static final Field<InventoryDemand, Instant> ORDERED_AT = DEF.instant("orderedAt", "ordered_at",
      r -> r.orderedAt, (r, v) -> r.orderedAt = v).readOnly();
  public static final Field<InventoryDemand, DemandStatus> STATUS = DEF.enumeration("status", "status",
      DemandStatus.class, r -> r.status, (r, v) -> r.status = v).readOnly();
  public static final Field<InventoryDemand, Instant> ALLOCATED_AT = DEF.instant("allocatedAt", "allocated_at",
      r -> r.allocatedAt, (r, v) -> r.allocatedAt = v).readOnly();

  public static final Relation<InventoryDemand, Product> PRODUCT_REL = DEF.manyToOne("product",
      () -> Product.DEF, "product_id");
  public static final Relation<InventoryDemand, Location> LOCATION_REL = DEF.manyToOne("location",
      () -> Location.DEF, "location_id");

  /** UI hints (§23.4): in the order they are served. */
  static {
    DEF.titleField(DEMAND_NO)
        .listColumns(PRODUCT_ID, LOCATION_ID, DEMAND_NO, QUANTITY, STATUS, ORDERED_AT)
        .defaultSort(SortKey.asc(ORDERED_AT));
  }

  private String demandType;
  private Long demandId;
  private String demandNo;
  private Long demandLineId;
  private Long productId;
  private Long locationId;
  private BigDecimal quantity;
  private Instant orderedAt;
  private DemandStatus status;
  private Instant allocatedAt;
}
