package com.lesconstructionssapete.stempyerpserver.modules.sales;

/**
 * What a commission is a percentage of (docs/ARCHITECTURE.md §33.11). Only
 * net sales for now: the lines' amounts after every discount, excluding tax.
 * MARGIN (net sales less their cost) waits for the cost of goods sold
 * (inventory step 6).
 */
public enum CommissionBasis {
  NET_SALES
}
